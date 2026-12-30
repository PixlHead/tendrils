"""Is shared/mods/tendrils.jar built from the sources that are in git?

The Halo doesn't build anything, so it would deploy an old jar without noticing. This also
catches source files that git ignores: they'd be in the jar, but not here.
"""
import hashlib, re, unittest, zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
MOD = REPO / "mod"


def source_hash():
    """Must stay the same as sourceHash() in mod/build.gradle."""
    files = [p for p in (MOD / "src/main").rglob("*") if p.is_file()] + [MOD / "build.gradle", MOD / "gradle.properties"]
    lines = sorted((p.relative_to(MOD).as_posix(), hashlib.sha256(p.read_bytes()).hexdigest()) for p in files)
    return hashlib.sha256("".join(f"{path} {digest}\n" for path, digest in lines).encode()).hexdigest()[:8]


class JarTest(unittest.TestCase):
    def test_jar_matches_the_sources(self):
        with zipfile.ZipFile(REPO / "shared/mods/tendrils.jar") as jar:
            version = re.search(r'(?m)^version = "(.+)"', jar.read("META-INF/neoforge.mods.toml").decode())[1]
            names = set(jar.namelist())
        self.assertEqual(version.partition("+")[2], source_hash(), "tendrils.jar is old: run python3 ci/unit.py")
        resources = MOD / "src/main/resources"
        missing = {p.relative_to(resources).as_posix() for p in resources.rglob("*") if p.is_file()} - names
        self.assertEqual(missing, set())


if __name__ == "__main__":
    unittest.main()
