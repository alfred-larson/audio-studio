import json
from http.client import IncompleteRead
from ssl import SSLError
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from yt_dlp.extractor.common import InfoExtractor
from yt_dlp.utils import ExtractorError, float_or_none


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class StudioBandcampTrackIE(InfoExtractor):
    """Resolve the public audio of one search result, never an entire album."""
    _VALID_URL = r'^studio-bc:(?P<band>[1-9]\d*):(?P<id>[1-9]\d*)$'
    _API = 'https://bandcamp.com/api/mobile/24/tralbum_details'

    def _real_extract(self, url):
        band, track_id = self._match_valid_url(url).group('band', 'id')
        query = urlencode({'band_id': band, 'tralbum_type': 't', 'tralbum_id': track_id})
        # Use a plain, anonymous API client. Do not follow a redirect to a
        # storefront, login or challenge page in place of a track.
        client = build_opener(_NoRedirect())
        client.addheaders = [('User-Agent', 'AudioStudio (Android)')]
        try:
            request = Request(self._API + '?' + query, headers={'Accept': 'application/json'})
            with client.open(request, timeout=10) as response:
                data = json.loads(response.read(512 * 1024))
            track = self._track(data, band, track_id)
            streams = track.get('streaming_url')
            stream = streams.get('mp3-128') if isinstance(streams, dict) else None
            parsed = urlsplit(stream if isinstance(stream, str) else '')
            if (parsed.scheme != 'https' or parsed.netloc != 'bandcamp.com'
                    or parsed.path != '/stream_redirect'
                    or parse_qs(parsed.query).get('track_id') != [track_id]):
                raise ExtractorError('Bandcamp track unavailable', expected=True)
            try:
                with client.open(Request(stream, headers={'Accept': 'audio/*'}), timeout=10) as response:
                    if response.headers.get_content_type() != 'audio/mpeg':
                        raise ExtractorError('Bandcamp track unavailable', expected=True)
            except HTTPError as redirect:
                with redirect:
                    if redirect.code not in (301, 302, 303, 307, 308):
                        raise
                    stream = redirect.headers.get('Location', '')
                    target = urlsplit(stream)
                    if (target.scheme != 'https' or not (target.hostname or '').endswith('.bcbits.com')
                            or target.port not in (None, 443) or target.username is not None):
                        raise ExtractorError('Bandcamp track unavailable', expected=True)
        except HTTPError as error:
            error.close()
            raise ExtractorError(f'Bandcamp HTTP Error {error.code}', expected=True) from None
        except TimeoutError:
            raise ExtractorError('Bandcamp timeout', expected=True) from None
        except (URLError, OSError, IncompleteRead) as error:
            cause = getattr(error, 'reason', error)
            if isinstance(cause, SSLError):
                raise ExtractorError('Bandcamp certificate verification failed', expected=True) from None
            if isinstance(cause, TimeoutError):
                raise ExtractorError('Bandcamp timeout', expected=True) from None
            raise ExtractorError('Bandcamp connection failed', expected=True) from None
        except ValueError:
            raise ExtractorError('Bandcamp track unavailable', expected=True) from None

        return {
            'id': track_id,
            'title': track.get('title') or data.get('title') or track_id,
            'artist': track.get('band_name'),
            'duration': float_or_none(track.get('duration')),
            'url': stream,
            'format_id': 'mp3-128',
            'ext': 'mp3',
            'acodec': 'mp3',
            'vcodec': 'none',
            'abr': 128,
        }

    @staticmethod
    def _track(data, band, track_id):
        if (isinstance(data, dict) and str(data.get('id')) == track_id and data.get('type') == 't'
                and isinstance(data.get('band'), dict) and str(data['band'].get('band_id')) == band
                and isinstance(data.get('tracks'), list)):
            for track in data['tracks']:
                if (isinstance(track, dict) and str(track.get('track_id')) == track_id and str(track.get('band_id')) == band
                        and track.get('is_streamable') is True):
                    return track
        raise ExtractorError('Bandcamp track unavailable', expected=True)
