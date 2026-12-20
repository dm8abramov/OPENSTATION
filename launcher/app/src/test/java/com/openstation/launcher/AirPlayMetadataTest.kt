package com.openstation.launcher

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AirPlayMetadataTest {
    private fun field(tag: String, data: ByteArray): ByteArray =
        ByteBuffer.allocate(data.size + 8).put(tag.toByteArray()).putInt(data.size).put(data).array()

    @Test fun classicTrackAndPartialArtistUpdate() {
        val fields = field("minm", "Ночное радио".toByteArray()) +
            field("asgn", "Рок".toByteArray()) + field("asal", "Альбом".toByteArray())
        val first = AirPlayMetadata(playing = false).withDmap(field("mlit", fields))
        val next = first.withDmap(field("mlit", field("asar", "Группа".toByteArray())))
        assertEquals(AirPlayMetadata("Ночное радио", "Группа", "Альбом", false), next)
    }

    @Test fun malformedPayloadNeverPartiallyReplacesTrack() {
        val current = AirPlayMetadata("Сейчас")
        val change = field("minm", "Дальше".toByteArray())
        val badSize = byteArrayOf(0, 0, 0, 0, -1, -1, -1, -1)
        for (invalid in listOf(change, field("mlit", change + badSize), field("mlit", change + byteArrayOf(1)),
            field("mlit", change).dropLast(2).toByteArray(), ByteArray(65537))) {
            assertEquals(current, current.withDmap(invalid))
        }
    }

    @Test fun onlyTransportCommandsCanBeForwarded() {
        assertEquals(1, AirPlayMetadata.command("PAUSE"))
        assertEquals(2, AirPlayMetadata.command("PLAY_PAUSE"))
        assertEquals(4, AirPlayMetadata.command("NEXT"))
        assertEquals(5, AirPlayMetadata.command("PREV"))
        assertNull(AirPlayMetadata.command("LIKE"))
        assertNull(AirPlayMetadata.command("PLAY_MY_WAVE"))
    }
}
