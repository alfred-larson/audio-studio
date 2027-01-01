"""Offline checks for the two plugins, using the same yt-dlp zip as the APK."""
import io
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch
from urllib.error import HTTPError

raw = Path(__file__).resolve().parents[2] / "main" / "res" / "raw"
sys.dont_write_bytecode = True  # Never place __pycache__ in Android resources.
sys.path[:0] = [str(raw), str(raw / "ytdlp")]

import studio_bc
import studio_sc
from yt_dlp.utils import ExtractorError


class PublicAudioTest(unittest.TestCase):
    def setUp(self):
        self.track = {
            "track_id": 41, "band_id": 7, "is_streamable": True, "title": "Signal",
            "streaming_url": {"mp3-128": "https://bandcamp.com/stream_redirect?track_id=41"},
        }
        self.details = {"id": 41, "type": "t", "band": {"band_id": 7}, "tracks": [self.track]}

    def bandcamp(self, location="https://t4.bcbits.com/signal.mp3"):
        redirect = HTTPError("https://bandcamp.com/", 302, "", {"Location": location}, io.BytesIO())
        with redirect, patch.object(studio_bc, "build_opener") as client:
            client.return_value.open.side_effect = [
                io.BytesIO(json.dumps(self.details).encode()), redirect
            ]
            return studio_bc.StudioBandcampTrackIE()._real_extract("studio-bc:7:41")

    def test_bandcamp_distinguishes_network_errors_from_rejections(self):
        for cause, detail in (
            (studio_bc.URLError(TimeoutError()), "timeout"),
            (ConnectionResetError(), "connection failed"),
            (studio_bc.URLError(studio_bc.SSLError()), "certificate verification failed"),
            (HTTPError("https://bandcamp.com", 429, "", {}, io.BytesIO()), "HTTP Error 429"),
            (ValueError(), "track unavailable"),
        ):
            with self.subTest(detail=detail), patch.object(studio_bc, "build_opener") as client:
                client.return_value.open.side_effect = cause
                with self.assertRaisesRegex(ExtractorError, detail):
                    studio_bc.StudioBandcampTrackIE()._real_extract("studio-bc:7:41")

    def test_clip_policy_is_preserved_when_format_name_does_not_say_preview(self):
        extractor = studio_sc.StudioSoundcloudIE()
        info = {"policy": "SNIP"}
        for preview in (True, False):
            result = {"formats": [{"format_id": "http_mp3"}]}
            with patch.object(studio_sc.SoundcloudIE, "_extract_info_dict", return_value=result), \
                    patch.object(extractor, "get_param", return_value=preview):
                if preview:
                    media = extractor._extract_info_dict(info)
                    self.assertIn("preview", media["formats"][0]["format_id"])
                else:
                    with self.assertRaisesRegex(ExtractorError, "preview only"):
                        extractor._extract_info_dict(info)

    def test_selects_only_the_requested_track(self):
        self.details["tracks"].insert(0, dict(self.track, track_id=42, title="Other"))
        result = self.bandcamp()
        self.assertEqual((result["title"], result["id"], result["ext"]), ("Signal", "41", "mp3"))

    def test_requires_matching_public_track_band_and_stream(self):
        for changed in (
            dict(self.track, is_streamable=False), dict(self.track, band_id=8),
            dict(self.track, track_id=42), dict(self.track, streaming_url=None),
            dict(self.track, streaming_url={"mp3-128": "https://bandcamp.com/stream_redirect?track_id=42"}),
        ):
            with self.subTest(changed=changed), self.assertRaises(ExtractorError):
                self.details["tracks"] = [changed]
                self.bandcamp()

    def test_redirect_is_limited_to_https_media(self):
        for link in ("http://t4.bcbits.com/test", "https://t4.bcbits.com.invalid/test",
                     "https://t4.bcbits.com:8000/test", "https://id@t4.bcbits.com/test",
                     "https://bandcamp.com/login", "file:///test"):
            with self.subTest(link=link), self.assertRaises(ExtractorError):
                self.bandcamp(link)

    def test_soundcloud_play_skips_original_but_import_checks_for_it(self):
        info = {"downloadable": True, "media": {"transcodings": [{}]}}
        extractor = studio_sc.StudioSoundcloudIE()
        with patch.object(studio_sc.SoundcloudIE, "_extract_info_dict", return_value={"formats": []}) as parse:
            for simulate in (True, False):
                with patch.object(extractor, "get_param", return_value=simulate):
                    extractor._extract_info_dict(info)
                    self.assertEqual(parse.call_args.args[0]["downloadable"], not simulate)
        self.assertTrue(info["downloadable"])

    def test_catalogue_connection_is_scoped_and_reused_only_for_batch_metadata(self):
        from unittest.mock import Mock

        fallback = Mock()
        request = studio_sc._catalog_request(fallback)
        extractor = studio_sc.StudioSoundcloudRadioIE()
        extractor._downloader = Mock(params={"http_headers": {"User-Agent": "Test"}})
        root = "https://api-v2.soundcloud.com/"
        with patch.object(studio_sc, "getproxies", return_value={}), \
                patch.object(studio_sc.http.client, "HTTPSConnection") as open_connection:
            request(extractor, root + "tracks/2/related", "2")
            extractor._downloader.params["extractor_args"] = {"studio": {"batch": ["1"]}}
            request(extractor, root + "tracks/2/stream", "2")
            request(extractor, "https://unrelated.invalid/tracks/2/related", "2")
            request(extractor, "http://api-v2.soundcloud.com/tracks/2/related", "2")
            self.assertEqual(fallback.call_count, 4)
            open_connection.assert_not_called()
            reply = open_connection.return_value.getresponse.return_value.__enter__.return_value
            reply.status, reply.reason, reply.headers = 200, "OK", {}
            reply.read.return_value = b"{}"
            for n in (71, 72):
                result = request(extractor, root + f"tracks/{n}/related", str(n), query={"limit": 25})
                self.assertEqual(result.read(), b"{}")
            open_connection.assert_called_once_with("api-v2.soundcloud.com", timeout=8)
            self.assertEqual(open_connection.return_value.request.call_count, 2)
            extractor._downloader.add_close_hook.assert_called_once()
            reply.status, reply.reason = 429, "Too Many Requests"
            with self.assertRaises(ExtractorError) as failure:
                request(extractor, root + "tracks/73/related", "73")
            self.assertEqual(failure.exception.cause.status, 429)
            self.assertEqual(fallback.call_count, 4)

    def test_related_uses_flat_public_track_metadata_only(self):
        extractor = studio_sc.StudioSoundcloudRadioIE()
        song = {"id": 18, "uri": "https://api.soundcloud.com/tracks/18",
                "streamable": True, "policy": "ALLOW", "sharing": "public"}
        items = [None, {}, dict(song, id=17), dict(song, sharing="private"),
                 dict(song, policy="BLOCK"), dict(song, policy="SNIP"),
                 dict(song, streamable=False), song]
        with patch.object(extractor, "_call_api", return_value={"collection": items}) as get, \
                patch.object(extractor, "_extract_info_dict", return_value={"title": "Signal", "id": "18"}) as parse:
            result = extractor._real_extract("studio-sc-radio:17")
        get.assert_called_once()
        self.assertIn("/tracks/17/", get.call_args.args[0])
        self.assertEqual(get.call_args.kwargs["query"]["limit"], 36)
        parse.assert_called_once_with(song, extract_flat=True)
        self.assertEqual([r["id"] for r in result["entries"]], ["18"])
        self.assertFalse(extractor.suitable("studio-sc-radio:https://soundcloud.com/"))

    def test_search_does_not_confuse_a_snippet_with_full_duration(self):
        extractor = studio_sc.StudioSoundcloudSearchIE()
        with patch.object(studio_sc.SoundcloudSearchIE, "_extract_info_dict",
                          side_effect=lambda *a, **k: {"duration": 30}):
            preview = extractor._extract_info_dict({"policy": "SNIP", "full_duration": 147000})
            self.assertEqual(preview, {"duration": 147, "studio_preview": True})
            normal = extractor._extract_info_dict({"policy": "ALLOW"})
            self.assertEqual(normal, {"duration": 30})

    def test_preview_only_is_playable_but_cannot_be_saved_as_a_full_track(self):
        extractor = studio_sc.StudioSoundcloudIE()
        result = {"formats": [{"format_id": "hls_aac_96k_preview"}]}
        with patch.object(studio_sc.SoundcloudIE, "_extract_info_dict", return_value=result):
            with patch.object(extractor, "get_param", return_value=True):
                self.assertEqual(extractor._extract_info_dict({}), result)
            with patch.object(extractor, "get_param", return_value=False):
                with self.assertRaisesRegex(ExtractorError, "preview only"):
                    extractor._extract_info_dict({})
                result["formats"].append({"format_id": "http_mp3"})
                self.assertEqual(extractor._extract_info_dict({}), result)


if __name__ == "__main__":
    unittest.main()
