#!/usr/bin/env python3
"""Build and check the distribution locally. Never upload or tag anything."""

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from xml.etree import ElementTree
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
API = ROOT / "API/build"
PLUGIN = ROOT / "Plugin/build/libs/NexAuth.jar"
PROBE = ROOT / "tools/api-probe/build/libs/NexAuthApiProbe.jar"
PACKAGE = "xyz/xreatlabs/nexauth/api/"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def classes(jar):
    return {path for path in jar.namelist() if path.endswith(".class")}


def signatures(jar, names):
    # Shading can rewrite return and parameter types even when class names match.
    home = os.environ.get("JAVA_HOME")
    javap = Path(home) / "bin/javap" if home else "javap"
    return subprocess.check_output([javap, "-public", "-s", "-classpath", jar, *names])


def check_jar(jar, version):
    require(jar.testzip() is None, f"Corrupted JAR: {jar.filename}")
    require(len(jar.namelist()) == len(set(jar.namelist())), f"Duplicate entries in {jar.filename}")
    manifest = jar.read("META-INF/MANIFEST.MF").decode().splitlines()
    require(f"Implementation-Version: {version}" in manifest, f"Wrong version in {jar.filename}")
    for path in classes(jar):
        if path.startswith("META-INF/versions/"):
            continue
        with jar.open(path) as entry:
            header = entry.read(8)
        require(int.from_bytes(header[6:], "big") <= 65, f"{path} requires a newer JVM than 21")


def main():
    os.chdir(ROOT)
    subprocess.run(["./gradlew", "check", "shadowJar", ":API:assemble"], check=True)
    subprocess.run(["tools/api-probe/build.sh"], check=True)
    pom = ElementTree.parse(API / "publications/maven/pom-default.xml")
    version = pom.findtext("{*}version")
    require(version, "Missing project version")
    binary = API / "libs" / f"API-{version}.jar"
    with ZipFile(PLUGIN) as plugin, ZipFile(binary) as api, ZipFile(PROBE) as probe:
        check_jar(plugin, version)
        check_jar(api, version)
        require(classes(api) and classes(api) == {c for c in classes(plugin) if c.startswith(PACKAGE)},
                "Embedded and standalone API classes differ")
        names = sorted(c[:-6].replace("/", ".") for c in classes(api))
        require(signatures(binary, names) == signatures(PLUGIN, names),
                "Shading changed public API signatures")
        require(not (classes(api) & classes(probe)), "The consumer bundles the API")
        for name in ("plugin.yml", "paper-plugin.yml"):
            text = plugin.read(name).decode()
            require(re.search(rf"(?m)^version: ['\"]?{re.escape(version)}['\"]?$", text),
                    f"Wrong version in {name}")
            require("xyz.xreatlabs.nexauth.paper.PaperBootstrap" in text, f"Wrong entrypoint in {name}")
        velocity = json.loads(plugin.read("velocity-plugin.json"))
        require(velocity["id"] == "nexauth" and velocity["version"] == version
                and velocity["main"] == "xyz.xreatlabs.nexauth.velocity.VelocityBootstrap",
                "Invalid Velocity descriptor")
        libraries = json.loads(plugin.read("libby.json"))["libraries"]
        require(libraries and all(lib.get("checksum") for lib in libraries), "Missing library checksums")
        for resource in ("LICENSE.txt", "FASTLOGIN_LICENSE.txt", "nexauth/messages.toml"):
            require(plugin.read(resource), f"Empty {resource}")
    with ZipFile(API / "libs" / f"API-{version}-javadoc.jar") as docs:
        require(docs.read(PACKAGE + "NexAuthPlugin.html"), "Missing API documentation")
    with ZipFile(API / "libs" / f"API-{version}-sources.jar") as sources:
        require(sources.read(PACKAGE + "NexAuthPlugin.java"), "Missing API sources")
    for file in (PLUGIN, binary):
        print(hashlib.sha256(file.read_bytes()).hexdigest(), file.relative_to(ROOT))


if __name__ == "__main__":
    main()
