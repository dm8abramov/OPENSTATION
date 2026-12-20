package com.openstation.launcher

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One child per foreground service. Models are replaced atomically on APK updates. */
internal class PortalRuntime(private val context: Context) {
    val airplayToken = UUID.randomUUID().toString()
    private val prefs = context.getSharedPreferences("portal_runtime", Context.MODE_PRIVATE)
    private val root = File(context.filesDir, "openstation")
    @Volatile private var closed = false
    @Volatile private var child: Process? = null
    private var worker: Thread? = null

    private fun extract(asset: String, dest: File) {
        val entries = context.assets.list(asset).orEmpty()
        if (entries.isNotEmpty()) {
            check(dest.isDirectory || dest.mkdirs())
            entries.forEach { extract("$asset/$it", File(dest, it)) }
        } else {
            val tmp = File(dest.parentFile, dest.name + ".part")
            context.assets.open(asset).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.renameTo(dest))
        }
    }

    private fun startChild(): Process {
        val lib = File(context.applicationInfo.nativeLibraryDir)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        if (prefs.getLong("assets", 0) != version || !File(root, "cacert.pem").isFile) {
            extract("portal", root)
            check(prefs.edit().putLong("assets", version).commit())
        }
        val id = prefs.getString("id", null) ?: UUID.randomUUID().toString().replace("-", "").take(12).also {
            check(prefs.edit().putString("id", it).commit())
        }
        val log = File(root, "boot.log")
        if (log.length() > 1024 * 1024) log.renameTo(File(root, "boot.previous.log"))
        val light = context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_LIGHT)
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        return ProcessBuilder(File(lib, "libopenstationd.so").absolutePath).apply {
            directory(root)
            environment()["LD_LIBRARY_PATH"] = lib.absolutePath
            environment()["OPENSTATION_INSTALL_ID"] = id
            environment()["OPENSTATION_AIRPLAY_TOKEN"] = airplayToken
            environment()["OPENSTATION_LAN"] = if (lanEnabled(context)) "1" else "0"
            environment()["OPENSTATION_LIGHT_SENSOR"] = if (light != null) "1" else "0"
            environment()["OPENSTATION_DISPLAY"] = if (display?.isValid == true) "1" else "0"
            redirectErrorStream(true)
            redirectOutput(ProcessBuilder.Redirect.appendTo(log))
        }.start()
    }

    fun start() {
        worker = thread(name = "PortalRuntime", isDaemon = true) {
            var delay = 1000L
            while (!closed) {
                val started = android.os.SystemClock.elapsedRealtime()
                try {
                    val proc = startChild()
                    child = proc
                    if (closed) proc.destroy()
                    val code = proc.waitFor()
                    if (!closed) Log.w("PortalRuntime", "Daemon exited ($code)")
                } catch (_: InterruptedException) {
                    return@thread
                } catch (e: Exception) {
                    Log.e("PortalRuntime", "Cannot start daemon", e)
                } finally {
                    child?.destroy()
                    child = null
                }
                if (closed) break
                if (android.os.SystemClock.elapsedRealtime() - started > 60000) delay = 1000L
                try { Thread.sleep(delay) } catch (_: InterruptedException) { break }
                delay = (delay * 2).coerceAtMost(30000L)
            }
        }
    }

    fun restart() {
        val proc = child ?: return
        thread(isDaemon = true) {
            proc.destroy()
            if (!proc.waitFor(5, TimeUnit.SECONDS)) proc.destroyForcibly()
        }
    }

    fun stop() {
        closed = true
        restart()
        worker?.interrupt()
    }

    companion object {
        fun lanEnabled(context: Context) =
            context.getSharedPreferences("portal_runtime", Context.MODE_PRIVATE).getBoolean("lan", false)
    }
}
