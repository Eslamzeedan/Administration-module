"""Run the offline updater against a throwaway bench with a stand-in `bench` command."""
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import unittest

ROOT = Path(__file__).resolve().parents[1]
OFFLINE = ROOT / "deploy/offline"
SITE = "erp.eup-cairo.local"
BRANCH = "release/administration-v4.2.1"

FAKE_FRAPPE = '''
import json, os
from pathlib import Path
from types import SimpleNamespace
STATE = Path(os.environ["FAKE_STATE"])
def state(): return json.loads(STATE.read_text())
conf = {}
def init(**kw): conf.update(maintenance_mode=state()["maintenance"], **state().get("conf", {}))
def connect(): pass
def destroy(): pass
def get_installed_apps(): return ["eup_administration"]
def get_all(doctype, **kw): return state()["records"]
db = SimpleNamespace(table_exists=lambda name: True, has_column=lambda *a: True)
'''

FAKE_BENCH = '''#!{python}
import json, os, sys
from pathlib import Path
path = Path(os.environ["FAKE_STATE"]); state = json.loads(path.read_text()); args = sys.argv[1:]
state["calls"].append(" ".join(args))
code = 0
if "set-maintenance-mode" in args: state["maintenance"] = int(args[-1] == "on")
if "set-config" in args: state.setdefault("conf", {{}})[args[-2]] = int(args[-1])
for step in ("backup", "migrate", "build"):
    if step in args and state["fail"] == step: code = 9
if "backup" in args and not code:
    folder = Path(args[args.index("--backup-path") + 1])
    for part in ("database.sql.gz", "site_config_backup.json", "files.tar", "private-files.tar"):
        (folder / ("x-" + part)).write_text("data")
path.write_text(json.dumps(state)); sys.exit(code)
'''


