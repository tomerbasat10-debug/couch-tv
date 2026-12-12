package app.couchtv.launcher

import android.app.Application

/** Starts the crash guard before anything else in the app runs (CrashGuard.kt). */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Debug builds: disk or network on the main thread, and leaked closables, show in logcat (tag StrictMode)
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            android.os.StrictMode.setVmPolicy(android.os.StrictMode.VmPolicy.Builder().detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects().detectActivityLeaks().penaltyLog().build())
        }
        CrashGuard.install(this)
        TclPlaceholderInput.enableIfTcl(this)   // TCL only, issue #94
        // Matter: only with devices added before (their live state); otherwise on the smart home page's first ask
        MatterBoot.atStart(this)
        WakeReturn.publishSwitchOn(this)   // the computer reads whether to open Couch TV at switch on
        WakeReturn.ensureReceiver(this)   // a wake is known even with the Home button watch off
        WatchRepair.schedule(this)   // puts the Home button watch back if the TV kills the app
    }
}
