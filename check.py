#!/usr/bin/env python3
"""Checks the RUNNING network, including that no two servers share a CPU core.

Exits 0 only if everything passes. Changes nothing.
"""
import json, re, subprocess, sys, time, zipfile
from pathlib import Path
from plan import HERE, parse_cpus, read_cores

failed = False


def report(ok, good, bad):
    global failed
    failed |= not ok
    print(f"  {'ok   ' if ok else 'FAIL '} {good if ok else bad}")
    return ok


def docker(*args):
    r = subprocess.run(["docker", *args], cwd=HERE, capture_output=True, text=True)
    if r.returncode:
        sys.exit(f"ERROR: docker {' '.join(args)}\n{r.stderr.strip()}")
    return r.stdout


def main_pid(container, program="java"):
    rows = docker("top", container, "-eo", "pid,comm").splitlines()[1:]
    return next((int(r.split()[0]) for r in rows if r.split()[1:] == [program]), None)


def game_thread_cpus(pid, seconds=3.0, proc="/proc"):
    """CPUs the main game thread is seen on, or None if it can't be found."""
    for task in (Path(proc) / str(pid) / "task").iterdir():
        if (task / "comm").read_text().strip() == "Server thread":
            seen, end = set(), time.time() + seconds
            while True:
                # Field 39 of stat is the CPU. Split after ')' as names can hold spaces.
                seen.add(int((task / "stat").read_text().rsplit(")", 1)[1].split()[36]))
                if time.time() >= end:
                    return seen
                time.sleep(0.05)
    return None


def jars_with_mod(folder, mod_id):
    """Jars that contain this mod. Looks inside them, because file names change between releases."""
    found = []
    for jar in sorted(Path(folder).glob("*.jar")):
        try:
            with zipfile.ZipFile(jar) as z:
                text = z.read("META-INF/neoforge.mods.toml").decode(errors="replace")
        except (KeyError, zipfile.BadZipFile):
            continue        # a library, or not a mod for NeoForge
        # Only the [[mods]] parts: a dependency on the mod has a modId too.
        if any(re.search(rf"""^\s*modId\s*=\s*["']{re.escape(mod_id)}["']""", part, re.M)
               for part in text.split("[[") if part.startswith("mods]]")):
            found.append(jar)
    return found


def overlaps(allowed, cores):
    """Pairs of servers that could use the same physical core."""
    core_of = {cpu: core["cpus"] for core in cores for cpu in core["cpus"]}
    used = {n: {core_of.get(c, c) for c in cpus} for n, cpus in allowed.items()}
    names = sorted(used)
    return [(a, b) for i, a in enumerate(names) for b in names[i + 1:] if used[a] & used[b]]


def main():
    plan = json.loads((HERE / "cpu-plan.json").read_text())
    secret = (HERE / "proxy/forwarding.secret").read_text()
    allowed = {}
    system = ("proxy", "db")
    for name in (*system, *plan["servers"]):
        print(name)
        cid = docker("compose", "ps", "-q", name).strip()
        if not report(bool(cid), "running", "not running"):
            continue
        info = json.loads(docker("inspect", cid))[0]
        health = info["State"].get("Health", {}).get("Status")
        report(health == "healthy", "healthy", f"health is '{health}' (normal on first boot)")
        want = plan["system"] if name in system else plan["servers"][name]
        program = "mariadbd" if name == "db" else "java"
        pid = main_pid(cid, program)
        if not report(pid is not None, f"{program} is running", f"no {program} process yet"):
            continue
        try:
            status = Path(f"/proc/{pid}/status").read_text()
            actual = parse_cpus(status.split("Cpus_allowed_list:")[1].split()[0])
            report(actual == want, f"kernel limits it to CPUs {','.join(map(str, actual))}",
                   f"kernel allows CPUs {actual}, the plan says {want}: run ./deploy.sh")
            allowed[name] = actual
            if name != "proxy":
                report(not any((info["NetworkSettings"].get("Ports") or {}).values()),
                       "not exposed outside Docker", "has a published port: remove it now")
            if name == "proxy":
                ours, theirs = (HERE / d / "tendrils-proxy.jar" for d in ("proxy/plugins", "data/proxy/plugins"))
                report(theirs.exists() and ours.read_bytes() == theirs.read_bytes(), "/server is disabled",
                       "the Tendrils proxy plugin is missing or old: run ./deploy.sh")
            if name in system:
                continue
            seen = game_thread_cpus(pid)
            report(seen is not None and seen <= set(want),
                   f"main game thread ran on CPU {sorted(seen or [])}",
                   f"main game thread not found, or outside its cores ({seen})")
        except FileNotFoundError:
            report(False, "", "can't read /proc: run this on the server itself, not Docker Desktop")
            continue
        data = HERE / "data" / name
        mods = [p.name.lower() for p in (data / "mods").glob("*.jar")]
        report(any("proxy" in m and "compatible" in m for m in mods),
               "forwarding mod installed", "Proxy Compatible Forge is missing")
        checker = [str(p.relative_to(HERE)) for p in jars_with_mod(data / "mods", "bcc")]
        report(not checker, "incompatible mod is off",
               "Better Compatibility Checker is still on. Rename it, then restart this server: "
               + "; ".join(f"mv '{p}' '{p}.disabled'" for p in checker))
        conf = data / "config/proxy-compatible-forge.toml"
        report(conf.exists() and secret in conf.read_text(),
               "secret matches the proxy", "secret doesn't match: run ./deploy.sh")
        props = data / "server.properties"
        report(props.exists() and "online-mode=false" in props.read_text().splitlines(),
               "online-mode is off", "online-mode should be false")
        ours, theirs = HERE / "shared/mods/tendrils.jar", data / "mods/tendrils.jar"
        report(theirs.exists() and ours.read_bytes() == theirs.read_bytes(),
               "has the current tendrils.jar", "tendrils.jar is missing or old: run ./deploy.sh")
    print("CPU isolation")
    missing = sorted(set(plan["servers"]) - set(allowed))
    cores = read_cores()
    for cid in docker("ps", "-q").split():
        other = json.loads(docker("inspect", cid))[0]
        if other["Config"]["Labels"].get("com.docker.compose.project") != "tendrils":
            limit = other["HostConfig"].get("CpusetCpus")
            allowed["other container " + other["Name"].strip("/")] = (
                parse_cpus(limit) if limit else [c for core in cores for c in core["cpus"]])
    clash = [p for p in overlaps(allowed, cores) if set(p) & set(plan["servers"])]
    report(not missing and not clash, "every server has its own physical cores",
           f"shared cores: {clash}, not verified: {missing}")
    print("PASS" if not failed else "FAILED")
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
