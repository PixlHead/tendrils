#!/usr/bin/env python3
"""Gives every server its own physical CPU cores, then writes the Docker files.

REQUIREMENT: no two servers may ever share a physical core. If the machine
can't satisfy that, this script fails and nothing is deployed.

Reads   instances.conf, .env, proxy/velocity.toml.template
Writes  compose.yaml, proxy/velocity.toml, cpu-plan.json
"""
import argparse, hashlib, json, re, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
OVERHEAD_GB = 3      # memory each Java server uses beyond its heap
RESERVED_GB = 7      # proxy, database and Linux


class PlanError(Exception):
    pass


def parse_cpus(text):
    """'0-2,8' -> [0, 1, 2, 8]"""
    out = []
    for part in text.strip().split(","):
        if part:
            lo, _, hi = part.partition("-")
            out += range(int(lo), int(hi or lo) + 1)
    return sorted(out)


def read_env(path):
    env = {}
    for line in Path(path).read_text().splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            env[key.strip()] = value.strip()
    return env


def positive_int(env, key, default):
    raw = env.get(key) or str(default)
    if not raw.isdigit() or int(raw) < 1:
        raise PlanError(f"{key} must be a whole number of at least 1, not '{raw}'.")
    return int(raw)


def read_instances(path):
    found = {}
    for number, line in enumerate(Path(path).read_text().splitlines(), 1):
        line = line.split("#")[0].split()
        if not line:
            continue
        if len(line) != 2 or not line[1].isdigit() or int(line[1]) < 1:
            raise PlanError(f"{path} line {number}: expected a name and a heap size in GB.")
        name = line[0]
        if not re.fullmatch(r"[a-z][a-z0-9-]*", name) or name in ("proxy", "db", "try"):
            raise PlanError(f"{path} line {number}: '{name}' can't be used as a name.")
        if name in found:
            raise PlanError(f"{path} line {number}: '{name}' is listed twice.")
        found[name] = int(line[1])
    if "hub" not in found:
        raise PlanError(f"{path} needs a server called 'hub'.")
    return found


def read_cores(sys_root="/sys"):
    """Returns physical cores as {cpus, l3, fast}, one entry per core."""
    base = Path(sys_root) / "devices/system/cpu"
    fast_file = Path(sys_root) / "devices/cpu_core/cpus"   # Intel P-cores, if hybrid
    fast = set(parse_cpus(fast_file.read_text())) if fast_file.exists() else None
    online = parse_cpus((base / "online").read_text())
    cores = {}
    for cpu in online:
        d = base / f"cpu{cpu}"
        threads = tuple(c for c in parse_cpus(
            (d / "topology/thread_siblings_list").read_text()) if c in online)
        l3 = d / "cache/index3/shared_cpu_list"
        cores[threads] = {
            "cpus": threads,
            "l3": l3.read_text().strip() if l3.exists() else "none",
            "fast": fast is None or cpu in fast,
        }
    return sorted(cores.values(), key=lambda c: c["cpus"])


def allocate(names, cores, per_instance, system_cores):
    """Returns (system cpus, {name: cpus}). Each group stays within one L3 cache."""
    slow = [c for c in cores if not c["fast"]]
    fast = [c for c in cores if c["fast"]]
    if len(slow) >= system_cores:      # hybrid CPU: servers get only fast cores
        system = slow
    else:
        system, fast = fast[:system_cores], fast[system_cores:]
    groups = {}
    for core in fast:
        groups.setdefault(core["l3"], []).append(core)
    slots = []
    for group in groups.values():
        for i in range(0, len(group) - per_instance + 1, per_instance):
            slots.append(sorted(c for core in group[i:i + per_instance] for c in core["cpus"]))
    if len(names) > len(slots):
        raise PlanError(
            f"{len(names)} servers need {per_instance} physical core(s) each, but this CPU "
            f"has room for {len(slots)}. Remove servers from instances.conf, or lower "
            f"CORES_PER_INSTANCE in .env (minimum 1). Servers never share cores.")
    return sorted(c for core in system for c in core["cpus"]), dict(zip(names, slots))


def check_memory(instances, meminfo="/proc/meminfo"):
    total = int(re.search(r"MemTotal:\s+(\d+)", Path(meminfo).read_text())[1]) / 1024 ** 2
    need = sum(heap + OVERHEAD_GB for heap in instances.values()) + RESERVED_GB
    if need > total:
        raise PlanError(
            f"These servers need about {need} GB, but Linux sees {total:.0f} GB. Remove "
            f"servers or lower heaps in instances.conf. On a Ryzen AI Halo, also check how "
            f"much memory the BIOS reserves for the GPU.")
    return need, total


