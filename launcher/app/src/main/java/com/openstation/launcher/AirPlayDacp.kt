package com.openstation.launcher

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import java.net.InetSocketAddress
import java.net.Socket

/** For classic streams, only accept the advertised service belonging to this exact RTSP peer. */
@Suppress("DEPRECATION")
internal class AirPlayDacp(
    private val nsd: NsdManager,
    private val handler: Handler,
    private val address: String,
    private val id: String,
    private val remote: String,
    private val changed: () -> Unit
) : NsdManager.DiscoveryListener {
    @Volatile private var endpoint: InetSocketAddress? = null
    private var active = false
    private var generation = 0
    val available get() = endpoint != null

    fun start() {
        if (!id.matches(Regex("[0-9A-Fa-f]{1,16}")) || !remote.matches(Regex("[0-9]{1,10}"))) return
        active = runCatching { nsd.discoverServices("_dacp._tcp.", NsdManager.PROTOCOL_DNS_SD, this) }.isSuccess
    }

    fun close() {
        if (active) runCatching { nsd.stopServiceDiscovery(this) }
        active = false
        generation++
        endpoint = null
    }

    private fun matches(info: NsdServiceInfo) =
        info.serviceName.startsWith("iTunes_Ctrl_", true) &&
            info.serviceName.substring(12).trimStart('0').equals(id.trimStart('0'), true)

    override fun onServiceFound(info: NsdServiceInfo) {
        if (!matches(info)) return
        handler.post {
            if (!active) return@post
            val token = ++generation
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, error: Int) = Unit
                    override fun onServiceResolved(service: NsdServiceInfo) {
                        val host = service.host ?: return
                        if (!host.hostAddress.orEmpty().substringBefore('%').equals(address, true) ||
                            service.port !in 1..65535) return
                        handler.post {
                            if (active && generation == token) {
                                endpoint = InetSocketAddress(host, service.port)
                                changed()
                            }
                        }
                    }
                })
            }
        }
    }

    override fun onServiceLost(info: NsdServiceInfo) {
        if (matches(info)) handler.post {
            if (active) {
                generation++
                endpoint = null
                changed()
            }
        }
    }

    override fun onDiscoveryStarted(type: String) = Unit
    override fun onDiscoveryStopped(type: String) = Unit
    override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
    override fun onStopDiscoveryFailed(type: String, code: Int) = Unit

    fun send(command: Int): Boolean {
        val dest = endpoint ?: return false
        val path = when (command) {
            1 -> "pause"
            2 -> "playpause"
            4 -> "nextitem"
            5 -> "previtem"
            else -> return false
        }
        return Socket().use { socket ->
            socket.soTimeout = 1800
            socket.connect(dest, 1800)
            if (dest !== endpoint) return false
            val host = if (address.contains(':')) "[$address]" else address
            val request = "GET /ctrl-int/1/$path HTTP/1.1\r\nHost: $host:${dest.port}\r\n" +
                "Active-Remote: $remote\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            val status = ByteArray(12)
            java.io.DataInputStream(socket.getInputStream()).readFully(status)
            String(status, Charsets.US_ASCII).matches(Regex("HTTP/1[.][01] 2[0-9]{2}"))
        }
    }
}
