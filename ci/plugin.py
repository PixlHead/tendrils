"""Builds proxy/plugins/tendrils-proxy.jar. Velocity 4 is made for Java 25, so this is too."""
import subprocess, tempfile, zipfile
from pathlib import Path
import downloads, stack

OUTPUT = stack.REPO / "proxy/plugins/tendrils-proxy.jar"


def build():
    source = stack.REPO / "proxy/plugin"
    with tempfile.TemporaryDirectory() as out:
        subprocess.run([stack.JAVA_25.parent / "javac", "-proc:none", "-cp", downloads.get("velocity"), "-d", out,
                        source / "TendrilsProxy.java"], check=True)
        files = {p.relative_to(out).as_posix(): p.read_bytes() for p in Path(out).rglob("*.class")}
    files["velocity-plugin.json"] = (source / "velocity-plugin.json").read_bytes()
    # Fixed dates and order, so that the file only changes when the plugin does: a change restarts the proxy.
    with zipfile.ZipFile(OUTPUT, "w") as jar:
        for name, data in sorted(files.items()):
            jar.writestr(zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0)), data)
    return OUTPUT
