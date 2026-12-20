package com.openstation.launcher

import java.nio.ByteBuffer

/** The two protocols use different metadata formats, but share one active audio session. */
internal data class AirPlayMetadata(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val playing: Boolean = true
) {
    companion object {
        const val SOURCE = "airplay"
        // The numeric command values are defined by Shairport's remote/remote.h.
        fun command(action: String): Int? = when (action) {
            "PAUSE" -> 1
            "PLAY_PAUSE" -> 2
            "NEXT" -> 4
            "PREV" -> 5
            else -> null
        }
        fun clean(value: String) = value.take(512).filterNot(Char::isISOControl).trim()
    }

    /** Classic AirPlay sends a big-endian mlit container of DMAP fields. Reject truncated updates. */
    fun withDmap(bytes: ByteArray): AirPlayMetadata {
        if (bytes.size !in 8..65536) return this
        val buf = ByteBuffer.wrap(bytes)
        if (buf.int != 0x6d6c6974 || buf.int != buf.remaining()) return this // mlit
        var next = this
        while (buf.hasRemaining()) {
            if (buf.remaining() < 8) return this
            val tag = buf.int
            val size = buf.int
            if (size !in 0..buf.remaining()) return this
            if (size <= 4096) {
                fun text() = clean(String(bytes, buf.position(), size, Charsets.UTF_8))
                next = when (tag) {
                    0x6d696e6d -> next.copy(title = text())  // minm
                    0x61736172 -> next.copy(artist = text()) // asar
                    0x6173616c -> next.copy(album = text())  // asal
                    else -> next
                }
            }
            buf.position(buf.position() + size)
        }
        return next
    }
}
