package com.openstation.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.util.Log
import com.hkfuertes.shairport.Engine
import org.json.JSONObject

/** All state transitions, binder events and launcher commands run on the main thread. */
internal class PortalAirPlay(private val context: Context, private val onPlayback: () -> Unit) {
    private val prefs = context.getSharedPreferences("portal_runtime", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private var connection: Connection? = null
    private var state = "stopped"
    private var retries = 0
    private var version = 0
    private var fallback = false

    /** Only the on-device settings screen can opt into the clock helper. */
    fun configure(enabled: Boolean, airPlay2: Boolean) {
        val changed = prefs.getBoolean("airplay2", false) != airPlay2
        prefs.edit().putBoolean("airplay2", airPlay2).apply()
        if (!enabled) {
            request("stop")
        } else if (connection != null && (changed || (airPlay2 && fallback))) {
            close()
            prefs.edit().putBoolean("airplay", true).apply()
            retries = 0
            fallback = false
            state = "starting"
            handler.postDelayed({ start() }, 3200)
        } else {
            request("start")
        }
    }

    fun restore() {
        if (prefs.getBoolean("airplay", false)) start()
    }

    fun request(action: String): JSONObject {
        when (action) {
            "start" -> if (state == "stopped" || state == "error") {
                prefs.edit().putBoolean("airplay", true).apply()
                retries = 0
                fallback = false
                start()
            }
            "stop" -> {
                prefs.edit().putBoolean("airplay", false).apply()
                close()
            }
            "status" -> Unit
            else -> return JSONObject().put("error", "Неизвестная команда AirPlay")
        }
        val item = JSONObject().put("installed", true).put("state", state)
        when (state) {
            "running" -> {
                item.put("version", version)
                if (version == 1 && prefs.getBoolean("airplay2", false))
                    item.put("message", "AirPlay 2 недоступен. Работает классический AirPlay.")
            }
            "starting" -> item.put("message", "Запускаем AirPlay…")
            "error" -> item.put("message", "Не удалось запустить AirPlay. Попробуйте включить снова.")
        }
        return if (action == "status") JSONObject().put("airplay", item) else item
    }

    private fun start() {
        state = "starting"
        val current = Connection(!fallback && prefs.getBoolean("airplay2", false))
        val intent = Intent(context, PortalAirPlayService::class.java).putExtra("listener", current.listener)
        intent.putExtra("airplay2", current.wantAP2)
        connection = current
        handler.postDelayed({ if (state == "starting") current.failed() }, if (current.wantAP2) 15000 else 10000)
        try {
            if (!context.bindService(intent, current, Context.BIND_AUTO_CREATE)) current.failed()
        } catch (e: Exception) {
            Log.e("PortalAirPlay", "Cannot bind receiver", e)
            current.failed()
        }
    }

    private inner class Connection(val wantAP2: Boolean) : ServiceConnection {
        val listener = Messenger(Handler(Looper.getMainLooper()) { msg ->
            if (connection === this) when (msg.what) {
                Engine.READY -> {
                    version = msg.arg1
                    fallback = wantAP2 && version == 1
                    state = "running"
                    handler.removeCallbacksAndMessages(null)
                    handler.postDelayed({ retries = 0 }, 30000)
                }
                Engine.FAILURE -> failed()
                Engine.PLAYBACK -> onPlayback()
            }
            true
        })

        override fun onServiceConnected(name: ComponentName, binder: IBinder) = Unit
        override fun onServiceDisconnected(name: ComponentName) = failed()
        override fun onBindingDied(name: ComponentName) = failed()
        override fun onNullBinding(name: ComponentName) = failed()

        fun failed() {
            if (connection !== this) return
            if (wantAP2) fallback = true
            close()
            if (retries++ < 2) {
                state = "starting"
                handler.postDelayed({ start() }, 3500)
            } else {
                state = "error"
                prefs.edit().putBoolean("airplay", false).apply()
            }
        }
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        val old = connection
        connection = null
        state = "stopped"
        if (old != null) runCatching { context.unbindService(old) }
    }
}
