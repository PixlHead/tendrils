"""Runs backup.sh and try.sh in a throwaway folder, with a pretend Docker."""
import fnmatch, json, os, re, shutil, subprocess, sys, tarfile, tempfile, unittest, zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO))
import check

DOCKER = """#!/bin/sh
echo "$@" >> "$LOG"
case "$*" in *"ps -q"*" db") ;; *"ps -q"*) echo some-id ;; esac
"""
# The real tar, but something happens to the world while it's busy.
TAR = """#!/bin/sh
taskset -cp $$ >> "$LOG"
exec %s --checkpoint=50 --checkpoint-action=exec="sh -c '$MEANWHILE'" "$@"
"""


class Folder(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name) / "tendrils"
        self.bin = Path(tmp.name) / "bin"
        self.log = Path(tmp.name) / "log"
        self.dir.mkdir()
        self.bin.mkdir()
        self.log.touch()
        self.program("docker", DOCKER)
        self.cpu = min(os.sched_getaffinity(0))
        self.write("cpu-plan.json", json.dumps({"system": [self.cpu], "servers": {"hub": [98], "home-1": [99]}}))

    def program(self, name, text):
        (self.bin / name).write_text(text)
        (self.bin / name).chmod(0o755)

    def write(self, name, content):
        path = self.dir / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content if isinstance(content, bytes) else content.encode())
        return path

    def run_script(self, name, *args, **options):
        env = {**os.environ, "PATH": f"{self.bin}:{os.environ['PATH']}", "LOG": str(self.log), **options.pop("env", {})}
        return subprocess.run(["bash", self.dir / name, *args], env=env, capture_output=True, text=True, **options)


class BackupTest(Folder):
    def setUp(self):
        super().setUp()
        shutil.copy(REPO / "backup.sh", self.dir)
        self.program("tar", TAR % shutil.which("tar"))
        self.write("data/home-1/world/level.dat", "old")
        self.region = self.write("data/home-1/world/region/r.0.0.mca", os.urandom(3_000_000))

    def backup(self, meanwhile=":"):
        return self.run_script("backup.sh", "home-1", env={"MEANWHILE": meanwhile})

    def saved(self):
        (archive,) = (self.dir / "backups").iterdir()
        with tarfile.open(archive) as t:
            return {m.name: t.extractfile(m).read() for m in t if m.isfile()}

    def test_level_dat_replaced_during_the_copy(self):
        world = "data/home-1/world"
        r = self.backup(f"echo new > {world}/tmp; mv {world}/tmp {world}/level.dat")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(self.saved()["data/home-1/world/region/r.0.0.mca"], self.region.read_bytes())
        self.assertIn("save-on", self.log.read_text())

    def test_a_file_that_changes_once_is_copied_again(self):
        r = self.backup("[ -e done ] || { echo x >> data/home-1/world/region/r.0.0.mca; touch done; }")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("attempt 1 of 3", r.stderr)
        self.assertEqual(self.saved()["data/home-1/world/region/r.0.0.mca"], self.region.read_bytes())

    def test_a_file_that_keeps_changing_is_an_error(self):
        r = self.backup("echo x >> data/home-1/world/region/r.0.0.mca")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("r.0.0.mca", r.stderr)
        self.assertEqual(list((self.dir / "backups").iterdir()), [])
        self.assertIn("save-on", self.log.read_text())       # the server must go on saving

    def test_runs_on_system_cpus(self):
        self.assertEqual(self.backup().returncode, 0)
        self.assertRegex(self.log.read_text(), rf"affinity list: {self.cpu}\n")


class TryTest(Folder):
    def git(self, *args, cwd=None):
        return subprocess.run(["git", "-c", "user.name=test", "-c", "user.email=test@example.com", *args], check=True,
                              cwd=cwd or self.dir, capture_output=True, text=True).stdout.strip()

    def setUp(self):
        super().setUp()
        self.github = self.dir.parent / "github"
        self.git("init", "-q", "--bare", "-b", "trunk", self.github)      # neither main nor master
        self.git("init", "-q", "-b", "trunk")
        self.write(".gitignore", "data/\nreports/\ncpu-plan.json\ncompose.yaml\n")
        shutil.copy(REPO / "try.sh", self.dir)
        self.write("deploy.sh", '#!/bin/sh\necho "deployed old"\n').chmod(0o755)
        self.commit("old")
        self.git("remote", "add", "origin", self.github)
        self.git("push", "-q", "origin", "trunk")
        self.git("checkout", "-q", "-b", "dev")
        self.write("deploy.sh", '#!/bin/sh\necho "deployed new"\n')
        self.commit("new")
        self.git("push", "-q", "origin", "dev")
        self.git("checkout", "-q", "trunk")

    def commit(self, message):
        self.git("add", ".")
        self.git("commit", "-q", "-m", message)

    def test_try_and_go_back(self):
        r = self.run_script("try.sh", "dev", input="yes\n")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("compared with trunk", r.stdout)
        self.assertIn("deployed new", r.stdout)

        self.write("compose.yaml", "")
        ours = [self.write(f, "jar") for f in ("data/hub/mods/tendrils.jar", "data/home-1/mods/tendrils.jar",
                                               "data/proxy/plugins/tendrils-proxy.jar")]
        kept = [self.write(f, "x") for f in ("data/hub/mods/powah.jar", "data/hub/world/data/tendrils_ledger.dat")]
        r = self.run_script("try.sh", "back", input="yes\n")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("deployed old", r.stdout)
        self.assertIn("compose stop proxy hub home-1", self.log.read_text())
        self.assertEqual([p for p in ours if p.exists()], [])
        self.assertEqual([p for p in kept if not p.exists()], [])
        self.assertEqual(self.git("branch", "--show-current"), "trunk")

    def test_nothing_happens_without_a_yes(self):
        jar = self.write("data/hub/mods/tendrils.jar", "jar")
        self.assertNotEqual(self.run_script("try.sh", "back", input="no\n").returncode, 0)
        self.assertTrue(jar.exists())
        self.assertEqual(self.log.read_text(), "")


class CompatibilityCheckerTest(unittest.TestCase):
    """It breaks with the proxy, and its file name keeps changing."""

    def test_every_file_name_is_disabled(self):
        patterns = re.search(r'GENERIC_PACKS_DISABLE_MODS: "(.+)"', (REPO / "base.yml").read_text())[1].split()
        for name in ("BetterCompatibilityChecker-neoforge-21.1.0+mc1.21.1.jar", "bcc-21.1.7+mc1.21.1.jar",
                     "better-compatability-checker-neoforge-21.1.8.jar"):
            self.assertTrue(any(fnmatch.fnmatchcase(name, p) for p in patterns), name)

    def test_found_by_its_id(self):
        with tempfile.TemporaryDirectory() as folder:
            for name, toml in (("renamed.jar", '[[mods]]\nmodId="bcc"\n[[dependencies.bcc]]\nmodId="neoforge"\n'),
                               ("bcc-addon.jar", '[[mods]]\nmodId = "other"\n[[dependencies.other]]\nmodId = "bcc"\n'),
                               ("library.jar", None)):
                with zipfile.ZipFile(Path(folder) / name, "w") as z:
                    z.writestr("x", "")
                    if toml:
                        z.writestr("META-INF/neoforge.mods.toml", toml)
            (Path(folder) / "broken.jar").write_text("not a zip")
            self.assertEqual([p.name for p in check.jars_with_mod(folder, "bcc")], ["renamed.jar"])


if __name__ == "__main__":
    unittest.main()
