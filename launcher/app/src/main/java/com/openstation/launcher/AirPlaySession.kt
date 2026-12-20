package com.openstation.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.Messenger
import com.hkfuertes.shairport.Engine
import org.json.JSONObject
import java.util.concurrent.Executors

/** Lives in :airplay. Only transport commands and display data cross the binder. */
internal class AirPlaySession(private val listener: Messenger) {
    private val worker = HandlerThread("AirPlayMedia").apply { start() }
    private val handler = Handler(worker.looper)
    private val commands = Executors.newSingleThreadExecutor()
    private var metadata = AirPlayMetadata()
    private val pendingDmap = mutableMapOf<Int, AirPlayMetadata>()
    private var modern = false
    private var dacp: AirPlayDacp? = null
    private var cover: Bitmap? = null
    @Volatile private var session = -1
    private var inFlight = 0
    private var lastSent: AirPlayMetadata? = null
    private var lastCover: Bitmap? = null
    private var lastControl = false

    val controller = Messenger(Handler(worker.looper) { msg ->
        if (msg.what == Engine.TRANSPORT && msg.arg1 == session && session >= 0 && inFlight < 4) {
            sendCommand(session, msg.arg2)
        }
        true
    })

    private fun sendCommand(target: Int, command: Int) {
        val classic = dacp
        val useModern = modern
        inFlight++
        commands.execute {
            val ok = runCatching {
                session == target && if (useModern) Engine.transport(target, command)
                    else classic?.send(command) == true
            }.getOrDefault(false)
            handler.post {
                inFlight--
                if (session != target) return@post
                if (!ok) {
                    send(Engine.REJECTED, target)
                } else if (!useModern && (command == 1 || command == 2)) {
                    metadata = metadata.copy(playing = command == 2 && !metadata.playing)
                    publish()
                }
            }
        }
    }

    private fun send(event: Int, id: Int, payload: Bundle? = null) {
        runCatching {
            listener.send(Message.obtain(null, event, id, 0).apply {
                if (payload != null) data = payload
            })
        }
    }

    // Values match portal_media_kind in portal_media.h.
    fun receive(id: Int, kind: Int, bytes: ByteArray) {
        handler.post {
            // Classic senders can supply the first track between SETUP and RECORD.
            // Keep it private to that connection until its player actually starts.
            if (kind == 6 && session != id) {
                pendingDmap[id] = (pendingDmap[id] ?: AirPlayMetadata()).withDmap(bytes)
                return@post
            }
            if (kind == 2) pendingDmap.remove(id)
            if (kind == 1 && session == id && modern) {
                // A new audio stream on the same route can resume without resending the track.
                metadata = metadata.copy(playing = true)
            } else if (kind == 1) {
                val fields = bytes.toString(Charsets.US_ASCII).split('\n')
                if (fields.size != 4) return@post
                clear()
                session = id
                modern = fields[0] == "1"
                if (!modern) {
                    pendingDmap.remove(id)?.let { metadata = it }
                    dacp = AirPlayDacp(Engine.nsd, handler, fields[1], fields[2], fields[3], ::publish)
                    dacp?.start()
                }
            } else if (session != id) return@post
            when (kind) {
                2 -> {
                    clear()
                    send(Engine.ENDED, id)
                    return@post
                }
                3, 4 -> metadata = metadata.copy(playing = kind == 3)
                5 -> {
                    val info = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull() ?: return@post
                    val replace = info.optBoolean("replace")
                    val base = if (replace) AirPlayMetadata(playing = metadata.playing) else metadata
                    metadata = AirPlayMetadata(
                        AirPlayMetadata.clean(info.optString("title", base.title)),
                        AirPlayMetadata.clean(info.optString("artist", base.artist)),
                        AirPlayMetadata.clean(info.optString("album", base.album)),
                        if (info.has("rate")) info.optDouble("rate") > 0 else base.playing
                    )
                    if (replace || metadata.title != lastSent?.title) cover = null
                }
                6 -> {
                    val next = metadata.withDmap(bytes)
                    if (next.title != metadata.title) cover = null
                    metadata = next
                }
                7 -> cover = decodeCover(bytes)
            }
            publish()
        }
    }

    private fun decodeCover(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 384)
            options.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun publish() {
        if (session < 0) return
        val canControl = modern || dacp?.available == true
        if (metadata == lastSent && cover === lastCover && canControl == lastControl) return
        send(Engine.MEDIA, session, Bundle().apply {
            putString("title", metadata.title)
            putString("artist", metadata.artist)
            putString("album", metadata.album)
            putBoolean("playing", metadata.playing)
            putBoolean("control", canControl)
            if (lastCover !== cover || lastSent == null) putParcelable("cover", cover)
        })
        lastCover = cover
        lastControl = canControl
        lastSent = metadata
    }

    private fun clear() {
        session = -1
        dacp?.close()
        dacp = null
        cover = null
        lastSent = null
        lastCover = null
        metadata = AirPlayMetadata()
    }

    fun close() {
        handler.post {
            clear()
            commands.shutdownNow()
            worker.quit()
        }
    }
}
