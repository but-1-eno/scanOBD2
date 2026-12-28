package app.obd2scan

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.lang.ref.WeakReference
import kotlin.system.exitProcess

/**
 * Complete app shutdown (UI "SAIR" and notification "Parar"): releases Bluetooth, GPS and SQLite
 * (ended_at_ms + flush + WAL checkpoint), removes the foreground notification, finishes the task
 * and finally kills the process so the next launch is a cold start.
 */
internal object AppExit {
    private var activity: WeakReference<Activity>? = null
    private var exiting = false

    fun attach(activity: Activity) {
        this.activity = WeakReference(activity)
    }

    fun request(context: Context) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        if (exiting) return
        exiting = true
        val finish: () -> Unit = {
            TelemetryService.stopService(app)
            activity?.get()?.finishAndRemoveTask()
            main.postDelayed({
                Process.killProcess(Process.myPid())
                exitProcess(0)
            }, 250L)
        }
        val engine = TelemetryEngine.peek()
        if (engine == null) finish() else engine.shutdown(finish)
    }
}
