"""Refuse to reopen the site while a process started before the upgrade still serves it."""
import os
from pathlib import Path
import sys

HINT = "Run bench restart, then finish again."


def role(command):
    """The part of a Frappe bench this process plays, or None. Node processes run no app code."""
    if any("frappe.app:application" in part for part in command):
        return "web"
    for part in ("worker", "worker-pool", "schedule", "serve"):
        if part in command and any("frappe" in item or Path(item).name == "bench" for item in command):
            return "web" if part == "serve" else part
    return None


def processes(bench, proc=Path("/proc")):
    boot = next(int(line.split()[1]) for line in (proc / "stat").read_text().splitlines()
                if line.startswith("btime "))
    for folder in proc.iterdir():
        if not folder.name.isdigit():
            continue
        try:
            command = (folder / "cmdline").read_bytes().decode(errors="replace").split("\0")
            kind = role(command)
            if not kind:
                continue
            try:
                here = os.readlink(folder / "cwd")
            except OSError:
                here = ""  # Another account's process; its command line is still readable.
            if not any(path == bench or path.startswith(bench + "/") for path in (here, *command)):
                continue
            # The command name in field 2 may hold spaces, so count after its closing bracket.
            ticks = int((folder / "stat").read_text().rsplit(")", 1)[1].split()[19])
        except (FileNotFoundError, ProcessLookupError):
            continue
        yield int(folder.name), kind, boot + ticks / os.sysconf("SC_CLK_TCK")


def main(bench, marker):
    upgraded = Path(marker).stat().st_mtime
    found = list(processes(bench))
    if not any(kind == "web" for _, kind, _ in found):
        raise SystemExit("No web process of this bench is visible. " + HINT + " If the service runs where this "
                         "account cannot see it, confirm its restart yourself and set EUP_RESTART_CONFIRMED=1")
    # btime is a whole second and may round up, so allow for it.
    old = [f"{kind} (pid {pid})" for pid, kind, started in found if started + 1 < upgraded]
    if old:
        raise SystemExit("These processes still run the previous code: " + ", ".join(sorted(old)) + ". " + HINT)
    print("All running web and background processes started after the upgrade.")


if __name__ == "__main__":
    main(*sys.argv[1:])
