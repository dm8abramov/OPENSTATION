package com.hkfuertes.shairport

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Message
import android.os.Messenger
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** JNI names and signatures are fixed by shairport-android v5.8.2, patch 0008 and portal.patch. */
internal object Engine {
    init { System.loadLibrary("shairport_sync") }

    @JvmStatic external fun run(arguments: Array<String>): Int
    @JvmStatic external fun stop()

    @JvmStatic external fun transport(session: Int, command: Int): Boolean
    @Volatile var media: ((Int, Int, ByteArray) -> Unit)? = null
    @JvmStatic fun onMediaEvent(session: Int, kind: Int, data: ByteArray) {
        media?.invoke(session, kind, data)
    }

    const val READY = 1
    const val FAILURE = 2
    const val PLAYBACK = 3
    const val MEDIA = 4
    const val ENDED = 5
    const val TRANSPORT = 6
    const val REJECTED = 7
    lateinit var nsd: NsdManager
    lateinit var listener: Messenger
    @Volatile var airPlay2 = false
    private val services = ConcurrentHashMap<String, Registration>()

    private fun report(event: Int) {
        runCatching { listener.send(Message.obtain(null, event, if (airPlay2) 2 else 1, 0)) }
    }

    // A group change updates a single record. Leave the other service registered.
    @JvmStatic @Synchronized
    fun mdnsPublish(type: String, name: ByteArray, port: Int, txt: Array<ByteArray>) {
        if (type != "_raop._tcp" && !(airPlay2 && type == "_airplay._tcp")) return
        services.remove(type)?.unregister()
        try {
            val info = NsdServiceInfo().apply {
                serviceType = type
                serviceName = name.toString(Charsets.UTF_8)
                setPort(port)
                for (bytes in txt) {
                    val entry = bytes.toString(Charsets.UTF_8)
                    setAttribute(entry.substringBefore('='), entry.substringAfter('=', ""))
                }
            }
            val callback = Registration(type)
            services[type] = callback
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, callback)
        } catch (e: Exception) {
            Log.e("PortalAirPlay", "Cannot register $type", e)
            report(FAILURE)
        }
    }

    @JvmStatic @Synchronized
    fun mdnsUnpublish() {
        val old = services.values.toList()
        services.clear()
        old.forEach { it.unregister() }
    }

    private class Registration(private val type: String) : NsdManager.RegistrationListener {
        private val removed = CountDownLatch(1)
        @Volatile private var registered = false

        fun unregister() {
            runCatching {
                nsd.unregisterService(this)
                removed.await(1, TimeUnit.SECONDS)
            }
        }

        override fun onServiceRegistered(info: NsdServiceInfo) {
            if (services[type] !== this) return
            registered = true
            if (services["_raop._tcp"]?.registered == true &&
                (!airPlay2 || services["_airplay._tcp"]?.registered == true)) report(READY)
        }
        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
            Log.w("PortalAirPlay", "$type registration failed ($code)")
            if (services[type] === this) report(FAILURE)
        }
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = removed.countDown()
        override fun onServiceUnregistered(info: NsdServiceInfo) = removed.countDown()
    }

    @JvmStatic fun onPlaybackStarted() = report(PLAYBACK)
}
