import contextlib
import hashlib
import io
import json
import shlex
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import catalogset
import fetch
import prep

SERIAL = "TESTSERIAL"


def digest(data):
    return hashlib.sha256(data).hexdigest()


class FakeAdb:
    """Answers the commands prep.py sends; records those that would change a phone."""

    def __init__(self, **over):
        self.devices = f"List of devices attached\n{SERIAL} device usb:1-1 product:panther model:Pixel_7\n"
        self.reads = {
            "getprop ro.product.model": "Pixel 7",
            "getprop ro.build.version.release": "16",
            "getprop ro.build.version.security_patch": "2026-12-05",
            "getprop ro.boot.qemu": "",
            "getprop ro.kernel.qemu": "",
            "dumpsys account": "User UserInfo{0}:\n  Accounts: 0\n  RegisteredServicesCache: Account {x}\n",
            "df -k /sdcard": "Filesystem 1K-blocks Used Available Use% Mounted\n/dev/fuse 1 1 100000000 1% /x",
            "dumpsys battery": "  level: 90",
            "cmd wifi status": "Wifi is disabled",
            "cmd wifi list-networks": "No networks",
            f"pm list packages {prep.APP}": f"package:{prep.APP}",
            f"[ -d {prep.ROOT}/packs ] && echo yes || true": "yes",
            f"find {prep.ROOT} -type d": f"{prep.ROOT}\n{prep.ROOT}/packs",
        }
        self.reads.update(over)
        self.files = {}  # path under ROOT -> bytes
        self.calls = []

    def __call__(self, argv, **kwargs):
        args = argv[1:]
        if args[:1] == ["devices"]:
            return subprocess.CompletedProcess(argv, 0, self.devices, "")
        args = args[2:]
        self.calls.append(args)
        out = ""
        if args[0] == "shell":
            command = args[1]
            if command in self.reads:
                out = self.reads[command]
            elif command.startswith(f"find {prep.ROOT} -type f"):
                out = "\n".join(f"{len(d)} {prep.ROOT}/{p}" for p, d in self.files.items())
            elif command.startswith("sha256sum "):
                names = shlex.split(command)[1:]
                out = "\n".join(f"{digest(self.files[n.removeprefix(prep.ROOT + '/')])}  {n}" for n in names)
        elif args[0] == "push":
            self.files[args[2].removeprefix(prep.ROOT + "/")] = Path(args[1]).read_bytes()
        return subprocess.CompletedProcess(argv, 0, out, "")

    def changes(self):
        reading = (f"find {prep.ROOT}", "sha256sum ")
        return [a for a in self.calls if a[0] != "shell" or not (a[1] in self.reads or a[1].startswith(reading))]


def phone(adb, serial=SERIAL, dry_run=False):
    lines = []
    p = prep.Phone(serial, dry_run=dry_run, run=adb, out=lines.append)
    p.lines = lines
    return p


def run(p, *argv):
    args = prep.parser().parse_args(["--serial", p.serial, *argv])
    prep.check_phone(p)
    args.run(p, args)


class CheckPhone(unittest.TestCase):
    def refused(self, words, adb=None, serial=SERIAL):
        with self.assertRaisesRegex(prep.Refused, words):
            prep.check_phone(phone(adb or FakeAdb(), serial))

    def test_a_good_phone_passes_and_changes_nothing(self):
        adb = FakeAdb()
        run(phone(adb), "check")
        self.assertEqual([], adb.changes())

    def test_wifi_and_emulator_serials(self):
        self.refused("Wi-Fi", serial="192.168.1.5:5555")
        self.refused("Wi-Fi", serial="adb-ABC._adb-tls-connect._tcp")
        self.refused("emulator", serial="emulator-5554")
        self.refused("emulator", FakeAdb(**{"getprop ro.boot.qemu": "1"}))

    def test_wrong_model_account_and_state(self):
        self.refused("not a Pixel 7", FakeAdb(**{"getprop ro.product.model": "Pixel 7a"}))
        self.refused("account", FakeAdb(**{"dumpsys account": "Accounts: 1\n Account {name=a, type=b}"}))
        second_user = "Accounts: 0\n RegisteredServicesCache: x\nUser 10:\n Accounts: 1\n Account {name=a}"
        self.refused("account", FakeAdb(**{"dumpsys account": second_user}))
        self.refused("couldn't read", FakeAdb(**{"dumpsys account": ""}))
        adb = FakeAdb()
        adb.devices = f"{SERIAL} unauthorized usb:1-1\n"
        self.refused("unauthorized", adb)
        adb.devices = f"{SERIAL} device product:panther\n"
        self.refused("USB device", adb)
        self.refused("no phone", serial="OTHER")


