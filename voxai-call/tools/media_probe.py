"""Run against an isolated local test call only."""
import json
import os
import re
import subprocess
import sys
import time
import urllib.request
import uuid


def fs(command):
    result = subprocess.run(["fs_cli", "-H", "127.0.0.1", "-P", "8022", "-x", command], capture_output=True,
                            text=True, timeout=12 if command.endswith(" stop") else 4)
    if result.returncode or not result.stdout.strip().startswith("+OK"):
        raise RuntimeError("FreeSWITCH rejected earshot " + command.split()[2])


def probe(device, seconds=10, send=fs):
    device = str(uuid.UUID(device))
    base = os.getenv("PROBE_API", "http://127.0.0.1:8087") + "/probe/sessions"
    headers = {"Authorization": "Bearer " + os.environ["PROBE_TOKEN"]}
    request = urllib.request.Request(base, headers=headers, method="POST")
    with urllib.request.urlopen(request, timeout=3) as response:
        session = json.load(response)
    sid = session["sessionId"]
    if not re.fullmatch("[0-9a-f]{32}", sid):
        raise ValueError("Invalid session ID")
    try:
        url = session["mediaUrl"]
        prefix = os.environ["PROBE_MEDIA_BASE"].rstrip("/") + "/m/"
        if not url.startswith(prefix) or not re.fullmatch("[A-Za-z0-9_-]+", url[len(prefix):]):
            raise ValueError("Unexpected media address")
        send(f"earshot {device} start {url} codec=l16 rate=16000 proto=native vad=off")
        try:
            time.sleep(seconds)
        finally:
            send(f"earshot {device} stop")
    finally:
        request = urllib.request.Request(base + "/" + sid, headers=headers, method="DELETE")
        with urllib.request.urlopen(request, timeout=4):
            pass


if __name__ == "__main__":
    probe(sys.argv[1])
