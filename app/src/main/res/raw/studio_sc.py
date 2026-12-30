from yt_dlp.extractor.soundcloud import SoundcloudIE, SoundcloudSearchIE
from yt_dlp.utils import ExtractorError


class StudioSoundcloudSearchIE(SoundcloudSearchIE, plugin_name='studio'):
    # Even flat searches probe each original cover with a blocking HEAD.
    # The result list only needs the sizes generated from the artwork URL.
    _ARTWORK_MAP = {name: size for name, size in SoundcloudSearchIE._ARTWORK_MAP.items()
                    if name in ('large', 't300x300')}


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
        if not preview and formats and all('preview' in f['format_id'] for f in formats):
            raise ExtractorError('SoundCloud preview only', expected=True)
        return result
