package com.openstation.launcher

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread

/** Attach to the ADB-started clock, or run it unprivileged if the OS permits. */
internal class PortalAirPlayClock(context: Context) {
    private val directory = File(context.filesDir, "ptp")
    private val lease = File(directory, "external")
    private val executable = File(context.applicationInfo.nativeLibraryDir, "libnqptp.so")
    @Volatile private var child: Process? = null
    @Volatile private var closed = false

    fun start(onLoss: () -> Unit): Boolean {
        try {
            check(directory.isDirectory || directory.mkdir())
            Os.setenv("NQPTP_SHM_DIRECTORY", directory.path, true)
            if (renew()) {
                thread(name = "AirPlayClock") {
                    while (!closed) {
                        Thread.sleep(5000)
                        if (!closed && !renew()) {
                            onLoss()
                            break
                        }
                    }
                }
                return true
            }
            if (closed) return false
            val process = ProcessBuilder(executable.absolutePath)
                .redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
            child = process
            val reader = process.inputStream.bufferedReader()
            val until = System.nanoTime() + 3_000_000_000L
            while (!closed && process.isAlive && System.nanoTime() < until) {
                if (reader.ready() && reader.readLine() == "ready") {
                    thread(name = "AirPlayClock") {
                        process.waitFor()
                        if (!closed) onLoss()
                    }
                    return true
                }
                Thread.sleep(50)
            }
        } catch (e: Exception) {
            Log.w("PortalAirPlay", "PTP unavailable", e)
        }
        stop()
        return false
    }

    private fun renew(): Boolean = runCatching {
        if (!lease.isFile || !File(directory, "nqptp").isFile) return false
        RandomAccessFile(lease, "rw").use { file ->
            val lock = file.channel.tryLock()
            if (lock != null) {
                lock.release() // no external clock is holding this file
                return false
            }
            lease.setLastModified(System.currentTimeMillis())
        }
    }.onFailure { Log.w("PortalAirPlay", "Cannot renew PTP lease", it) }.getOrDefault(false)

    fun stop() {
        closed = true
        val process = child ?: return
        runCatching { process.outputStream.close() }
        if (process.isAlive) process.destroy()
    }
}
