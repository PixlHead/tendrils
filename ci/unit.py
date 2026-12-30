#!/usr/bin/env python3
"""Builds the mod and runs its unit tests, including the ones that need a real MariaDB.

Afterwards the jar is in shared/mods/tendrils.jar, where servers and the other tests expect it.
"""
import os, shutil, subprocess, sys
import plugin, stack

db = stack.Database().start()
try:
    env = {**os.environ, "TENDRILS_TEST_DB": f"jdbc:mariadb://127.0.0.1:{stack.DB_PORT}/tendrils",
           "TENDRILS_TEST_DB_PASSWORD": stack.DB_PASSWORD}
    code = subprocess.run(["gradle", "build", "ciDriverJar", "createCiServerLaunchScript",
                           "createCiClientLaunchScript", "--console=plain",
                           *sys.argv[1:]], cwd=stack.REPO / "mod", env=env).returncode
finally:
    db.kill()
if code == 0:
    (built,) = [j for j in (stack.REPO / "mod/build/libs").glob("tendrils-*.jar")]
    shutil.copy(built, stack.JAR)
    print(f"built {plugin.build().relative_to(stack.REPO)}")
    print(f"PASS  {built.name} -> {stack.JAR.relative_to(stack.REPO)}")
sys.exit(code)
