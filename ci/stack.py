"""Starts the parts of a small test network, each as a normal process on this machine.

For cloud tests only. It isn't deployed, it shares CPU cores, and the proxy runs in
offline mode. None of that may be copied to base.yml or proxy/.
"""
import functools, hashlib, json, os, re, shutil, signal, socket, subprocess, time, uuid, zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
WORK = Path(os.environ.get("TENDRILS_CI_DIR", REPO / "ci/work"))
JAVA_21 = Path("/usr/lib/jvm/java-21-openjdk-amd64/bin/java")
JAVA_25 = Path("/usr/lib/jvm/java-25-openjdk-amd64/bin/java")
MODDEV = REPO / "mod/build/moddev"
JAR = REPO / "shared/mods/tendrils.jar"
DRIVER = REPO / "mod/build/ci/tendrils-ci-driver.jar"
PACK_VERSION = "8.8"
FORWARDING_SECRET = "ci-only"
DB_PORT = 33306
DB_PASSWORD = "ci-only"          # a throwaway database that only listens on this machine


class Failure(Exception):
    pass


def mod_version():
    """The version in the built jar."""
    with zipfile.ZipFile(JAR) as z:
        return re.search(r'(?m)^version = "(.+)"', z.read("META-INF/neoforge.mods.toml").decode())[1]


import downloads      # noqa: E402  it uses the names above


def wait_for(what, check, seconds, every=0.25, alive=None):
    end = time.time() + seconds
    while time.time() < end:
        result = check()
        if result:
            return result
        if alive and alive.poll() is not None:
            raise Failure(f"stopped while waiting for {what} (exit code {alive.returncode})")
        time.sleep(every)
    raise Failure(f"timed out after {seconds} s waiting for {what}")


def port_open(port):
    with socket.socket() as s:
        s.settimeout(0.5)
        return s.connect_ex(("127.0.0.1", port)) == 0


class Process:
    """A process with its own folder and log file."""

    def __init__(self, name, fresh=True):
        self.name, self.dir, self.process = name, WORK / name, None
        if fresh:
            shutil.rmtree(self.dir, ignore_errors=True)
        self.dir.mkdir(parents=True, exist_ok=True)
        self.log_path = self.dir / "console.log"

    def launch(self, command, env=None):
        log = open(self.log_path, "ab")
        self.log_start = self.log_path.stat().st_size
        self.process = subprocess.Popen([str(c) for c in command], cwd=self.dir, stdout=log, stderr=log,
                                        stdin=subprocess.PIPE, env={**os.environ, **(env or {})},
                                        start_new_session=True)

    def log(self, everything=False):
        """This run's console output."""
        with open(self.log_path, "rb") as f:
            f.seek(0 if everything else self.log_start)
            return f.read().decode(errors="replace")

    def wait_log(self, pattern, seconds, after=0):
        return wait_for(f"/{pattern}/ in {self.name}'s log",
                        lambda: re.search(pattern, self.log()[after:]), seconds, alive=self.process)

    def running(self):
        return self.process is not None and self.process.poll() is None

    def kill(self):
        """Like pulling the plug: nothing gets a chance to save."""
        if self.running():
            os.killpg(self.process.pid, signal.SIGKILL)
        if self.process:
            self.process.wait()

    def stop(self, seconds=60):
        if self.running():
            self.process.terminate()
            try:
                self.process.wait(seconds)
            except subprocess.TimeoutExpired:
                self.kill()
                raise Failure(f"{self.name} didn't stop within {seconds} s")


def player_id(name):
    """The ID an offline-mode server gives a player."""
    d = bytearray(hashlib.md5(f"OfflinePlayer:{name}".encode()).digest())
    d[6], d[8] = d[6] & 0x0F | 0x30, d[8] & 0x3F | 0x80
    return str(uuid.UUID(bytes=bytes(d)))


