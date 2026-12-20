"""Verify the automatic clock on a test AVD with the AirPlay 2 receiver enabled."""
import argparse
import asyncio
import re
import subprocess
import xml.etree.ElementTree as ET

from pyatv.protocols.dmap import tags

import airplay2_sessions as sessions
from airplay_sessions import Sender, TRANSPORT


async def adb(*args):
    return await asyncio.to_thread(subprocess.check_output, ["adb", "-s", sessions.serial, *args])


async def clock_lines():
    # UIAutomator also sees the player below the opaque clock. Only inspect the
    # lines following the full-width time, never the dashboard's copy of the song.
    raw = await adb("exec-out", "uiautomator", "dump", "/dev/tty")
    xml, end, _ = raw.partition(b"</hierarchy>")
    assert end, "Launcher hierarchy unavailable"
    nodes = [n for n in ET.fromstring(xml + end).iter("node") if n.get("text")]
    for i, node in enumerate(nodes):
        if node.get("bounds", "").startswith("[0,") and re.fullmatch(r"\d\d:\d\d", node.get("text")):
            return [n.get("text") for n in nodes[i + 1:]]
    raise AssertionError("Clock is not visible")


async def check():
    original = re.search(rb"light = ([\d.]+)", await adb("emu", "sensor", "get", "light"))[1]
    port = sessions.forward("tcp:0", "tcp:7000")
    try:
        # Cross the light threshold to open the night clock without a long idle wait.
        for lux in (60, 5, 2, 1, 0, 1, 0):
            await adb("emu", "sensor", "set", "light", str(lux))
            await asyncio.sleep(0.6)
        await asyncio.sleep(3)
        assert await clock_lines() == []
        with Sender(int(port), "Clock") as sender:
            sender.announce()
            sender.request("SETUP", headers=TRANSPORT)

            def track(title):
                data = tags.string_tag("minm", title) + tags.string_tag("asar", "Artist")
                sender.request("SET_PARAMETER", headers="Content-Type: application/x-dmap-tagged\r\n",
                               body=tags.container_tag("mlit", data).decode("ascii"))

            track("First")
            assert await clock_lines() == []
            sender.request("RECORD", headers="Range: npt=0-\r\nRTP-Info: seq=10;rtptime=1000\r\n")
            assert await clock_lines() == ["First", "Artist"]
            track("Second")
            assert await clock_lines() == ["Second", "Artist"]
            sender.request("TEARDOWN")
        await asyncio.sleep(0.7)
        assert await clock_lines() == []
    finally:
        sessions.forward("--remove", "tcp:" + port)
        await adb("emu", "sensor", "set", "light", original.decode())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("emulator")
    sessions.serial = parser.parse_args().emulator
    if not sessions.serial.startswith("emulator-"):
        parser.error("Use a test emulator")
    asyncio.run(asyncio.wait_for(check(), timeout=60))
