package com.openstation.launcher

import android.app.Service
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.Messenger
import android.os.Process
import android.util.Log
import com.hkfuertes.shairport.Engine
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

/** Shairport calls exit(3) on shutdown and must run once per dedicated process. */
class PortalAirPlayService : Service() {
    private var multicast: WifiManager.MulticastLock? = null

    private lateinit var media: AirPlaySession
    private val clock by lazy { PortalAirPlayClock(this) }

    companion object {
        private var started = false
    }

    @Suppress("DEPRECATION")
    override fun onBind(intent: Intent): IBinder {
        if (started) Process.killProcess(Process.myPid())
        started = true
        multicast = applicationContext.getSystemService(WifiManager::class.java)
            ?.createMulticastLock("OpenStation:AirPlay")?.apply { acquire() }
        val listener = requireNotNull(intent.getParcelableExtra<Messenger>("listener"))
        media = AirPlaySession(listener)
        thread(name = "AirPlay") {
            try {
                // Stable, locally administered ID, independent of the Portal's real MAC and MQTT ID.
                val prefs = getSharedPreferences("airplay_device", MODE_PRIVATE)
                val id = prefs.getString("id", null) ?: UUID.randomUUID().toString()
                    .replace("-", "").take(10).also { check(prefs.edit().putString("id", it).commit()) }
                val useAP2 = intent.getBooleanExtra("airplay2", false) && clock.start {
                    Log.w("PortalAirPlay", "Lost PTP clock, restarting in classic mode")
                    Process.killProcess(Process.myPid())
                }
                Engine.airPlay2 = useAP2
                val config = File(filesDir, "shairport-sync.conf")
                config.writeText("""
                    general = {
                      name = "SberPortal";
                      service_type = "${if (useAP2) "airplay2" else "classic"}";
                      airplay_device_id = 0x02${id}L;
                      output_backend = "aaudio";
                      playback_mode = "stereo";
                      ignore_volume_control = "no";
                      volume_range_db = 40;
                    };
                    sessioncontrol = {
                      allow_session_interruption = "yes";
                    };
                """.trimIndent() + "\n")
                Engine.nsd = getSystemService(NsdManager::class.java)
                Engine.listener = listener
                Engine.media = media::receive
                Engine.run(arrayOf("shairport-sync", "-c", config.absolutePath))
            } catch (e: Throwable) {
                Log.e("PortalAirPlay", "Engine failed", e)
            } finally {
                clock.stop()
                Process.killProcess(Process.myPid())
            }
        }
        return media.controller.binder
    }

    override fun onDestroy() {
        Engine.media = null
        if (::media.isInitialized) media.close()
        multicast?.release()
        clock.stop()
        // Bound the lifetime of a stuck native engine even during an active stream.
        thread(name = "AirPlayStop") {
            Thread.sleep(3000)
            Process.killProcess(Process.myPid())
        }
        thread(name = "AirPlayExit") { Engine.stop() }
        super.onDestroy()
    }
}
