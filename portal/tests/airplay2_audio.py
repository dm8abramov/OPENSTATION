"""Loopback-only audio smoke test for the AVD built with PORTAL_TEST_PTP_PORTS=ON."""
import argparse
import asyncio
from contextlib import contextmanager, ExitStack
import socket
import struct
import subprocess
import time

import av
import airplay2_sessions as sessions

CLOCK = 0x0200000000000042
HOST = "127.0.0.1"
APP = "com.openstation.launcher.sberportal"


def adb(*args):
    return subprocess.check_output(["adb", "-s", sessions.serial, *args])


@contextmanager
def redirect(kind, host, guest):
    reply = adb("emu", "redir", "add", f"{kind}:{host}:{guest}")
    if b"OK" not in reply:
        raise RuntimeError(reply)
    try:
        yield
    finally:
        adb("emu", "redir", "del", f"{kind}:{host}")


def silence():
    encoder = av.CodecContext.create("alac", "w")
    encoder.sample_rate = 44100
    encoder.layout = "stereo"
    encoder.format = "s16p"
    encoder.open()
    frame = av.AudioFrame(format="s16p", layout="stereo", samples=352)
    frame.sample_rate = 44100
    for plane in frame.planes:
        plane.update(bytes(plane.buffer_size))
    packet, = encoder.encode(frame) + encoder.encode(None)
    return bytes(packet)


def clock_packet(kind, seq, payload):
    header = struct.pack(">BBH2xH12xQHHBb", 0x10 | kind, 2, 34 + len(payload),
                         0x600 if kind == 0 else 0x400, CLOCK, 1, seq, {0: 0, 8: 2, 11: 5}[kind], -3)
    return header + payload


async def play(rtsp, protocol):
    encoded = silence()
    with ExitStack() as stack:
        for host, guest in [(16319, 10319), (16320, 10320), (16321, protocol.context.control_port),
                            (16322, protocol.context.server_port)]:
            stack.enter_context(redirect("udp", host, guest))
        event, general, control = [stack.enter_context(socket.socket(socket.AF_INET, socket.SOCK_DGRAM))
                                   for _ in range(3)]
        event.bind((HOST, 11319))
        general.bind((HOST, 11320))
        transport, _ = await asyncio.get_running_loop().create_datagram_endpoint(
            asyncio.DatagramProtocol, remote_addr=(HOST, 16322))
        stack.callback(transport.close)
        await rtsp.record()
        base = time.monotonic_ns()
        for packet in range(800):
            at = base + packet * 352 * 10**9 // 44100
            await asyncio.sleep(max(0, (at - time.monotonic_ns()) / 10**9))
            if packet % 120 == 0:
                announce = struct.pack(">13xBIBQHB", 128, 0xF8FEFFFF, 128, CLOCK, 0, 0xA0)
                general.sendto(clock_packet(11, packet, announce), (HOST, 16320))
            if packet % 15 == 0:
                now = time.monotonic_ns()
                event.sendto(clock_packet(0, packet, bytes(10)), (HOST, 16319))
                seconds, ns = divmod(now, 10**9)
                general.sendto(clock_packet(8, packet, struct.pack(">HII", 0, seconds, ns)), (HOST, 16320))
            frame = 1000000 + packet * 352
            if packet % 60 == 0:
                sync = struct.pack(">BBHIQIQ", 0x90 if not packet else 0x80, 215, 7,
                                   frame - 77175, at, frame, CLOCK)
                control.sendto(sync, (HOST, 16321))
            protocol.context.rtpseq = packet + 1
            header = struct.pack(">BBHII", 128, 96 if packet else 224, packet + 1, frame, rtsp.session_id)
            await protocol.send_audio_packet(transport, header, encoded)
        shm = adb("exec-out", "run-as", APP, "cat", "files/ptp/nqptp")
        actual = struct.unpack_from("<Q", shm, 8)[0]
        print("PTP clock:", hex(actual), flush=True)
        assert actual == CLOCK
        track = adb("shell", 'pid=$(pidof ' + APP + ':airplay); '
                    'dumpsys media.audio_flinger | grep -E "yes +$pid " | head -1')
        assert b"44100" in track, track
        print("Active Android 44.1 kHz track after 800 encrypted ALAC packets", flush=True)


async def check():
    with redirect("tcp", 63731, 7000):
        async with sessions.connect(63731) as (rtsp, protocol):
            await play(rtsp, protocol)
            response = await rtsp.exchange("TEARDOWN", body={"streams": [{"type": 96}]})
            assert response.code == 200
            await asyncio.sleep(0.5)
            stopped = adb("shell", 'pid=$(pidof ' + APP + ':airplay); '
                          'dumpsys media.audio_flinger | grep -E "yes +$pid " | head -1')
            assert not stopped, stopped
            print("Audio stream paused, resuming on the same connection", flush=True)
            await protocol.setup_audio_stream(23456)
            await play(rtsp, protocol)
            await rtsp.teardown(1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("emulator")
    sessions.serial = parser.parse_args().emulator
    if not sessions.serial.startswith("emulator-"):
        parser.error("Use a test emulator")
    asyncio.run(asyncio.wait_for(check(), timeout=40))
