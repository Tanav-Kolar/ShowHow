package app.showhow

import android.app.Application
import app.showhow.net.Egress
import app.showhow.sanitizer.SendLog

class ShowhowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Egress.defaultBaseUrl = BuildConfig.SERVER_BASE_URL
        Egress.allowDebugUrlOverride = BuildConfig.DEBUG
        Egress.onEgress = { record -> SendLog.recordEgress(record) }
        Prefs.init(this)
    }
}
