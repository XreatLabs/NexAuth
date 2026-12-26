#!/usr/bin/env python3
"""Rebuild the embedded limbo's registry resources from official Minecraft servers.

For each version this downloads Mojang's server jar, boots it, joins as a client that claims to
know no data packs (so the server must send every registry entry in full), and writes
Plugin/src/main/resources/dimension/codec_<name>.nbt and tags_<name>.nbt.

Running it accepts the Minecraft EULA (https://aka.ms/MinecraftEULA) for the throwaway servers it
starts. Needs a JDK new enough for the newest requested version. Works from 1.21.2 on.

    python3 -I tools/registry-capture/capture.py 26.4.1 [more versions...]
"""

import gzip
import hashlib
import http.client
import io
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import time
import urllib.request
import zipfile

MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
# Seconds a download may stall before it is given up.
TIMEOUT = 60
# 1.21.2. Earlier servers lack the packet report or use other packet names, and before 1.20.5
# there is no known-packs exchange either.
OLDEST_PROTOCOL = 768
RESOURCES = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "../../Plugin/src/main/resources/dimension"
)


def fetch_json(url):
    with urllib.request.urlopen(url, timeout=TIMEOUT) as response:
        return json.load(response)


def download_server(version, directory):
    entry = next(v for v in fetch_json(MANIFEST)["versions"] if v["id"] == version)
    path = os.path.join(directory, f"server-{version}.jar")
    expected = fetch_json(entry["url"])["downloads"]["server"]
    with urllib.request.urlopen(expected["url"], timeout=TIMEOUT) as response, open(path, "wb") as jar:
        shutil.copyfileobj(response, jar)
    # A connection that closes early ends the copy without an error.
    with open(path, "rb") as jar:
        if hashlib.file_digest(jar, "sha1").hexdigest() != expected["sha1"]:
            raise OSError("incomplete or corrupt server jar")
    return path


def packet_ids(jar, directory):
    subprocess.run(
        ["java", "-DbundlerMainClass=net.minecraft.data.Main", "-jar", jar, "--reports"],
        cwd=directory,
        check=True,
        stdout=subprocess.DEVNULL,
    )
    with open(os.path.join(directory, "generated/reports/packets.json")) as report:
        return json.load(report)


def varint(value):
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        out.append(byte | (0x80 if value else 0))
        if not value:
            return bytes(out)


def read_varint(stream):
    result = 0
    for shift in range(0, 35, 7):
        raw = stream.read(1)
        if not raw:
            raise EOFError("connection closed")
        result |= (raw[0] & 0x7F) << shift
        if not raw[0] & 0x80:
            return result
    raise ValueError("varint too long")


def string(value):
    data = value.encode()
    return varint(len(data)) + data


def read_string(stream):
    return stream.read(read_varint(stream)).decode()


# Payload sizes of the fixed-width NBT tag types.
FIXED = {1: 1, 2: 2, 3: 4, 4: 8, 5: 4, 6: 8}


def skip_nbt(stream, tag):
    """Advances past the payload of one NBT tag."""
    if tag in FIXED:
        stream.read(FIXED[tag])
    elif tag in (7, 11, 12):  # byte, int and long arrays
        stream.read(struct.unpack(">i", stream.read(4))[0] * {7: 1, 11: 4, 12: 8}[tag])
    elif tag == 8:
        stream.read(struct.unpack(">H", stream.read(2))[0])
    elif tag == 9:
        item = stream.read(1)[0]
        for _ in range(struct.unpack(">i", stream.read(4))[0]):
            skip_nbt(stream, item)
    elif tag == 10:
        while True:
            child = stream.read(1)[0]
            if child == 0:
                return
            stream.read(struct.unpack(">H", stream.read(2))[0])
            skip_nbt(stream, child)
    else:
        raise ValueError(f"unknown NBT tag {tag}")


class Client:
    def __init__(self, port):
        self.socket = socket.create_connection(("127.0.0.1", port), timeout=30)
        self.stream = self.socket.makefile("rb")

    def send(self, packet_id, payload=b""):
        body = varint(packet_id) + payload
        self.socket.sendall(varint(len(body)) + body)

    def receive(self):
        frame = self.stream.read(read_varint(self.stream))
        data = io.BytesIO(frame)
        return read_varint(data), data


