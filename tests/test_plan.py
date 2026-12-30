import sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import check, plan


def fake_sys(root, cores, fast=None):
    """cores: list of (threads, l3 text)"""
    base = Path(root) / "devices/system/cpu"
    cpus = [c for threads, _ in cores for c in threads]
    for threads, l3 in cores:
        for cpu in threads:
            for path, text in (("topology/thread_siblings_list", ",".join(map(str, threads))),
                               ("cache/index3/shared_cpu_list", l3)):
                f = base / f"cpu{cpu}" / path
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_text(text + "\n")
    (base / "online").write_text(f"0-{max(cpus)}\n")
    if fast:
        f = Path(root) / "devices/cpu_core/cpus"
        f.parent.mkdir(parents=True)
        f.write_text(fast + "\n")
    return root


HALO = [((c, c + 16), "0-7,16-23" if c < 8 else "8-15,24-31") for c in range(16)]
I7_14700 = [((c, c + 1), "0-27") for c in range(0, 16, 2)] + [((c,), "0-27") for c in range(16, 28)]


class PlanTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def cores(self, layout, **kw):
        return plan.read_cores(fake_sys(self.tmp.name, layout, **kw))

    def assert_isolated(self, cores, system, servers):
        self.assertEqual(check.overlaps({**servers, "system": system}, cores), [])

    def test_halo_fits_hub_and_six_homes(self):
        cores = self.cores(HALO)
        names = ["hub"] + [f"home-{i}" for i in range(1, 7)]
        system, servers = plan.allocate(names, cores, 2, 2)
        self.assertEqual(system, [0, 1, 16, 17])
        self.assert_isolated(cores, system, servers)
        for cpus in servers.values():
            self.assertEqual(len(cpus), 4)
            self.assertEqual(len({c["l3"] for c in cores if set(c["cpus"]) & set(cpus)}), 1)

    def test_too_many_servers_is_refused(self):
        with self.assertRaisesRegex(plan.PlanError, "never share cores"):
            plan.allocate([f"s{i}" for i in range(8)], self.cores(HALO), 2, 2)

    def test_adding_a_home_keeps_existing_cores(self):
        cores = self.cores(HALO)
        _, before = plan.allocate(["hub", "home-1"], cores, 2, 2)
        _, after = plan.allocate(["hub", "home-1", "home-2"], cores, 2, 2)
        self.assertEqual(before, {k: after[k] for k in before})

    def test_hybrid_intel_uses_only_fast_cores(self):
        cores = self.cores(I7_14700, fast="0-15")
        system, servers = plan.allocate(["hub", "a", "b", "c"], cores, 2, 2)
        self.assertTrue(all(c < 16 for cpus in servers.values() for c in cpus))
        self.assertEqual(system, list(range(16, 28)))
        self.assert_isolated(cores, system, servers)

    def test_overlap_through_hyperthreads_is_caught(self):
        # CPU 2 and CPU 18 are the same physical core on the Halo.
        self.assertEqual(check.overlaps({"a": [2], "b": [18]}, self.cores(HALO)), [("a", "b")])

    def test_memory_limit(self):
        f = Path(self.tmp.name) / "meminfo"
        f.write_text(f"MemTotal: {125 * 1024 ** 2} kB\n")
        plan.check_memory({"hub": 8, **{f"h{i}": 10 for i in range(6)}}, f)
        f.write_text(f"MemTotal: {32 * 1024 ** 2} kB\n")
        with self.assertRaisesRegex(plan.PlanError, "GPU"):
            plan.check_memory({"hub": 8, "h1": 10, "h2": 10}, f)

    def test_bad_instance_files(self):
        f = Path(self.tmp.name) / "i.conf"
        for text in ("home-1 10", "hub 8\nhub 8", "hub", "hub 0", "hub 8\nproxy 4", "hub 8\nBad_Name 4"):
            f.write_text(text)
            with self.assertRaises(plan.PlanError, msg=text):
                plan.read_instances(f)

    def test_render(self):
        compose, velocity = plan.render({"hub": 8, "home-1": 10}, [0], {"hub": [1], "home-1": [2]},
                                        "[servers]\n@SERVERS@\n")
        self.assertIn('home-1 = "home-1:25565"', velocity)
        self.assertEqual(compose.count("cpuset:"), 4)      # proxy, database, hub and home-1
        self.assertIn('  db:\n    extends: {file: base.yml, service: mariadb}\n    cpuset: "0"', compose)
        self.assertNotIn("ports", compose)

    def test_new_proxy_plugin_restarts_only_the_proxy(self):
        args = {"hub": 8}, [0], {"hub": [1]}, "@SERVERS@"
        old, new = (plan.render(*args, plugins=p)[0].split("  db:") for p in ("a", "b"))
        self.assertNotEqual(old[0], new[0])
        self.assertEqual(old[1], new[1])

    def test_each_server_knows_who_it_is(self):
        compose, _ = plan.render({"hub": 8, "home-1": 10}, [0], {"hub": [1], "home-1": [2]}, "@SERVERS@", pack="8.8")
        self.assertIn('TENDRILS_SERVER: "hub"', compose)
        self.assertIn('TENDRILS_SERVER: "home-1"', compose)
        self.assertEqual(compose.count('TENDRILS_PACK_VERSION: "8.8"'), 2)

    def test_only_the_hub_is_an_empty_world(self):
        compose, _ = plan.render({"hub": 8, "home-1": 10}, [0], {"hub": [1], "home-1": [2]}, "@SERVERS@")
        hub, home = compose.split("  hub:\n")[1].split("  home-1:\n")
        self.assertIn('LEVEL_TYPE: "tendrils:hub"', hub)
        self.assertNotIn("LEVEL_TYPE", home)

    def test_pack_version(self):
        self.assertEqual(plan.pack_version({"SERVER_PACK": "ServerFiles-8.8.zip"}), "8.8")
        self.assertEqual(plan.pack_version({"SERVER_PACK": "ServerFiles-8.10.1.zip"}), "8.10.1")
        for bad in ("", "server.zip", "ServerFiles-.zip"):
            with self.assertRaises(plan.PlanError):
                plan.pack_version({"SERVER_PACK": bad})

    def test_only_the_proxy_is_reachable(self):
        base = (Path(plan.__file__).parent / "base.yml").read_text()
        services = dict(zip(*[iter(__import__("re").split(r"(?m)^  (\w+):$", base)[1:])] * 2))
        self.assertEqual(set(services), {"atm10", "mariadb", "velocity"})
        published = {name for name, text in services.items() if "\n    ports:" in text}
        self.assertEqual(published, {"velocity"})

    def test_new_mod_jar_restarts_servers(self):
        mods = Path(self.tmp.name) / "shared/mods"
        mods.mkdir(parents=True)
        jar = mods / "tendrils.jar"
        jar.write_bytes(b"version 1")
        first = plan.shared_hash(mods.parent)
        self.assertEqual(first, plan.shared_hash(mods.parent))
        jar.write_bytes(b"version 2")
        second = plan.shared_hash(mods.parent)
        self.assertNotEqual(first, second)
        compose, _ = plan.render({"hub": 8}, [0], {"hub": [1]}, "@SERVERS@", second)
        self.assertIn(second, compose)


if __name__ == "__main__":
    unittest.main()
