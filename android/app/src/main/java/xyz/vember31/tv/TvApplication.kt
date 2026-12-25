package xyz.vember31.tv

import android.app.Application
import coil3.SingletonImageLoader
import xyz.vember31.tv.data.AppContainer
import xyz.vember31.tv.ui.DeviceMode

class TvApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        DeviceMode.init(this)
        container = AppContainer(this)
        SingletonImageLoader.setSafe { container.imageLoader }
    }
}
