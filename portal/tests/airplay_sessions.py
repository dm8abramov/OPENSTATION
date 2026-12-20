"""Silent AirPlay handoff test. Use an idle receiver via adb forward, as this takes over playback."""
import argparse
import socket
import time

SDP = (
    "v=0\r\no=iTunes 101 0 IN IP4 127.0.0.1\r\ns=iTunes\r\n"
    "c=IN IP4 127.0.0.1\r\nt=0 0\r\nm=audio 0 RTP/AVP 96\r\n"
    "a=rtpmap:96 AppleLossless\r\na=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100\r\n"
)
TRANSPORT = "Transport: RTP/AVP/UDP;unicast;mode=record;control_port=23456;timing_port=23457\r\n"


class Sender:
    def __init__(self, port, name):
        self.socket = socket.create_connection(("127.0.0.1", port), timeout=3)
        self.name = name
        self.seq = 0

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.socket.close()

    def request(self, method, expected=200, headers="", body=""):
        self.seq += 1
        data = (
            f"{method} rtsp://127.0.0.1/101 RTSP/1.0\r\nCSeq: {self.seq}\r\n"
            f"User-Agent: AirPlay/750\r\nX-Apple-Client-Name: {self.name}\r\n"
            f"{headers}Content-Length: {len(body)}\r\n\r\n{body}"
        )
        self.socket.sendall(data.encode("ascii"))
        reply = b""
        while b"\r\n\r\n" not in reply:
            chunk = self.socket.recv(4096)
            if not chunk or len(reply) > 16384:
                raise RuntimeError(f"No valid response to {self.name} {method}")
            reply += chunk
        status = reply.split(b"\r\n", 1)[0].decode("ascii")
        if not status.startswith(f"RTSP/1.0 {expected} "):
            raise AssertionError(f"{self.name} {method} expected {expected}, got {status}")

    def announce(self):
        self.request("ANNOUNCE", headers="Content-Type: application/sdp\r\n", body=SDP)

    def start(self):
        self.request("SETUP", headers=TRANSPORT)
        self.request("RECORD", headers="Range: npt=0-\r\nRTP-Info: seq=10;rtptime=1000\r\n")

    def expect_disconnected(self):
        try:
            if self.socket.recv(1):
                raise AssertionError(f"Unexpected data for {self.name}")
        except ConnectionResetError:
            pass


def check(port):
    with Sender(port, "Mac") as mac, Sender(port, "iPhone") as phone:
        mac.announce()
        mac.start()
        time.sleep(0.25)
        # Browsing the list and abandoning setup must leave playback alone.
        with Sender(port, "probe") as probe:
            probe.request("OPTIONS")
            probe.announce()
            probe.request("SETUP", 451, "Transport: RTP/AVP/UDP;unicast;mode=record\r\n")
        phone.request("OPTIONS")
        phone.announce()
        mac.request("OPTIONS")
        start = time.monotonic()
        phone.start()
        mac.expect_disconnected()
        first = time.monotonic() - start
        phone.request("OPTIONS")
        phone.request("FLUSH", headers="RTP-Info: seq=11;rtptime=1352\r\n")
        with Sender(port, "Mac") as returning:
            returning.announce()
            start = time.monotonic()
            returning.start()
            phone.expect_disconnected()
            second = time.monotonic() - start
            returning.request("TEARDOWN")

    with Sender(port, "iPhone") as final:
        final.announce()
        final.start()
        final.request("TEARDOWN")
    print(f"Mac -> iPhone {first:.3f}s, iPhone -> Mac {second:.3f}s, reconnect OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("port", type=int, help="Local port forwarded to TCP 5000")
    check(parser.parse_args().port)
