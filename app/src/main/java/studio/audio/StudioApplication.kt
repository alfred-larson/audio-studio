package studio.audio

import android.app.Application

class StudioApplication : Application() {

    val studio: StudioViewModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        StudioViewModel(this)
    }

    override fun onCreate() {
        super.onCreate()
        StudioLocales.refresh(this)
        studio.restoreSession()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        StudioLocales.refresh(this)
    }
}