@unittest.skipUnless(shutil.which("git") and shutil.which("sha256sum") and shutil.which("bash"), "needs git and coreutils")
class OfflineUpdaterTests(unittest.TestCase):
    def setUp(self):
        self.home = Path(tempfile.mkdtemp()).resolve()
        self.addCleanup(shutil.rmtree, self.home)
        self.bench, self.package = self.home / "frappe-bench", self.home / "package"
        self.app = self.bench / "apps/eup_administration"
        for folder in (self.bench / "env/bin", self.bench / f"sites/{SITE}", self.app / "eup_administration/public/css",
                       self.package, self.home / "bin", self.home / "lib"):
            folder.mkdir(parents=True)
        (self.bench / f"sites/{SITE}/site_config.json").write_text("{}")
        (self.home / "lib/frappe.py").write_text(FAKE_FRAPPE)
        self.script(self.home / "bin/bench", FAKE_BENCH.format(python=sys.executable))
        self.script(self.bench / "env/bin/python",
                    f'#!/bin/sh\nPYTHONDONTWRITEBYTECODE=1 PYTHONPATH="{self.home}/lib:{self.app}" exec "{sys.executable}" "$@"\n')
        self.state_file = self.home / "state.json"
        self.state(maintenance=0, records=["A", "B"], fail="", calls=[])
        self.env = {**os.environ, "HOME": str(self.home), "FAKE_STATE": str(self.state_file),
                    "PATH": f"{self.home}/bin:{os.environ['PATH']}", "GIT_CONFIG_GLOBAL": os.devnull,
                    "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.com",
                    "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.com"}
        self.env.pop("EUP_BENCH_DIR", None)

        self.git("init", "-q", "-b", "main", ".")
        (self.app / "eup_administration/public/css/administration.css").write_text("a{}")
        base = self.commit("4.0.2")
        self.git("switch", "-qc", BRANCH)
        self.target = self.commit("4.2.1")
        self.git("bundle", "create", "-q", str(self.package / "update.bundle"), f"{base}..{BRANCH}")
        self.git("switch", "-q", "main")
        self.git("branch", "-qD", BRANCH)
        for name in ("verify-site.py", "check-restart.py"):
            shutil.copy(OFFLINE / name, self.package)
        source = (OFFLINE / "update.sh").read_text()
        self.assertEqual(source.count("base=488ad01bf8e2b701e4dcd743e1e81ce3fc7d9035"), 1)
        (self.package / "update.sh").write_text(source.replace("488ad01bf8e2b701e4dcd743e1e81ce3fc7d9035", base))
        (self.package / "target-commit.txt").write_text(self.target + "\n")
        self.seal()

    def seal(self):
        (self.package / "SHA256SUMS.txt").unlink(missing_ok=True)
        sums = subprocess.run("sha256sum *", shell=True, cwd=self.package, capture_output=True, text=True, check=True).stdout
        (self.package / "SHA256SUMS.txt").write_text(sums)

    def script(self, path, text):
        path.write_text(text)
        path.chmod(0o755)

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.app), *args], env=self.env, check=True,
                              capture_output=True, text=True).stdout.strip()

    def commit(self, version):
        (self.app / "eup_administration/__init__.py").write_text(f'__version__ = "{version}"\n')
        self.git("add", "-A")
        self.git("commit", "-qm", version)
        return self.git("rev-parse", "HEAD")

    def state(self, **changes):
        import json
        current = json.loads(self.state_file.read_text()) if self.state_file.exists() else {}
        current.update(changes)
        self.state_file.write_text(json.dumps(current))
        return current

    def update(self, *args, **env):
        done = subprocess.run(["bash", str(self.package / "update.sh"), *map(str, args)], input=SITE + "\n",
                              env={**self.env, **env}, capture_output=True, text=True, timeout=60)
        return done.returncode, done.stdout + done.stderr

    def backup(self):
        return next((self.home / "eup-upgrade-backups").iterdir())

    def test_package_built_on_4_1_0_refuses_other_versions(self):
        (self.package / "base-commit.txt").write_text(self.git("rev-parse", "HEAD") + "\n")
        self.seal()
        code, output = self.update("check")
        self.assertNotEqual(code, 0)
        self.assertIn("Expected installed code version 4.1.0", output)

    def test_upgrade_from_4_1_0(self):
        base = self.commit("4.1.0")
        self.git("switch", "-qc", BRANCH)
        self.target = self.commit("4.2.1")
        self.git("bundle", "create", "-q", str(self.package / "update.bundle"), f"{base}..{BRANCH}")
        self.git("switch", "-q", "main")
        self.git("branch", "-qD", BRANCH)
        (self.package / "base-commit.txt").write_text(base + "\n")
        (self.package / "target-commit.txt").write_text(self.target + "\n")
        self.seal()
        code, output = self.update("apply")
        self.assertEqual(code, 0, output)
        self.assertIn("4.1.0 to 4.2.1", output)
        self.assertEqual(self.update("finish", self.backup(), EUP_RESTART_CONFIRMED="1")[0], 0)
        self.assertEqual(self.state()["maintenance"], 0)

    def test_clean_upgrade_opens_the_site_only_after_a_confirmed_restart(self):
        code, output = self.update("apply")
        self.assertEqual(code, 0, output)
        self.assertEqual(self.git("rev-parse", "HEAD"), self.target)
        code, output = self.update("finish", self.backup())
        self.assertNotEqual(code, 0)
        self.assertIn("bench restart", output)
        self.assertEqual(self.state()["maintenance"], 1)
        code, output = self.update("finish", self.backup(), EUP_RESTART_CONFIRMED="1")
        self.assertEqual(code, 0, output)
        self.assertEqual(self.state()["maintenance"], 0)

    def test_single_navigation_is_set_before_migrate_unless_already_chosen(self):
        for conf, expected in (({}, 1), ({"adm_single_navigation": 0}, 0)):
            with self.subTest(conf=conf):
                self.state(conf=conf, calls=[])
                code, output = self.update("apply")
                self.assertEqual(code, 0, output)
                self.assertEqual(self.state()["conf"], {"adm_single_navigation": expected})
                calls = [call.split()[2] for call in self.state()["calls"] if call.startswith("--site")]
                self.assertEqual("set-config" in calls, bool(expected))
                if expected:
                    self.assertLess(calls.index("set-config"), calls.index("migrate"))
                self.git("reset", "-q", "--hard", "HEAD~1")

    def test_failed_migration_and_build_resume_from_the_same_backup(self):
        self.state(fail="migrate")
        code, output = self.update("apply")
        self.assertEqual(code, 9)
        self.assertIn("resume", output)
        self.assertEqual(self.state()["maintenance"], 1)
        self.assertNotEqual(self.update("finish", self.backup())[0], 0)
        self.state(fail="build")
        self.assertEqual(self.update("resume", self.backup())[0], 9)
        self.state(fail="")
        code, output = self.update("resume", self.backup())
        self.assertEqual(code, 0, output)
        self.assertEqual(sum("backup" in call for call in self.state()["calls"]), 1)
        self.assertNotEqual(self.update("resume", self.backup())[0], 0)
        self.assertEqual(self.update("finish", self.backup(), EUP_RESTART_CONFIRMED="1")[0], 0)
        self.assertEqual(self.state()["maintenance"], 0)

    def test_failed_backup_changes_nothing_and_returns_service(self):
        self.state(fail="backup")
        code, output = self.update("apply")
        self.assertEqual(code, 9)
        self.assertIn("not changed", output)
        self.assertEqual(self.state()["maintenance"], 0)
        self.assertNotEqual(self.git("rev-parse", "HEAD"), self.target)
        self.assertNotEqual(self.update("resume", self.backup())[0], 0)
        self.state(fail="")
        self.assertEqual(self.update("apply")[0], 0)

    def test_failed_backup_keeps_maintenance_that_was_already_on(self):
        self.state(fail="backup", maintenance=1)
        self.assertEqual(self.update("apply")[0], 9)
        self.assertEqual(self.state()["maintenance"], 1)

    def test_resume_refuses_a_site_that_moved_on_after_its_backup(self):
        self.state(fail="migrate")
        self.update("apply")
        self.state(fail="", maintenance=0)
        self.assertIn("left maintenance", self.update("resume", self.backup())[1])
        self.state(maintenance=1, records=["A", "B", "C"])
        self.assertIn("differ", self.update("resume", self.backup())[1])
        self.assertEqual(sum("migrate" in call for call in self.state()["calls"]), 1)