class Database(Process):
    def __init__(self):
        super().__init__("db")

    def start(self):
        data = self.dir / "data"
        subprocess.run(["mariadb-install-db", "--no-defaults", f"--datadir={data}", "--user=root",
                        "--auth-root-authentication-method=normal", "--skip-test-db"],
                       check=True, capture_output=True)
        self.boot()
        self.sql(f"CREATE DATABASE tendrils; CREATE USER tendrils@'127.0.0.1' IDENTIFIED BY '{DB_PASSWORD}';"
                 "GRANT ALL ON tendrils.* TO tendrils@'127.0.0.1';", db="")
        return self

    def boot(self):
        self.launch(["mariadbd", "--no-defaults", f"--datadir={self.dir / 'data'}", "--user=root",
                     f"--socket={self.dir / 'db.sock'}", f"--port={DB_PORT}", "--bind-address=127.0.0.1",
                     "--skip-name-resolve"])
        wait_for("the database", lambda: port_open(DB_PORT), 30, alive=self.process)

    def sql(self, text, db="tendrils"):
        out = subprocess.run(["mariadb", "--no-defaults", f"--socket={self.dir / 'db.sock'}", "-uroot", "-N", "-B",
                              *([db] if db else []), "-e", text], check=True, capture_output=True, text=True).stdout
        return [line.split("\t") for line in out.splitlines()]


@functools.lru_cache       # once per run: other servers may be reading these files
def game_files(kind):
    """Starts Minecraft like ModDevGradle does, but without this repository's own classes.

    So Tendrils and its database driver can only come from the jar in the mods folder.
    """
    prepared = {n: MODDEV / f"ci{kind}{n}.txt" for n in ("RunClasspath", "LegacyClasspath", "RunVmArgs", "RunProgramArgs")}
    if not prepared["RunClasspath"].exists():
        raise Failure("run ci/unit.py first")
    ours = lambda path: str(REPO / "mod/build/classes") in path or str(REPO / "mod/build/resources") in path \
        or "mariadb-java-client" in path
    WORK.mkdir(parents=True, exist_ok=True)
    classpath, legacy = WORK / f"{kind}-classpath.txt", WORK / f"{kind}-legacy.txt"
    entries = prepared["RunClasspath"].read_text().split("\n", 1)[1].strip().split(":")
    classpath.write_text("-classpath\n" + ":".join(e for e in entries if not ours(e)) + "\n")
    legacy.write_text("".join(e + "\n" for e in prepared["LegacyClasspath"].read_text().splitlines() if not ours(e)))
    return [f"@{classpath}", f"@{prepared['RunVmArgs']}", f"-DlegacyClassPath.file={legacy}", "-Dfml.modFolders=",
            "net.neoforged.devlaunch.Main", f"@{prepared['RunProgramArgs']}"]