class CopyAndVerify(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.set = Path(tmp.name)
        self.data = {"packs/a_1.zim": b"pack", "vectors/a_2.gvec": b"vectors", "voices/v.zip": b"voice"}
        files = []
        for path, data in self.data.items():
            (self.set / path).parent.mkdir(exist_ok=True)
            (self.set / path).write_bytes(data)
            files.append({"item": path.split("/")[1][0], "path": path, "size": len(data), "sha256": digest(data)})
        (self.set / "manifest.json").write_text(json.dumps({"files": files}))

    def test_copies_as_part_files_then_skips_them(self):
        adb = FakeAdb()
        run(phone(adb), "copy", "--set", str(self.set))
        self.assertEqual({p + ".part" for p in self.data}, set(adb.files))
        mkdir = next(a[1] for a in adb.changes() if a[0] == "shell")
        self.assertIn(f"{prep.ROOT}/vectors", mkdir)
        self.assertNotIn(f"{prep.ROOT}/packs ", mkdir + " ")
        adb.calls.clear()
        run(phone(adb), "copy", "--set", str(self.set))
        self.assertEqual([], [a for a in adb.calls if a[0] == "push"])

    def test_skips_installed_and_unpacked_and_recopies_a_short_part(self):
        adb = FakeAdb(**{f"find {prep.ROOT} -type d": f"{prep.ROOT}/packs\n{prep.ROOT}/voices/v"})
        adb.files = {"packs/a_1.zim": b"pack", "vectors/a_2.gvec.part": b"vec"}
        run(phone(adb), "copy", "--set", str(self.set))
        self.assertEqual([f"{prep.ROOT}/vectors/a_2.gvec.part"], [a[2] for a in adb.calls if a[0] == "push"])

    def test_only_limits_the_copy_and_refuses_an_unknown_id(self):
        adb = FakeAdb()
        run(phone(adb), "copy", "--set", str(self.set), "--only", "v")
        self.assertEqual(["voices/v.zip.part"], list(adb.files))
        with self.assertRaisesRegex(prep.Refused, "not in the set"):
            run(phone(adb), "copy", "--set", str(self.set), "--only", "zz")

    def test_refuses_wifi_on_and_no_room(self):
        for over, words in (({"cmd wifi status": "Wifi is enabled"}, "Wi-Fi off"),
                            ({"df -k /sdcard": "h\n/dev/fuse 1 1 10 1% /x"}, "free space")):
            adb = FakeAdb(**over)
            with self.assertRaisesRegex(prep.Refused, words):
                run(phone(adb), "copy", "--set", str(self.set))
            self.assertEqual([], adb.changes())

    def test_dry_run_changes_nothing(self):
        adb = FakeAdb()
        p = phone(adb, dry_run=True)
        run(p, "copy", "--set", str(self.set))
        self.assertEqual([], adb.changes())
        self.assertEqual(3, sum(line.startswith("would run: adb push") for line in p.lines))

    def test_verify(self):
        adb = FakeAdb()
        run(phone(adb), "copy", "--set", str(self.set))
        run(phone(adb), "verify", "--set", str(self.set), "--copied")
        with self.assertRaisesRegex(prep.Refused, "3 files"):
            run(phone(adb), "verify", "--set", str(self.set))
        adb.files = dict(self.data) | {"packs/other_1.zim": b"x"}
        p = phone(adb)
        run(p, "verify", "--set", str(self.set))
        self.assertIn("  not in the set: packs/other_1.zim", p.lines)
        adb.files["packs/a_1.zim"] = b"kcap"
        p = phone(adb)
        with self.assertRaisesRegex(prep.Refused, "1 files"):
            run(p, "verify", "--set", str(self.set))
        self.assertIn("  bad: packs/a_1.zim", p.lines)


class CleanupAndRearm(unittest.TestCase):
    def test_cleanup_forgets_each_network(self):
        adb = FakeAdb(**{"cmd wifi list-networks": "Network Id SSID Security type\n0 Home wpa2\n0 Home wpa3\n3 Cafe open"})
        with self.assertRaisesRegex(prep.Refused, "still there"):
            run(phone(adb), "cleanup")
        self.assertEqual(["cmd wifi forget-network 0", "cmd wifi forget-network 3"], [a[1] for a in adb.changes()])

    def test_rearm_turns_usb_debugging_off_last(self):
        adb = FakeAdb(**{f"pm list packages {prep.WIZARD}": f"package:{prep.WIZARD}"})
        run(phone(adb), "rearm")
        commands = [a[1] for a in adb.changes()]
        self.assertEqual("settings put global adb_enabled 0", commands[-1])
        self.assertEqual("settings put global adb_enabled 0", adb.calls[-1][1])
        self.assertLess(commands.index(f"pm uninstall --user 0 {prep.WIZARD}"),
                        commands.index(f"cmd package install-existing {prep.WIZARD}"))

    def test_rearm_refuses_an_unknown_wizard_or_saved_wifi(self):
        for adb, words in ((FakeAdb(**{f"pm list packages {prep.WIZARD}": "", "pm list packages": ""}), "--wizard"),
                           (FakeAdb(**{f"pm list packages {prep.WIZARD}": f"package:{prep.WIZARD}",
                                       "cmd wifi list-networks": "0 Home wpa2"}), "cleanup first")):
            with self.assertRaisesRegex(prep.Refused, words):
                run(phone(adb), "rearm")
            self.assertEqual([], adb.changes())

    def test_nothing_resets_or_reboots(self):
        source = Path(prep.__file__).read_text()
        for word in ('"reboot"', "MASTER_CLEAR", "FACTORY_RESET", "wipe"):
            self.assertNotIn(word, source)


CATALOG = {
    "packs": [{"id": "p", "snapshotDate": "2026-01-02", "sizeBytes": 5, "sha256": "a" * 64, "urls": ["u"],
               "vectors": {"url": "v", "sha256": "b" * 64, "sizeBytes": 1},
               "timeIndex": {"url": "t", "sha256": "c" * 64, "sizeBytes": 2},
               "sidecars": [{"kind": "gqid", "url": "q", "sha256": "d" * 64, "sizeBytes": 3}]}],
    "books": [{"id": "b", "releaseDate": "2026-03-04", "sizeBytes": 4, "sha256": "e" * 64, "urls": ["u"]}],
    "presets": [{"id": "set", "items": ["b"]}],
    "models": [{"id": "m", "fileName": "m.tflite", "sizeBytes": 6, "sha256": "f" * 64, "url": "u"}],
    "voices": [{"id": "v", "sizeBytes": 7, "sha256": "0" * 64, "url": "u"}],
}


class SetAndFetch(unittest.TestCase):
    def test_paths_are_the_apps(self):
        files = catalogset.set_files(CATALOG, ["p"], ["m"], ["v"], "set")
        self.assertEqual([
            "packs/p_2026-01-02.zim", "vectors/p_bbbbbbbbbbbb.gvec", "timeindex/p_cccccccccccc.gtime",
            "sidecars/p_dddddddddddd.gqid", "books/granger/b_2026-03-04.epub", "models/m.tflite", "voices/v.zip",
        ], [f.path for f in files])
        self.assertEqual(28, sum(f.size for f in files))
        with self.assertRaisesRegex(ValueError, "not in the catalog"):
            catalogset.set_files(CATALOG, ["gone"], [], [], "set")

    def test_fetch_reuses_a_matching_copy_and_leaves_the_original(self):
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()):
            old, dest = Path(tmp, "old"), Path(tmp, "set")
            old.mkdir()
            (old / "any-name").write_bytes(b"data")
            f = catalogset.SetFile("p", "packs/p.zim", 4, digest(b"data"), ())
            local = fetch.index_by_size([old], dest)
            self.assertEqual("copied", fetch.fetch_one(f, dest, local))
            self.assertEqual("present", fetch.fetch_one(f, dest, local))
            self.assertEqual(b"data", (old / "any-name").read_bytes())

    def test_a_big_file_comes_in_pieces_and_resumes(self):
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()):
            source, dest = Path(tmp, "source"), Path(tmp, "set")
            data = bytes(range(10))
            source.write_bytes(data)
            (dest / "packs").mkdir(parents=True)
            (dest / "packs/p.zim.partial").write_bytes(data[:3])  # from an interrupted run
            f = catalogset.SetFile("p", "packs/p.zim", 10, digest(data), (source.as_uri(),))
            with mock.patch.object(fetch, "PIECE", 4):
                self.assertEqual("downloaded", fetch.fetch_one(f, dest, {}))
            self.assertEqual(data, (dest / "packs/p.zim").read_bytes())
            self.assertEqual(["p.zim"], [p.name for p in (dest / "packs").iterdir()])

    def test_fetch_downloads_and_rejects_a_bad_checksum(self):
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()):
            source, dest = Path(tmp, "source"), Path(tmp, "set")
            source.write_bytes(b"data")
            url = source.as_uri()
            good = catalogset.SetFile("p", "packs/p.zim", 4, digest(b"data"), (url,))
            self.assertEqual("downloaded", fetch.fetch_one(good, dest, {}))
            bad = catalogset.SetFile("q", "packs/q.zim", 4, "0" * 64, (url,))
            with self.assertRaisesRegex(RuntimeError, "mismatch"):
                fetch.fetch_one(bad, dest, {})
            self.assertFalse((dest / "packs/q.zim").exists())


if __name__ == "__main__":
    unittest.main()