def capture(port, protocol, ids):
    def server_id(state, name):
        return ids[state]["clientbound"]["minecraft:" + name]["protocol_id"]

    def client_id(state, name):
        return ids[state]["serverbound"]["minecraft:" + name]["protocol_id"]

    client = Client(port)
    client.send(0, varint(protocol) + string("localhost") + struct.pack(">H", port) + varint(2))
    client.send(client_id("login", "hello"), string("Capture") + bytes(16))
    packet_id, data = client.receive()
    if packet_id != server_id("login", "login_finished"):
        raise RuntimeError(f"login failed: id {packet_id} {data.read()!r}")
    client.send(client_id("login", "login_acknowledged"))

    registries, tags = {}, None
    while True:
        packet_id, data = client.receive()
        if packet_id == server_id("configuration", "select_known_packs"):
            client.send(client_id("configuration", "select_known_packs"), varint(0))
        elif packet_id == server_id("configuration", "registry_data"):
            name = read_string(data)
            entries = []
            for _ in range(read_varint(data)):
                key = read_string(data)
                element = None
                if data.read(1)[0]:
                    tag = data.read(1)[0]
                    start = data.tell()
                    skip_nbt(data, tag)
                    end = data.tell()
                    data.seek(start)
                    element = (tag, data.read(end - start))
                entries.append((key, element))
            registries[name] = entries
        elif packet_id == server_id("configuration", "update_tags"):
            tags = {}
            for _ in range(read_varint(data)):
                registry = read_string(data)
                tags[registry] = {}
                for _ in range(read_varint(data)):
                    name = read_string(data)
                    tags[registry][name] = [read_varint(data) for _ in range(read_varint(data))]
        elif packet_id == server_id("configuration", "finish_configuration"):
            return registries, tags


def name_bytes(name):
    data = name.encode()
    return struct.pack(">H", len(data)) + data


def named(tag, name, payload):
    return bytes([tag]) + name_bytes(name) + payload


def compound(*members):
    return b"".join(members) + b"\x00"


def nbt_list(tag, payloads):
    return bytes([tag if payloads else 0]) + struct.pack(">i", len(payloads)) + b"".join(payloads)


def write_resource(path, root):
    # A named root compound, gzipped without a timestamp. Servers do not send entries in a stable
    # order, so regenerated files can differ in bytes while holding the same data.
    with open(path, "wb") as out, gzip.GzipFile(fileobj=out, mode="wb", mtime=0, filename="") as gz:
        gz.write(named(10, "", root))


def codec_nbt(registries):
    members = []
    for registry, entries in registries.items():
        values = []
        for index, (key, element) in enumerate(entries):
            fields = [named(8, "name", name_bytes(key)), named(3, "id", struct.pack(">i", index))]
            if element:
                fields.append(named(element[0], "element", element[1]))
            values.append(compound(*fields))
        members.append(
            named(
                10,
                registry,
                compound(
                    named(8, "type", name_bytes(registry)),
                    named(9, "value", nbt_list(10, values)),
                ),
            )
        )
    return compound(*members)


def tags_nbt(tags):
    return compound(
        *(
            named(
                10,
                registry,
                compound(
                    *(
                        named(9, name, nbt_list(3, [struct.pack(">i", i) for i in ids]))
                        for name, ids in names.items()
                    )
                ),
            )
            for registry, names in tags.items()
        )
    )


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def start_server(jar, directory):
    """Boots the server and returns its process and port once it accepts connections."""
    log_path = os.path.join(directory, "server.log")
    for _ in range(3):
        port = free_port()
        with open(os.path.join(directory, "server.properties"), "w") as properties:
            properties.write(
                f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nwhite-list=false\n"
                "network-compression-threshold=-1\nlevel-type=minecraft\\:flat\n"
            )
        with open(log_path, "w") as log:
            server = subprocess.Popen(
                ["java", "-jar", jar, "nogui"],
                cwd=directory,
                stdin=subprocess.PIPE,
                stdout=log,
                stderr=subprocess.STDOUT,
            )
        deadline = time.time() + 300
        while True:
            with open(log_path) as log:
                output = log.read()
            # The port was only free when it was picked; another process may have taken it since.
            taken = "FAILED TO BIND TO PORT" in output
            if "Done (" in output:
                return server, port
            if taken or server.poll() is not None or time.time() > deadline:
                break
            time.sleep(1)
        server.kill()
        server.wait()
        if not taken:
            break
    raise RuntimeError(f"server did not start:\n{output[-3000:]}")


def run(version):
    with tempfile.TemporaryDirectory() as directory:
        try:
            jar = download_server(version, directory)
        except (OSError, http.client.HTTPException) as error:
            sys.exit(f"{version}: download failed ({error}); run again to retry")
        with zipfile.ZipFile(jar) as archive:
            protocol = json.loads(archive.read("version.json"))["protocol_version"]
        if protocol < OLDEST_PROTOCOL:
            sys.exit(f"{version}: capture needs 1.21.2 or newer")
        ids = packet_ids(jar, directory)
        with open(os.path.join(directory, "eula.txt"), "w") as eula:
            eula.write("eula=true\n")
        server, port = start_server(jar, directory)
        try:
            registries, tags = capture(port, protocol, ids)
        finally:
            server.terminate()
            server.wait(timeout=60)

    suffix = version.replace(".", "_")
    write_resource(os.path.join(RESOURCES, f"codec_{suffix}.nbt"), codec_nbt(registries))
    write_resource(os.path.join(RESOURCES, f"tags_{suffix}.nbt"), tags_nbt(tags))
    print(f"{version}: protocol {protocol}, {len(registries)} registries, {len(tags)} tag sets")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    for requested in sys.argv[1:]:
        run(requested)
