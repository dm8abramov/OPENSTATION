"""AirPlay 2 setup and takeover on a local Android test emulator. Requires pyatv 0.18."""
import argparse
import asyncio
from contextlib import asynccontextmanager
import plistlib
import subprocess
from uuid import uuid4

from pyatv.auth.hap_pairing import TRANSIENT_CREDENTIALS
from pyatv.protocols.raop.protocols import StreamContext
from pyatv.protocols.raop.protocols.airplayv2 import AirPlayV2
from pyatv.support.http import http_connect
from pyatv.support.rtsp import RtspSession


class PortalSession(RtspSession):
    """Use PTP negotiation instead of pyatv's NTP, and forward the event connection."""

    event_forward = None

    async def setup(self, headers=None, body=None):
        if "streams" not in body:
            body.update(timingProtocol="PTP", groupUUID=str(uuid4()).upper(),
                        timingPeerInfo={"Addresses": ["127.0.0.1"], "ID": body["deviceID"]})
        else:
            body["streams"][0].update(ct=2, audioFormat=0x40000)  # ALAC, 44.1 kHz stereo
        response = await super().setup(headers, body)
        payload = plistlib.loads(response.body)
        if "eventPort" in payload:
            assert payload["timingPort"] == 0 and payload["timingPeerInfo"]["Addresses"]
            self.event_forward = forward("tcp:0", f'tcp:{payload["eventPort"]}')
            payload["eventPort"] = int(self.event_forward)
            return response._replace(body=plistlib.dumps(payload, fmt=plistlib.FMT_BINARY))
        return response


@asynccontextmanager
async def connect(port):
    http = await http_connect("127.0.0.1", port)
    rtsp = PortalSession(http)
    context = StreamContext()
    context.credentials = TRANSIENT_CREDENTIALS
    protocol = AirPlayV2(context, rtsp)
    try:
        info = await rtsp.info()
        assert info.get("name") == "SberPortal" and info["features"] and info["pk"], info.keys()
        await protocol.setup(0, 23456)
        assert context.server_port and context.control_port
        print("AirPlay 2 PTP, event channel and audio ports OK", flush=True)
        yield rtsp, protocol
    finally:
        protocol.teardown()
        http.close()
        if rtsp.event_forward:
            forward("--remove", "tcp:" + rtsp.event_forward)


async def check():
    port = forward("tcp:0", "tcp:7000")
    try:
        async with connect(int(port)) as (first, _):
            async with connect(int(port)) as (second, _):
                assert (await second.feedback()).code == 200
                assert not first.connection.transport
                await second.teardown(1)
        print("AirPlay 2 handoff OK")
    finally:
        forward("--remove", "tcp:" + port)


def forward(*args):
    return subprocess.check_output(["adb", "-s", serial, "forward", *args], text=True).strip()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("emulator")
    serial = parser.parse_args().emulator
    if not serial.startswith("emulator-"):
        parser.error("Use a test emulator")
    asyncio.run(asyncio.wait_for(check(), timeout=25))
