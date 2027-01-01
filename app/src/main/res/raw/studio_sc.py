import http.client
import re
from io import BytesIO
from urllib.parse import urlsplit
from urllib.request import getproxies

from yt_dlp.extractor.soundcloud import SoundcloudBaseIE, SoundcloudIE, SoundcloudRelatedIE, SoundcloudSearchIE
from yt_dlp.networking import Response
from yt_dlp.networking.exceptions import HTTPError
from yt_dlp.utils import ExtractorError


def _catalog_request(default):
    """Reuse a verified HTTPS connection only for the public catalogue batch.
    Android's urllib otherwise opens a new connection for every JSON document.
    Leave media requests, single lookups and proxies to the standard handler.
    """

    def _request_webpage(self, url_or_request, video_id, *args, **kwargs):
        if (self._configuration_arg('batch', ie_key='studio') != ['1']
                or not isinstance(url_or_request, str) or kwargs.get('data') is not None
                or self.get_param('proxy') or getproxies().get('https')
                or self.get_param('cookiefile') or self.get_param('cookiesfrombrowser')):
            return default(self, url_or_request, video_id, *args, **kwargs)

        request = self._create_request(url_or_request, headers=kwargs.get('headers'), query=kwargs.get('query'))
        url = urlsplit(request.url)
        if (url.scheme != 'https' or url.netloc != 'api-v2.soundcloud.com'
                or not re.fullmatch(r'/(?:search/tracks|tracks/[1-9]\d*/related)', url.path)):
            return default(self, url_or_request, video_id, *args, **kwargs)

        connection = getattr(self, '_catalog_conn', None)
        if connection is None:
            connection = self._catalog_conn = http.client.HTTPSConnection(url.netloc, timeout=8)
            self._downloader.add_close_hook(connection.close)
        try:
            headers = dict(request.headers)
            headers['Accept-Encoding'] = 'identity'
            headers['User-Agent'] = self.get_param('http_headers')['User-Agent']
            connection.request('GET', url.path + '?' + url.query, headers=headers)
            with connection.getresponse() as response:
                body = response.read(2_097_153)
                if len(body) > 2_097_152:
                    raise ExtractorError('Catalogue response too large', expected=True)
                result = Response(BytesIO(body), request.url, response.headers, response.status, response.reason)
        except (http.client.RemoteDisconnected, BrokenPipeError, ConnectionResetError):
            connection.close()
            self._catalog_conn = None
            return default(self, url_or_request, video_id, *args, **kwargs)
        except (OSError, http.client.HTTPException) as error:
            raise ExtractorError('Catalogue connection failed', cause=error)
        if result.status != 200:
            error = HTTPError(result)
            raise ExtractorError(str(error), cause=error)
        return result

    return _request_webpage


class StudioSoundcloudSearchIE(SoundcloudSearchIE, plugin_name='studio'):
    _request_webpage = _catalog_request(SoundcloudSearchIE._request_webpage)
    # Even flat searches probe each original cover with a blocking HEAD.
    # The result list only needs the sizes generated from the artwork URL.
    _ARTWORK_MAP = {name: size for name, size in SoundcloudSearchIE._ARTWORK_MAP.items()
                    if name in ('large', 't300x300')}

    def _extract_info_dict(self, info, *args, **kwargs):
        result = super()._extract_info_dict(info, *args, **kwargs)
        # A 30-second preview can still identify the artist's original recording
        # for related-track metadata. Never use a preview to infer the song length.
        if info.get('policy') == 'SNIP':
            result['studio_preview'] = True
            duration = info.get('full_duration')
            if isinstance(duration, (int, float)) and duration > 30000:
                result['duration'] = duration / 1000
        return result


class StudioSoundcloudIE(SoundcloudIE, plugin_name='studio'):
    # The artwork is already available in the search result.
    _ARTWORK_MAP = StudioSoundcloudSearchIE._ARTWORK_MAP

    def _extract_info_dict(self, info, *args, **kwargs):
        # A player needs the public stream. Checking the separate original
        # file can add an account prompt and a HEAD round trip before playback.
        preview = self.get_param('simulate')
        if preview and (info.get('media') or {}).get('transcodings'):
            info = dict(info, downloadable=False)
        result = super()._extract_info_dict(info, *args, **kwargs)
        formats = result.get('formats') or []
        if info.get('policy') == 'SNIP':
            # A clipped stream is not always tagged in its URL. Keep the provider's
            # explicit excerpt flag even when the format name looks like full audio.
            for fmt in formats:
                if 'preview' not in fmt.get('format_id', ''):
                    fmt['format_id'] = fmt.get('format_id', '') + '_preview'
        if not preview and formats and all('preview' in f.get('format_id', '') for f in formats):
            raise ExtractorError('SoundCloud preview only', expected=True)
        return result


class StudioSoundcloudRadioIE(SoundcloudBaseIE):
    """One public related list. Keep the metadata already present in the response."""
    _request_webpage = _catalog_request(SoundcloudBaseIE._request_webpage)
    IE_NAME = 'studio:sc-radio'
    _VALID_URL = r'^studio-sc-radio:(?P<id>[1-9]\d*)$'
    _ARTWORK_MAP = StudioSoundcloudSearchIE._ARTWORK_MAP

    def _real_extract(self, url):
        track = self._match_id(url)
        path = SoundcloudRelatedIE._BASE_URL_MAP['recommended'] % track
        data = self._call_api(self._API_V2_BASE + path, track, headers=self._HEADERS,
                              query={'limit': 36, 'linked_partitioning': 1})
        rows = []
        for item in data['collection'][:36]:
            if (not isinstance(item, dict) or not item.get('uri') or not item.get('id')
                    or item.get('streamable') is not True or item.get('policy') in ('BLOCK', 'SNIP')
                    or item.get('sharing', 'public') != 'public' or str(item['id']) == track):
                continue
            rows.append(self.url_result(
                item['uri'], SoundcloudIE.ie_key(), **self._extract_info_dict(item, extract_flat=True)))
        return self.playlist_result(rows, track, 'Related')
