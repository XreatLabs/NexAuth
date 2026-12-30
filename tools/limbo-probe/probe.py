#!/usr/bin/env python3
"""Check what a vanilla client makes of the embedded limbo.

Downloads Mojang's client for each version and decodes a whole limbo session with its own packet
codecs and registry loader. Use it after adding a Minecraft version (26.1 or newer, the releases
that ship unobfuscated).

    ./gradlew shadowJar && tools/test-env/setup.sh
    python3 -I tools/limbo-probe/probe.py 26.4.1 [more versions...]

With --proxy it joins an already running Velocity stack instead, registers, and expects to be moved
to the backend:

    tools/test-env/bin/start-all.sh
    python3 -I tools/limbo-probe/probe.py --proxy 26.4.1
"""

import json
import os
import random
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tools/registry-capture"))

import capture  # noqa: E402

CACHE = os.path.join(ROOT, "run/limbo-probe")
PLUGIN = os.path.join(ROOT, "Plugin/build/libs/NexAuth.jar")
# The proxy supplies what the limbo expects to find at runtime: Netty, Adventure and SLF4J.
VELOCITY = os.environ.get("VELOCITY_JAR", os.path.join(ROOT, "run/velocity/server.jar"))


def jars_under(directory):
    return [
        os.path.join(folder, name)
        for folder, _, names in os.walk(directory)
        for name in names
        if name.endswith(".jar")
    ]


def prepare(version):
    """Fetches the client and its libraries, and compiles the probe against them."""
    directory = os.path.join(CACHE, version)
    os.makedirs(directory, exist_ok=True)
    client = os.path.join(directory, "client.jar")
    packets = os.path.join(directory, "generated/reports/packets.json")
    if not os.path.exists(client):
        manifest = capture.fetch_json(capture.MANIFEST)["versions"]
        entry = next(v for v in manifest if v["id"] == version)
        url = capture.fetch_json(entry["url"])["downloads"]["client"]["url"]
        urllib.request.urlretrieve(url, client + ".part")
        os.replace(client + ".part", client)
    if not os.path.exists(packets):
        # Running the server's data generator also unpacks the libraries the client needs.
        capture.packet_ids(capture.download_server(version, directory), directory)
    classpath = os.pathsep.join([client] + jars_under(os.path.join(directory, "libraries")))
    out = os.path.join(directory, "out")
    subprocess.run(
        ["javac", "-d", out, "-cp", classpath, os.path.join(HERE, "Probe.java")], check=True
    )
    return os.pathsep.join([out, classpath]), packets


def probe(version, port, command):
    classpath, packets = prepare(version)
    # A client without the vanilla data pack makes the limbo send its registries in full.
    modes = ["core"] if command else ["core", "none"]
    return all([join(version, port, command, classpath, packets, packs) for packs in modes])


def join(version, port, command, classpath, packets, packs):
    name = f"Probe{random.randrange(10**8)}"
    args = ["java", f"-Dprobe.packs={packs}", "-cp", classpath]
    args += ["Probe", str(port), packets, name]
    if command:
        args.append(command)
    result = subprocess.run(args, cwd=CACHE, capture_output=True, text=True, timeout=120)
    lines = [
        line
        for line in result.stdout.splitlines()
        if not line.startswith(("[", "SLF4J", "chat "))
    ]
    print(f"== {version} (known packs: {packs})\n" + "\n".join(lines))
    return result.returncode == 0


def main(arguments):
    proxy = "--proxy" in arguments
    versions = [a for a in arguments if a != "--proxy"]
    if not versions:
        sys.exit(__doc__)

    limbo = None
    command = None
    try:
        if proxy:
            port = 25565
            command = "register ProbePass123! ProbePass123!"
        else:
            for required in (PLUGIN, VELOCITY):
                if not os.path.exists(required):
                    sys.exit(f"missing {required}; see the usage text")
            out = os.path.join(CACHE, "limbo")
            classpath = os.pathsep.join([PLUGIN, VELOCITY])
            subprocess.run(
                ["javac", "-d", out, "-cp", classpath, os.path.join(HERE, "LimboMain.java")],
                check=True,
            )
            port = capture.free_port()
            limbo = subprocess.Popen(
                ["java", "-cp", os.pathsep.join([out, classpath]), "LimboMain", str(port)],
                cwd=CACHE,  # the proxy's logging setup writes logs/ where it runs
            )
            time.sleep(3)

        failed = []
        for version in versions:
            if not probe(version, port, command):
                failed.append(version)
            time.sleep(1)
    finally:
        if limbo:
            limbo.terminate()
            limbo.wait(timeout=30)

    if failed:
        sys.exit("FAILED: " + ", ".join(failed))
    print("all versions passed")


if __name__ == "__main__":
    main(sys.argv[1:])