def pack_version(env):
    """'ServerFiles-8.8.zip' -> '8.8'. The mod refuses players with another version."""
    name = env.get("SERVER_PACK", "")
    match = re.fullmatch(r"ServerFiles-(\d[\w.]*)\.zip", name)
    if not match:
        raise PlanError(f"SERVER_PACK in .env is '{name}', but should look like ServerFiles-8.8.zip. "
                        f"The version in it is compared with every player's version.")
    return match[1]


def join(cpus):
    return ",".join(map(str, cpus))


def shared_hash(shared):
    """Changes whenever a mod jar or shared config file does."""
    return files_hash(shared, ("config", "mods"))


def files_hash(shared, folders):
    digest = hashlib.sha256()
    for folder in folders:
        for f in sorted((Path(shared) / folder).rglob("*")):
            if f.is_file() and f.name != ".gitkeep":
                digest.update(str(f.relative_to(shared)).encode() + b"\0" + f.read_bytes())
    return digest.hexdigest()[:16]


def render(instances, system, plan, template, shared="", pack="", plugins=""):
    velocity = template.replace(
        "@SERVERS@", "\n".join(f'{name} = "{name}:25565"' for name in instances))
    digest = hashlib.sha256((velocity + plugins).encode()).hexdigest()[:16]
    out = ["# Written by plan.py. Don't edit: change instances.conf or base.yml instead.",
           "name: tendrils", "services:",
           "  proxy:", "    extends: {file: base.yml, service: velocity}",
           f'    cpuset: "{join(system)}"',
           "    environment:", f'      CONFIG_HASH: "{digest}"   # restarts the proxy on changes']
    out += ["  db:", "    extends: {file: base.yml, service: mariadb}", f'    cpuset: "{join(system)}"']
    for name, heap in instances.items():
        out += [f"  {name}:", "    extends: {file: base.yml, service: atm10}",
                f'    cpuset: "{join(plan[name])}"   # used by no other server',
                "    environment:", f'      MEMORY: "{heap}G"', f'      MOTD: "Tendrils {name}"',
                f'      TENDRILS_SERVER: "{name}"', f'      TENDRILS_PACK_VERSION: "{pack}"',
                f'      SHARED_HASH: "{shared}"   # restarts the server when mods or config change',
                *(['      LEVEL_TYPE: "tendrils:hub"   # the barren world, from the mod'] if name == "hub" else []),
                "    volumes:", f"      - ./data/{name}:/data"]
    return "\n".join(out) + "\n", velocity


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--dry-run", action="store_true", help="show the plan, write nothing")
    ap.add_argument("--sys-root", default="/sys", help=argparse.SUPPRESS)
    ap.add_argument("--meminfo", default="/proc/meminfo", help=argparse.SUPPRESS)
    args = ap.parse_args()
    env = read_env(HERE / ".env")
    instances = read_instances(HERE / "instances.conf")
    cores = read_cores(args.sys_root)
    system, plan = allocate(list(instances), cores,
                            positive_int(env, "CORES_PER_INSTANCE", 2),
                            positive_int(env, "SYSTEM_CORES", 2))
    need, total = check_memory(instances, args.meminfo)
    compose, velocity = render(instances, system, plan,
                               (HERE / "proxy/velocity.toml.template").read_text(),
                               shared_hash(HERE / "shared"), pack_version(env),
                               files_hash(HERE / "proxy", ("plugins",)))
    print(f"{'server':<14}{'heap':>6}  CPU threads (whole physical cores)")
    print(f"{'proxy, system':<14}{'':>6}  {join(system)}")
    for name, heap in instances.items():
        print(f"{name:<14}{heap:>4} G  {join(plan[name])}")
    print(f"Memory: about {need} of {total:.0f} GB")
    if args.dry_run:
        return
    (HERE / "compose.yaml").write_text(compose)
    (HERE / "proxy/velocity.toml").write_text(velocity)
    (HERE / "cpu-plan.json").write_text(json.dumps({"system": system, "servers": plan}, indent=2) + "\n")
    for name in ("proxy", "db", *instances):      # or Docker creates them owned by root
        (HERE / "data" / name).mkdir(parents=True, exist_ok=True)


if __name__ == "__main__":
    try:
        main()
    except (PlanError, FileNotFoundError) as e:
        sys.exit(f"ERROR: {e}")
