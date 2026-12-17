"""Run a packaged, connected SOL client/server against the minimal installed provider closure."""
import os
from contextlib import contextmanager
import re
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
from verify_diet_runtime import (instance_paths, inventory, dependency_closure,
                                 find_distribution, fingerprint, free_memory_gib, get_launcher, read_rows)

ROOT = Path(__file__).resolve().parents[1]
SERVER_CASES = ("joined", "apple", "timer", "rules_reject_repeat", "interrupted", "honey", "paired_timer", "bow_sync", "shield_sync")
CLIENT_CASES = ("rules_sync", "initial_sync", "rules_reject_repeat", "apple_sync", "interrupted", "honey_sync", "paired_timer_sync", "bow_sync", "shield_sync", "rules_disconnect", "disconnect")

def terminate(proc):
    if proc is not None and proc.poll() is None:
        if os.name == "nt":
            subprocess.run(["taskkill", "/PID", str(proc.pid), "/T", "/F"], check=False, timeout=20)
        else:
            proc.kill()
        proc.wait(timeout=30)

@contextmanager
def disposable_root():
    root = Path(tempfile.mkdtemp(prefix="sol-connected-", dir=os.environ.get("RUNNER_TEMP")))
    try:
        yield root
    finally:
        # Windows can retain a JAR handle briefly after a terminated JVM.
        # Retry only our own temporary directory; preserve the original failure.
        failed = sys.exc_info()[0] is not None
        for attempt in range(6):
            try:
                shutil.rmtree(root)
                break
            except FileNotFoundError:
                break
            except PermissionError:
                if attempt == 5:
                    print("SOL_CONNECTED_CLEANUP_BLOCKED", root, flush=True)
                    if not failed:
                        raise
                else:
                    time.sleep(2)

def require_headroom():
    available = free_memory_gib()
    if available is not None and available < 10:
        raise RuntimeError(f"SOL_CONNECTED_BLOCKED: only {available:.1f} GiB available; need 10 GiB for paired fixture")
    print("SOL_CONNECTED_HEADROOM", available, flush=True)

