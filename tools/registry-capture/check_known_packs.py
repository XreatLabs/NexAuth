#!/usr/bin/env python3
"""Check which clients may receive the bundled registries without their contents.

Since 1.20.5 a server can leave out the contents of registry entries that are part of a data pack
the client confirmed to have. The client then loads them from its own files, and disconnects if one
is missing. This compares every entry of the bundled registry data with Mojang's client jars, for
the versions listed in KnownPacks.java. Run it after changing either of them:

    python3 -I tools/registry-capture/check_known_packs.py [protocol...]
"""

import gzip
import io
import json
import os
import re
import struct
import sys
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)

import capture  # noqa: E402

LIMBO = os.path.join(ROOT, "Plugin/src/main/java/xyz/xreatlabs/nexauth/velocity/limbo")
RESOURCES = os.path.join(ROOT, "Plugin/src/main/resources/dimension")


class RemoteFile(io.RawIOBase):
    """Reads parts of a file over HTTP, so that checking a jar does not take downloading it."""

    def __init__(self, url):
        self.url = url
        self.position = 0
        head = urllib.request.Request(url, method="HEAD")
        with urllib.request.urlopen(head, timeout=30) as response:
            self.size = int(response.headers["Content-Length"])

    def readable(self):
        return True

    def seekable(self):
        return True

    def tell(self):
        return self.position

    def seek(self, offset, whence=os.SEEK_SET):
        base = {os.SEEK_SET: 0, os.SEEK_CUR: self.position, os.SEEK_END: self.size}[whence]
        self.position = base + offset
        return self.position

    def readinto(self, buffer):
        end = min(self.position + len(buffer), self.size)
        if end <= self.position:
            return 0
        headers = {"Range": f"bytes={self.position}-{end - 1}"}
        request = urllib.request.Request(self.url, headers=headers)
        with urllib.request.urlopen(request, timeout=60) as response:
            data = response.read()
        buffer[: len(data)] = data
        self.position += len(data)
        return len(data)


def read_nbt(data):
    """Parses NBT into dicts and lists; numeric arrays are skipped."""
    stream = io.BytesIO(data)

    def number(form):
        return struct.unpack(">" + form, stream.read(struct.calcsize(">" + form)))[0]

    def string():
        return stream.read(number("H")).decode("utf-8", "replace")

    def payload(tag):
        if 1 <= tag <= 6:
            return number("bhiqfd"[tag - 1])
        if tag == 8:
            return string()
        if tag == 9:
            element = number("b")
            return [payload(element) for _ in range(number("i"))]
        if tag == 10:
            compound = {}
            while (child := number("b")) != 0:
                name = string()
                compound[name] = payload(child)
            return compound
        width = {7: 1, 11: 4, 12: 8}[tag]
        stream.seek(number("i") * width, os.SEEK_CUR)
        return None

    tag = number("b")
    string()
    return payload(tag)


def java_source(name):
    with open(os.path.join(LIMBO, name), encoding="utf-8") as file:
        return file.read()


def tables():
    """The registry file and the offered versions per protocol, as the plugin has them."""
    configuration = java_source("RegistryData.java").split("CONFIGURATION =")[1].split(";")[0]
    files = dict(re.findall(r'Map\.entry\((\d+), "(\w+)"\)', configuration))
    offered = {
        protocol: re.findall(r'"([^"]+)"', versions)
        for protocol, versions in re.findall(
            r"Map\.entry\((\d+), List\.of\(([^)]*)\)\)", java_source("KnownPacks.java")
        )
    }
    if not files or files.keys() != offered.keys():
        sys.exit("KnownPacks and RegistryData do not list the same protocols")
    return files, offered


def main(only):
    files, offered = tables()
    manifest = {v["id"]: v["url"] for v in capture.fetch_json(capture.MANIFEST)["versions"]}
    failed = False
    for protocol, versions in offered.items():
        if only and protocol not in only:
            continue
        with open(os.path.join(RESOURCES, f"codec_{files[protocol]}.nbt"), "rb") as file:
            codec = read_nbt(gzip.decompress(file.read()))
        wanted = {
            f"data/minecraft/{registry.split(':')[1]}/{entry['name'].split(':')[1]}.json"
            for registry, content in codec.items()
            for entry in content["value"]
        }
        for version in versions:
            url = capture.fetch_json(manifest[version])["downloads"]["client"]["url"]
            with zipfile.ZipFile(io.BufferedReader(RemoteFile(url), 1 << 20)) as jar:
                missing = sorted(wanted - set(jar.namelist()))
                info = json.loads(jar.read("version.json"))
            problems = [f"lacks {len(missing)} entries: {missing[:5]}"] if missing else []
            if str(info["protocol_version"]) != protocol:
                problems.append(f"speaks protocol {info['protocol_version']}")
            if info["id"] != version:
                problems.append(f"calls itself {info['id']}")
            print(f"{protocol} {version}: {len(wanted)} entries, {'; '.join(problems) or 'ok'}")
            failed |= bool(problems)
    if failed:
        sys.exit("FAILED")


if __name__ == "__main__":
    main(set(sys.argv[1:]))
