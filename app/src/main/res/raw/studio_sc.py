from yt_dlp.extractor.soundcloud import SoundcloudSearchIE


class StudioSoundcloudSearchIE(SoundcloudSearchIE, plugin_name='studio'):
    # Even flat searches probe each original cover with a blocking HEAD.
    # The result list only needs the sizes generated from the artwork URL.
    _ARTWORK_MAP = {name: size for name, size in SoundcloudSearchIE._ARTWORK_MAP.items()
                    if name in ('large', 't300x300')}