def game_command(kind, heap):
    return [JAVA_21, f"-Xmx{heap}", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", *game_files(kind)]


class Checks:
    """Collects results, so that one failure doesn't hide the next."""

    def __init__(self):
        self.failed = 0

    def __call__(self, ok, what, detail=""):
        self.failed += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {what}" + ("" if ok or not detail else f"  ({detail})"), flush=True)
        return ok

    def finish(self):
        if self.failed:
            raise Failure(f"{self.failed} checks failed")


class Proxy(Process):
    """Velocity with the real proxy template. Only addresses and offline mode are changed."""

    def __init__(self, servers, port=25700, plugins=()):
        super().__init__("proxy")
        self.port = port
        text = (REPO / "proxy/velocity.toml.template").read_text()
        for old, new in (('bind = "0.0.0.0:25565"', f'bind = "127.0.0.1:{port}"'),
                         ("online-mode = true", "online-mode = false"),            # for ci/ only
                         ("force-key-authentication = true", "force-key-authentication = false"),
                         ("@SERVERS@", "\n".join(f'{s.name} = "127.0.0.1:{s.port}"' for s in servers))):
            if old not in text:
                raise Failure(f"proxy/velocity.toml.template has no '{old}'")
            text = text.replace(old, new)
        (self.dir / "velocity.toml").write_text(text)
        (self.dir / "forwarding.secret").write_text(FORWARDING_SECRET)
        (self.dir / "plugins").mkdir()
        for plugin in plugins:
            shutil.copy(plugin, self.dir / "plugins")

    def start(self):
        # The same limits as base.yml.
        limits = re.findall(r"-Dvelocity\.\S+", (REPO / "base.yml").read_text())
        self.launch([JAVA_25, "-Xmx512M", "-XX:+UseSerialGC", *limits, "-jar", downloads.get("velocity")])
        self.wait_log(r"Done \([\d.]+s\)!", 60)
        return self


class Server(Process):
    """A bare NeoForge server. Its name decides its role, like in the real network."""

    def __init__(self, name, port, mods=(), env=None, properties=None, fresh=True):
        super().__init__(name, fresh)
        self.port, self.extra_env = port, env or {}
        (self.dir / "mods").mkdir(exist_ok=True)
        for old in (self.dir / "mods").iterdir():
            old.unlink()
        for mod in mods:
            shutil.copy(mod, self.dir / "mods")
        (self.dir / "eula.txt").write_text("eula=true\n")    # accepted by the owner, for ci/ only
        settings = {"server-port": port, "server-ip": "127.0.0.1", "online-mode": "false",
                    "enforce-secure-profile": "false", "level-type": "minecraft\\:flat", "level-seed": name,
                    "view-distance": 4, "simulation-distance": 4, "spawn-protection": 0, "sync-chunk-writes": "false",
                    "spawn-monsters": "false", "max-tick-time": -1, "network-compression-threshold": 256,
                    "enable-command-block": "false", "gamemode": "survival", "difficulty": "peaceful",
                    **(properties or {})}
        (self.dir / "server.properties").write_text("".join(f"{k}={v}\n" for k, v in settings.items()))

    def behind_proxy(self):
        """Accepts players from the proxy only, using the real template."""
        shutil.copy(downloads.get("proxy-compatible-forge"), self.dir / "mods")
        text = (REPO / "shared/proxy-compatible-forge.toml.template").read_text()
        (self.dir / "config").mkdir(exist_ok=True)
        (self.dir / "config/proxy-compatible-forge.toml").write_text(text.replace("@SECRET@", FORWARDING_SECRET))
        return self

    def start(self, wait=True):
        env = {"TENDRILS_SERVER": self.name, "TENDRILS_PACK_VERSION": PACK_VERSION,
               "TENDRILS_DB_URL": f"jdbc:mariadb://127.0.0.1:{DB_PORT}/tendrils",
               "TENDRILS_DB_USER": "tendrils", "TENDRILS_DB_PASSWORD": DB_PASSWORD, **self.extra_env}
        self.launch([*game_command("Server", "1G"), "nogui"], env)
        if wait:
            self.wait_started()
        return self

    def wait_started(self):
        self.wait_log(r"Done \([\d.]+s\)!", 180)

    def command(self, text, expect=None, seconds=10):
        """Types into the server's console. Returns the match for what it should answer."""
        after = len(self.log())
        self.process.stdin.write(text.encode() + b"\n")
        self.process.stdin.flush()
        return self.wait_log(expect, seconds, after) if expect else None

    def test(self, condition):
        """Whether an "execute if" condition is true, for example "block 0 64 0 minecraft:stone"."""
        self.marks = getattr(self, "marks", 0) + 1
        for word, prefix in (("yes", "if"), ("no", "unless")):
            self.command(f"execute {prefix} {condition} run say {word}-{self.marks}")
        return self.wait_log(rf"(yes|no)-{self.marks}\b", 10)[1] == "yes"

    def hub_spawn(self):
        """Where players arrive in the hub. It depends on the terrain."""
        return tuple(int(n) for n in self.wait_log(r"The hub's spawn is at (-?\d+) (-?\d+) (-?\d+)", 10).groups())

    def way_back(self):
        """Where the portal stands in a home that leads back to the hub."""
        return tuple(int(n) for n in self.wait_log(r"The way back to the hub is at (-?\d+) (-?\d+) (-?\d+)", 10).groups())

    def report(self):
        """What the driver's test link has counted on this server."""
        found = self.command("citest report", r"CITEST report (\{.*\})")
        return json.loads(found[1])


class Client(Process):
    """A real NeoForge client on a virtual display, controlled through the driver mod."""

    def __init__(self, player="Alex", port=25599, display=77, mods=(JAR, DRIVER), pack_version=PACK_VERSION, java=()):
        super().__init__(f"client-{player.lower()}")
        self.player, self.port, self.display, self.screen = player, port, display, None
        self.chat = []
        self.java = [f"-Dtendrils.ci.port={port}", *java]
        (self.dir / "mods").mkdir()
        (self.dir / "config").mkdir()
        for mod in mods:
            shutil.copy(mod, self.dir / "mods")
        if pack_version:      # what Better Compatibility Checker has in the real pack
            (self.dir / "config/bcc-common.toml").write_text(f'[general]\n\tmodpackVersion = "{pack_version}"\n')
        # NeoForge's early loading window crashes on this kind of display.
        (self.dir / "config/fml.toml").write_text("earlyWindowControl = false\n")
        (self.dir / "options.txt").write_text(
            "renderDistance:2\nsimulationDistance:5\nmaxFps:10\ngraphicsMode:0\nsoundCategory_master:0.0\n"
            "onboardAccessibility:false\nskipMultiplayerWarning:true\npauseOnLostFocus:false\ntutorialStep:none\n"
            "joinedFirstServer:true\nnarrator:0\nenableVsync:false\nmipmapLevels:0\n")

    def start(self):
        self.screen = subprocess.Popen(["Xvfb", f":{self.display}", "-screen", "0", "854x480x24", "-nolisten", "tcp"],
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        wait_for("the virtual display", lambda: Path(f"/tmp/.X11-unix/X{self.display}").exists(), 15, alive=self.screen)
        command = game_command("Client", "1536M")
        command[1:1] = self.java
        self.launch([*command, "--username", self.player, "--width", "854", "--height", "480"],
                    {"DISPLAY": f":{self.display}", "LIBGL_ALWAYS_SOFTWARE": "1", "ALSOFT_DRIVERS": "null"})
        wait_for("the client", lambda: port_open(self.port), 240, alive=self.process)
        self.socket = socket.create_connection(("127.0.0.1", self.port), timeout=90)
        self.lines = self.socket.makefile("r")
        self.wait("the title screen", lambda s: not s["loading"] and s["screen"] is not None, 240)
        return self

    def send(self, command):
        self.socket.sendall(command.encode() + b"\n")
        state = json.loads(self.lines.readline())
        if "error" in state:
            raise Failure(f"client: {command}: {state['error']}")
        self.chat += state["chat"]
        state["chat"] = list(self.chat)
        return state

    def wait(self, what, check, seconds=30):
        """Waits for a state. Its "chat" has every message since connecting, or since chat.clear()."""
        last = {}

        def look():
            nonlocal last
            last = self.send("state")
            return last if check(last) else None
        try:
            return wait_for(what, look, seconds, alive=self.process)
        except Failure as e:
            raise Failure(f"{e}; the client was at {last}")

    def connect(self, port, seconds=60):
        self.chat.clear()
        self.send(f"connect 127.0.0.1:{port}")
        return self.wait("joining or being refused", lambda s: s["playing"] and s["screen"] is None or "disconnected" in s, seconds)

    def screenshot(self, name):
        path = WORK / f"{name}.png"
        subprocess.run(["import", "-display", f":{self.display}", "-window", "root", path], check=True)
        return path

    def kill(self):
        super().kill()
        if self.screen:
            self.screen.kill()
            self.screen.wait()
