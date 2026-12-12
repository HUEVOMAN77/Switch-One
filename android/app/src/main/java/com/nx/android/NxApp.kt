package com.nx.android

import android.app.Application
import com.nx.android.data.AppLocale
import com.nx.android.data.AdbPairing
import com.nx.android.app.AppProcess
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * The app's own wiring: every long-lived object is built here, once, and flows one way from here — the UI
 * takes what it shows, the service takes what it runs. Nothing else builds these.
 */
@HiltAndroidApp
class NxApp : Application() {

    val isMainProcess: Boolean by lazy(LazyThreadSafetyMode.NONE) { AppProcess.isMainProcess(this) }

    @Inject lateinit var locale: AppLocale

    override fun onCreate() {
        super.onCreate()
        AppProcess.markStarted()
        if (isMainProcess) {
            installCrashLog()
            AdbPairing.attach(this, locale)
        }
    }

    /**
     * El registro de crash propio: si algo tumba la app, la pila queda en un archivo que
     * Edward puede encontrar y compartir (Android/data/<paquete>/files/crash.txt) en vez de
     * depender del diálogo del sistema. No traga nada: escribe y deja correr el manejador
     * anterior, así el proceso muere igual que sin esto.
     */
    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val dir = getExternalFilesDir(null) ?: filesDir
                java.io.File(dir, "crash.txt").writeText(
                    "hilo: ${thread.name}\n" +
                        android.util.Log.getStackTraceString(error)
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
