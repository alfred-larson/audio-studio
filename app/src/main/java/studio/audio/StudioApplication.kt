package studio.audio

import android.app.Application

class StudioApplication : Application() {
    internal val discoveryTasks by lazy { DiscoveryTasks(this) }
    internal val catalogAudio by lazy { YoutubeRepository(this) }

    // A scheduled metadata refresh must not restore a project or start the audio engine.
    val studio: StudioViewModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        StudioViewModel(this).also { it.restoreSession() }
    }

    override fun onCreate() {
        super.onCreate()
        StudioLocales.initialize(this)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        StudioLocales.refresh(this)
    }
}
