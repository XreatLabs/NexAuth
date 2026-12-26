#!/usr/bin/env python3
"""End-to-end test of Paper mode premium login without a Mojang account.

Starts a matrix server with its session service pointed at a local fake, marks test users as
premium, and logs in. On 26.4.1 (the default) that is a native 26.4 client plus an older one through
ViaBackwards; on an older server, a client of the same version doing the RSA handshake.

    VERSIONS="26.4.1 1.21.11" tools/test-env/bin/paper-boundary.sh
    python3 -I tools/premium-test/run.py
    python3 -I tools/premium-test/run.py 1.21.11

26.x servers run on $JAVA25 and older ones on $JAVA21, as in paper-boundary.sh. Those before 1.20.6 are not supported here: their session service
cannot be reached by name, so NexAuth asks Mojang directly and the fake is never consulted.
"""

import glob
import hashlib
import json
import os
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
VERSION = sys.argv[1] if len(sys.argv) > 1 else "26.4.1"
SERVER = os.path.join(ROOT, "run/paper-only", VERSION)
PORT = 25565


def session_server():
    """A session service that knows only the joins made against it. Returns its port."""
    joins = {}

    class Handler(BaseHTTPRequestHandler):
        def reply(self, code, body=None):
            data = b"" if body is None else json.dumps(body).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_POST(self):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            profile = body["selectedProfile"]
            joins[body["serverId"]] = profile["id"] if isinstance(profile, dict) else profile
            self.reply(204)

        def do_GET(self):
            url = urllib.parse.urlparse(self.path)
            if url.path.endswith("/hasJoined"):
                query = dict(urllib.parse.parse_qsl(url.query))
                profile = joins.get(query.get("serverId"))
                if not profile:
                    return self.reply(204)
                found = {"id": profile.replace("-", ""), "name": query["username"]}
                return self.reply(200, found | {"properties": []})
            # Anything else is authlib asking where the services live.
            base = f"http://127.0.0.1:{self.server.server_port}/session/minecraft/"
            empty = {"endpoints": {}}
            services = ["authentication", "player", "profiles", "telemetry", "signaling"]
            discovery = {name: empty for name in services}
            discovery["product"] = "minecraft"
            discovery["session"] = {
                "endpoints": {
                    "join": {"uri": base + "join", "validUris": []},
                    "verify": {"uri": base + "hasJoined", "validUris": []},
                }
            }
            self.reply(200, {"environment": "local", "product": "minecraft", "discovery": discovery})

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server.server_port


def mark_premium(names):
    database = sqlite3.connect(os.path.join(SERVER, "plugins/NexAuth/user-data.db"))
    for name in names:
        digest = bytearray(hashlib.md5(("OfflinePlayer:" + name).encode()).digest())
        digest[6] = digest[6] & 0x0F | 0x30
        digest[8] = digest[8] & 0x3F | 0x80
        database.execute("delete from librepremium_data where last_nickname=?", (name,))
        database.execute(
            "insert into librepremium_data(uuid,premium_uuid,last_nickname) values(?,?,?)",
            (str(uuid.UUID(bytes=bytes(digest))), str(uuid.uuid4()), name),
        )
    database.commit()
    database.close()


def main():
    if not os.path.isdir(os.path.join(SERVER, "plugins/NexAuth")):
        sys.exit(__doc__)
    out = tempfile.mkdtemp()
    newest = VERSION.startswith("26.")
    runtime, default = ("JAVA25", "25") if newest else ("JAVA21", "21")
    java = os.environ.get(runtime, f"/usr/lib/jvm/java-{default}-openjdk-amd64/bin/java")
    legacy = ["node", os.path.join(HERE, "legacy-client.mjs")]
    sessions, unrelated = session_server(), session_server()
    # Names Mojang does not know, so only the database marks them as premium.
    suffix = str(int(time.time()))[-7:]
    client_version = ["26.1" if newest else VERSION]
    scenarios = [
        ("older client login", legacy, sessions, "Nxl" + suffix, client_version, "RESULT OK"),
        ("older client no session", legacy, unrelated, "Nxo" + suffix, client_version, "Invalid session"),
    ]
    if VERSION.startswith("26.4"):
        jars = glob.glob(os.path.join(SERVER, "versions/*/paper-*.jar"))
        jars += glob.glob(os.path.join(SERVER, "libraries/**/*.jar"), recursive=True)
        classpath = os.pathsep.join(jars)
        source = os.path.join(HERE, "NativeClient.java")
        javac = os.path.join(os.path.dirname(java), "javac")
        subprocess.run([javac, "-d", out, "-cp", classpath, source], check=True)
        native = [java, "-cp", os.pathsep.join([out, classpath]), "NativeClient"]
        scenarios += [
            ("26.4 login", native, sessions, "Nxn" + suffix, [], "RESULT OK"),
            # One patch behind the server: ViaBackwards lets it in, and it signs its own protocol.
            ("26.4.0 client login", native, sessions, "Nxp" + suffix, ["ok", "778"], "RESULT OK"),
            ("26.4 no session", native, sessions, "Nxj" + suffix, ["nojoin"], '"Invalid session"'),
            ("26.4 bad signature", native, sessions, "Nxs" + suffix, ["badsig"], "key exchange"),
        ]

    base = f"http://127.0.0.1:{sessions}"
    # Old authlib takes one property per service, new authlib a discovery URL.
    redirect = [f"-Dminecraft.api.discovery.host={base}/discovery"]
    if not newest:
        redirect = ["-Dminecraft.api.env=custom"] + [
            f"-Dminecraft.api.{service}.host={base}"
            for service in ["auth", "account", "session", "services", "profiles"]
        ]

    log_path = os.path.join(out, "server.log")
    with open(log_path, "w") as log:
        server = subprocess.Popen(
            [java, *redirect, "-jar", "server.jar", "--nogui"],
            cwd=SERVER,
            stdin=subprocess.PIPE,
            stdout=log,
            stderr=subprocess.STDOUT,
        )
    failed = []
    try:
        deadline = time.time() + 300
        while "Done (" not in open(log_path).read():
            if server.poll() is not None or time.time() > deadline:
                sys.exit("server did not start:\n" + open(log_path).read()[-3000:])
            time.sleep(1)
        mark_premium([scenario[3] for scenario in scenarios])
        for label, client, session_port, name, extra, expected in scenarios:
            result = subprocess.run(
                client + [str(PORT), str(session_port), name] + extra,
                cwd=out,  # the game jars' logging setup writes logs/ where it runs
                capture_output=True,
                text=True,
                timeout=60,
            )
            passed = expected in result.stdout
            print(f"{'PASS' if passed else 'FAIL'} {label}")
            if not passed:
                failed.append(label)
                print(result.stdout[-1500:] + result.stderr[-1500:])
            time.sleep(5)  # the server throttles rapid reconnects
    finally:
        server.terminate()
        server.wait(timeout=60)

    errors = [line for line in open(log_path) if "NoClassDefFoundError" in line or "nexauth" in line.lower() and "Exception" in line]
    if errors:
        print("server log:", *errors[:10], sep="\n")
    if failed or errors:
        sys.exit(f"FAILED (server log: {log_path})")


if __name__ == "__main__":
    main()