def main():
    instance = next((p for p in instance_paths() if (p / "mods").is_dir()), None)
    if instance is None:
        raise RuntimeError("Installed pack unavailable on visual runner")
    distribution = find_distribution(Path(sys.argv[1]))
    legacy = os.environ.get("SOL_FIXTURE_MODE", os.environ.get("SOL_SUITE")) == "connected-legacy"
    selected = dependency_closure(inventory(instance), ("solvalheimtickfix",), replaced={"sol_valheim"}) if legacy else dependency_closure(inventory(instance), ())
    isolation = os.environ.get("SOL_FIXTURE_MODE") == "connected-isolation"
    require_headroom()
    if isolation:
        available = free_memory_gib()
        if available is not None and available < 14:
            raise RuntimeError(f"SOL_ISOLATION_BLOCKED: need 14 GiB, available {available:.1f}")
    with disposable_root() as root:
        server_dir, client_dir = root / "server", root / "client"
        mods = server_dir / "mods"
        mods.mkdir(parents=True)
        client_dir.mkdir()
        for i, path in enumerate([distribution, *selected]):
            dest = mods / f"mod-{i}.jar"
            shutil.copy2(path, dest)
            digest = fingerprint(path)
            if digest != fingerprint(dest):
                raise RuntimeError("Staged provider hash mismatch")
            print("SOL_CONNECTED_JAR", path.name, digest.hex(), flush=True)
        (server_dir / "launch.jar").write_bytes(get_launcher())
        (server_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        config = server_dir / "config" / "sol_valheim"
        config.mkdir(parents=True)
        (config / "diets.json").write_text('{"foods":[{"id":"minecraft:apple","diet":"combat","points":7}]}', encoding="utf-8")
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        (server_dir / "server.properties").write_text(
            f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nview-distance=3\n"
            "simulation-distance=3\nlevel-type=minecraft:flat\nlevel-seed=873541\n", encoding="utf-8")
        if isolation:
            (config / "diets.json").write_text('{"foods":[{"id":"minecraft:apple","diet":"combat","points":7},{"id":"minecraft:bread","diet":"building","points":4}]}', encoding="utf-8")
            run_isolation(root, server_dir, mods, port)
            return
        first = run_phase(root, server_dir, client_dir, mods, port, "initial", SERVER_CASES, CLIENT_CASES,
                          {"SOL_CONNECTED_RESTART": "false", "SOL_CONNECTED_LEGACY": str(legacy).lower()})
        if legacy:
            print("SOL_CONNECTED_LEGACY_FIXTURE_PASS", flush=True)
            return
        matches = re.findall(r"SOL_CONNECTED_PERSIST (\d+) (\d+) (\d+)", first)
        if len(matches) != 1:
            raise RuntimeError("Expected exactly one persistence checkpoint")
        apple, drink, diet = matches[0]
        (config / "diets.json").write_text('{"foods":[{"id":"minecraft:apple","diet":"combat","points":9}]}', encoding="utf-8")
        require_headroom()
        run_phase(root, server_dir, client_dir, mods, port, "restart",
                  ("restart_loaded", "restart_blessing", "dimension", "sleep", "death_respawn", "hud_2", "hud_3", "hud_4", "hud_5", "admin_clear", "admin_reload"),
                  ("restart_sync", "dimension_sync", "sleep_sync", "death_respawn_sync", "hud_2", "hud_replacement", "hud_3", "hud_4", "hud_5", "admin_reload_sync", "rules_disconnect", "disconnect"),
                  {"SOL_CONNECTED_RESTART": "true", "SOL_CONNECTED_LEGACY": "false", "SOL_SAVED_APPLE": apple,
                   "SOL_SAVED_DRINK": drink, "SOL_SAVED_DIET": diet})
        evidence = Path(os.environ.get("SOL_HUD_EVIDENCE", str(client_dir / "sol-hud-evidence")))
        for name in [*(f"sol-hud-{slots}-plus-drink.png" for slots in range(2, 6)), "sol-hud-2-replacement.png"]:
            file = evidence / name
            if not file.is_file() or file.stat().st_size < 1024:
                raise RuntimeError(f"Missing HUD framebuffer evidence: {file.name}")
            with file.open("rb") as png:
                if png.read(8) != b"\x89PNG\r\n\x1a\n":
                    raise RuntimeError(f"Invalid HUD framebuffer PNG: {file.name}")
            print("SOL_CONNECTED_HUD_FILE", file.name, fingerprint(file).hex(), flush=True)
        print("SOL_CONNECTED_FIXTURE_PASS", flush=True)

def run_isolation(root, server_dir, mods, port):
    """Separate projects and run dirs; no foreground input or duplicate lifecycle suite."""
    processes, handles = [], []
    logs = [root / "isolation-server.log"]
    env = dict(os.environ, SOL_CONNECTED_ISOLATION="true")
    def start(args, cwd, log, stdin=None):
        out = log.open("wb")
        handles.append(out)
        proc = subprocess.Popen(args, cwd=cwd, env=env, stdin=stdin,
                                stdout=out, stderr=subprocess.STDOUT)
        processes.append(proc)
        return proc
    def content(log):
        return log.read_text(encoding="utf-8", errors="replace") if log.exists() else ""
    def wait_for(description, check, timeout, allowed_exit=()):
        deadline = time.monotonic() + timeout
        heartbeat = time.monotonic() + 15
        while time.monotonic() < deadline:
            if check():
                return
            for proc in processes:
                if proc.poll() is not None and proc not in allowed_exit:
                    raise RuntimeError(f"Fixture process exited {proc.returncode}: {description}")
            if time.monotonic() >= heartbeat:
                print("SOL_ISOLATION_HEARTBEAT", description, flush=True)
                heartbeat = time.monotonic() + 15
            time.sleep(.5)
        raise RuntimeError("SOL isolation timeout: " + description)
    try:
        server = start(["java", "-Xmx3G", "-jar", "launch.jar", "nogui"], server_dir,
                       logs[0], subprocess.PIPE)
        wait_for("server Ready", lambda: "For help" in content(logs[0]), 180)
        for name in ("SOLA", "SOLB"):
            project, run = root / ("project-" + name), root / ("game-" + name)
            shutil.copytree(ROOT / "tools/production-client", project,
                            ignore=shutil.ignore_patterns("build", ".gradle"))
            run.mkdir()
            (run / "options.txt").write_text("version:3465\nonboardAccessibility:false\npauseOnLostFocus:false\nfullscreen:false\ntutorialStep:none\n", encoding="utf-8")
            log = root / (name + ".log")
            logs.append(log)
            start([os.environ["SOL_PROD_GRADLE"], "-p", str(project),
                   f"-PsolFixtureMods={mods}", f"-PsolClientDir={run}",
                   f"-PsolServer=127.0.0.1:{port}", f"-PsolUsername={name}",
                   "runSolClient", "--no-daemon", "--max-workers=2",
                   "-Dorg.gradle.jvmargs=-Xmx2G"], ROOT, log)
            wait_for(name + " joined", lambda: "SOL_ISOLATION_JOIN " + name in content(logs[0]), 300)
        wait_for("both clients and targeted clear", lambda: "SOL_ISOLATION_SERVER_PASS" in content(logs[0])
                 and all("SOL_ISOLATION_CLIENT_PASS " + n in content(log)
                         for n, log in zip(("SOLA", "SOLB"), logs[1:])), 120, tuple(processes[1:]))
        for proc in processes[1:]:
            if proc.wait(timeout=45) != 0:
                raise RuntimeError("Isolation client failed to exit cleanly")
        for marker in ("SOL_ISOLATION_SERVER_CASE distinct", "SOL_ISOLATION_SERVER_CASE targeted_clear",
                       "SOL_ISOLATION_DISCONNECT SOLA", "SOL_ISOLATION_DISCONNECT SOLB"):
            wait_for(marker, lambda: marker in content(logs[0]), 15, tuple(processes[1:]))
        for name, log in zip(("SOLA", "SOLB"), logs[1:]):
            for case in ("own_meal", "targeted_clear"):
                if f"SOL_ISOLATION_CLIENT_CASE {name} {case}" not in content(log):
                    raise RuntimeError("Missing client isolation witness " + name + " " + case)
        server.stdin.write(b"stop\n")
        server.stdin.flush()
        if server.wait(timeout=40) != 0:
            raise RuntimeError("Isolation server failed to stop cleanly")
        print("SOL_ISOLATION_FIXTURE_PASS", flush=True)
    finally:
        for proc in reversed(processes):
            terminate(proc)
        for out in handles:
            out.close()
        for log in logs:
            lines = content(log).splitlines()
            print("\n".join(line for line in lines if "SOL_ISOLATION_" in line), flush=True)
            print(log.name, "\n".join(lines[-50:]), flush=True)

def run_phase(root, server_dir, client_dir, mods, port, name, server_cases, client_cases, extra):
    server_log, client_log = root / f"server-{name}.log", root / f"client-{name}.log"
    server, client = None, None
    try:
        with server_log.open("wb") as out:
            server = subprocess.Popen(["java", "-Xmx3G", "-jar", "launch.jar", "nogui"],
                cwd=server_dir, env=dict(os.environ, SOL_CONNECTED_SERVER="true", **extra),
                stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT)
            deadline = time.monotonic() + 180
            heartbeat = time.monotonic()
            offset = 0
            while time.monotonic() < deadline:
                offset, lines = read_rows(server_log, offset)
                if any("Done (" in line and "For help" in line for line in lines):
                    break
                if server.poll() is not None:
                    raise RuntimeError("server exited before Ready")
                if time.monotonic() - heartbeat >= 15:
                    print("SOL_CONNECTED_HEARTBEAT server startup", flush=True)
                    heartbeat = time.monotonic()
                time.sleep(.5)
            else:
                raise RuntimeError("server Ready timeout")
            args = [os.environ["SOL_PROD_GRADLE"], "-p", str(ROOT / "tools/production-client"),
                    f"-PsolFixtureMods={mods}", f"-PsolClientDir={client_dir}",
                    f"-PsolServer=127.0.0.1:{port}", "runSolClient", "--no-daemon", "--max-workers=2",
                    "-Dorg.gradle.jvmargs=-Xmx2G"]
            # Retry only a proven disconnect before any player joins, as in the
            # shared Cozy production fixture. Never retry a gameplay assertion.
            for attempt in (1, 2):
                attempt_log = root / f"client-{name}-{attempt}.log"
                client_log = attempt_log
                with attempt_log.open("wb") as client_out:
                    client = subprocess.Popen(args, cwd=ROOT, env=dict(os.environ, SOL_CONNECTED_CLIENT="true", **extra),
                        stdout=client_out, stderr=subprocess.STDOUT)
                    started = time.monotonic()
                    deadline = started + 300
                    heartbeat = started
                    offsets = [offset, 0]
                    transition_deadline = None
                    joined = False
                    disconnected = False
                    try:
                        while time.monotonic() < deadline:
                            for i, log in enumerate((server_log, attempt_log)):
                                offsets[i], lines = read_rows(log, offsets[i])
                                for line in lines:
                                    if "SOL_CONNECTED_" in line:
                                        print(line, flush=True)
                                    if i == 0 and ("SOL_CONNECTED_SERVER_CASE joined" in line or
                                                   "SOL_CONNECTED_SERVER_CASE restart_loaded" in line or
                                                   "SOLVisual" in line and "logged in with entity id" in line):
                                        joined = True
                                    if i == 0 and "name=SOLVisual" in line and "lost connection: Disconnected" in line:
                                        disconnected = True
                                    if "SOL_CONNECTED_CLIENT_CASE restart_sync" in line:
                                        transition_deadline = time.monotonic() + 90
                                    if "SOL_CONNECTED_CLIENT_CASE dimension_sync" in line:
                                        transition_deadline = None
                            if transition_deadline is not None and time.monotonic() >= transition_deadline:
                                raise RuntimeError("dimension transition timed out after restart sync; inspect SOL_CONNECTED_TRANSITION")
                            if server.poll() is not None:
                                raise RuntimeError("server exited during connected gameplay")
                            if disconnected and not joined:
                                break
                            if client.poll() is not None:
                                break
                            if time.monotonic() - heartbeat >= 15:
                                print("SOL_CONNECTED_HEARTBEAT", name, "attempt", attempt, "joined", joined, flush=True)
                                heartbeat = time.monotonic()
                            time.sleep(.5)
                        else:
                            raise RuntimeError("client gameplay timeout")
                    finally:
                        offset = offsets[0]
                    if disconnected and not joined:
                        terminate(client)
                        if attempt == 1:
                            print("SOL_CONNECTED_RETRY confirmed pre-join disconnect", flush=True)
                            # Preserve the first attempt's diagnostics in the run log.
                            print("\n".join(attempt_log.read_text(encoding="utf-8", errors="replace").splitlines()[-35:]), flush=True)
                            continue
                        raise RuntimeError("client disconnected before joining twice")
                    if client.returncode != 0:
                        raise RuntimeError("production client failed")
                    break
            # Allow the server to process the client's real disconnect.
            deadline = time.monotonic() + 15
            while time.monotonic() < deadline:
                if "SOL_CONNECTED_SERVER_PASS" in server_log.read_text(encoding="utf-8", errors="replace"):
                    break
                time.sleep(.25)
            for log, side, cases in ((server_log, "SERVER", server_cases), (client_log, "CLIENT", client_cases)):
                content = log.read_text(encoding="utf-8", errors="replace")
                for case in cases:
                    if f"SOL_CONNECTED_{side}_CASE {case}" not in content:
                        raise RuntimeError(f"Missing {side} witness {case}")
                if f"SOL_CONNECTED_{side}_PASS" not in content:
                    raise RuntimeError(f"Missing {side} completion")
            server.stdin.write(b"stop\n")
            server.stdin.flush()
            if server.wait(timeout=40) != 0:
                raise RuntimeError("server shutdown failed")
            print("SOL_CONNECTED_PHASE_PASS", name, flush=True)
            return server_log.read_text(encoding="utf-8", errors="replace")
    except BaseException:
        # Minecraft crash reports contain the actionable exception at the
        # beginning, while the final console lines mostly list hardware/mods.
        # Retain the relevant header before deleting the disposable root.
        for game_dir in (server_dir, client_dir):
            reports = sorted((game_dir / "crash-reports").glob("*.txt"),
                             key=lambda path: path.stat().st_mtime, reverse=True)
            for report in reports[:2]:
                print("SOL_CONNECTED_CRASH_REPORT", report.name, flush=True)
                lines = report.read_text(encoding="utf-8", errors="replace").splitlines()
                print("\n".join(lines[:110]), flush=True)
        for log in (server_log, client_log):
            if log.exists():
                lines = log.read_text(encoding="utf-8", errors="replace").splitlines()
                for index, line in enumerate(lines):
                    if "---- Minecraft Crash Report ----" in line:
                        print("SOL_CONNECTED_CRASH_HEADER", log.name, "\n".join(lines[index:index + 85]), flush=True)
                print(log.name, "\n".join(lines[-100:]), flush=True)
        raise
    finally:
        terminate(client)
        terminate(server)

if __name__ == "__main__":
    main()