@unittest.skipUnless(sys.platform == "linux", "reads /proc")
class RestartCheckTests(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location("check_restart", OFFLINE / "check-restart.py")
        self.module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.module)
        self.bench = Path(tempfile.mkdtemp()).resolve()
        self.addCleanup(shutil.rmtree, self.bench)
        self.marker = self.bench / "applied.ok"
        self.marker.touch()

    def run_process(self, *args):
        process = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)", *args], cwd=self.bench)
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        time.sleep(0.2)

    def marked(self, offset):
        moment = time.time() + offset
        os.utime(self.marker, (moment, moment))
        self.module.main(str(self.bench), str(self.marker))

    def test_old_web_or_worker_is_refused_and_new_ones_pass(self):
        self.run_process("frappe.app:application")
        self.run_process("frappe", "worker", "--queue", "short")
        self.marked(-60)
        with self.assertRaisesRegex(SystemExit, "web .*worker"):
            self.marked(60)

    def test_unseen_web_process_is_not_taken_as_restarted(self):
        self.run_process("frappe", "worker")
        with self.assertRaisesRegex(SystemExit, "No web process"):
            self.marked(-60)

    def test_roles(self):
        for command, expected in ((["/b/env/bin/gunicorn", "-b", "x", "frappe.app:application"], "web"),
                                  (["/usr/bin/python3", "/usr/local/bin/bench", "worker"], "worker"),
                                  (["/usr/bin/python3", "/usr/local/bin/bench", "schedule"], "schedule"),
                                  (["/usr/bin/node", "/b/apps/frappe/socketio.js"], None), (["bash"], None)):
            self.assertEqual(self.module.role(command), expected)


if __name__ == "__main__":
    unittest.main()
