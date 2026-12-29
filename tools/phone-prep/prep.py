#!/usr/bin/env python3
"""Prepare one sale phone over USB: install Granger, copy the set, check it, clean up, re-arm the setup wizard.

Every command names the phone (--serial) and first refuses anything but a Pixel 7 on USB with no account.
Nothing here resets or reboots a phone. See README.md for the order, including what you do by hand.
--dry-run runs the read-only checks and prints every command that would change the phone.
"""

import argparse
import json
import re
import shlex
import subprocess
import sys
from pathlib import Path

APP = "app.granger"
ROOT = f"/sdcard/Android/data/{APP}/files"
MODEL = "Pixel 7"
WIZARD = "com.google.android.setupwizard"
RESERVE_BYTES = 256 << 20  # Granger's own (QueuePolicy.RESERVE_BYTES)


class Refused(Exception):
    """A reason to stop before (further) changing the phone."""


class Phone:
    def __init__(self, serial, adb="adb", dry_run=False, run=subprocess.run, out=print):
        self.serial, self.adb, self.dry_run, self._run, self.out = serial, adb, dry_run, run, out

    def _call(self, args):
        done = self._run([self.adb, "-s", self.serial, *args], capture_output=True, text=True)
        if done.returncode:
            raise Refused(f"adb {' '.join(args[:3])} failed: {(done.stderr or done.stdout).strip()}")
        return done.stdout

    def read(self, command):
        """A shell command that changes nothing; runs in a dry run too."""
        return self._call(["shell", command]).strip()

    def change(self, *args):
        """An adb command that changes the phone."""
        if self.dry_run:
            self.out("would run: adb " + " ".join(shlex.quote(a) for a in args))
            return ""
        return self._call(list(args))

    def shell(self, *words):
        return self.change("shell", " ".join(shlex.quote(w) for w in words))

    def devices(self):
        return self._run([self.adb, "devices", "-l"], capture_output=True, text=True, check=True).stdout


def check_phone(phone):
    """Refuses the wrong phone. Never prints the serial or an account's name."""
    s = phone.serial
    if s.startswith("emulator-"):
        raise Refused("that is an emulator")
    if ":" in s or "._tcp" in s or "_adb-tls" in s:
        raise Refused("that is a Wi-Fi connection; connect the phone by USB")
    line = next((x.split() for x in phone.devices().splitlines() if x.split()[:1] == [s]), None)
    if line is None:
        raise Refused("no phone with that serial is connected")
    if line[1] != "device":
        raise Refused(f"the phone is '{line[1]}', not ready (unlock it and approve this computer)")
    if not any(x.startswith("usb:") for x in line[2:]):
        raise Refused("adb doesn't list that phone as a USB device")
    if phone.read("getprop ro.boot.qemu") == "1" or phone.read("getprop ro.kernel.qemu") == "1":
        raise Refused("that is an emulator")
    model = phone.read("getprop ro.product.model")
    if model != MODEL:
        raise Refused(f"this is a '{model}', not a {MODEL}")
    accounts = phone.read("dumpsys account")
    if not re.search(r"Accounts: \d+", accounts):
        raise Refused("couldn't read the phone's accounts")
    if re.search(r"Account \{name=|Accounts: [1-9]", accounts):
        raise Refused("the phone has an account; its owner must remove it first")


def free_bytes(phone):
    fields = phone.read("df -k /sdcard").splitlines()[-1].split()
    return int(fields[3]) * 1024


def report(phone):
    battery = re.search(r"level: (\d+)", phone.read("dumpsys battery"))
    phone.out(f"{MODEL}, Android {phone.read('getprop ro.build.version.release')}, "
              f"security patch {phone.read('getprop ro.build.version.security_patch')}")
    phone.out(f"free space {free_bytes(phone) / 1e9:.1f} GB, battery {battery.group(1) if battery else '?'}%")


def load_manifest(folder, only=()):
    files = json.loads((Path(folder) / "manifest.json").read_text())["files"]
    unknown = set(only) - {f["item"] for f in files}
    if unknown:
        raise Refused(f"not in the set: {', '.join(sorted(unknown))}")
    return [f for f in files if not only or f["item"] in only]


def require_app(phone):
    if phone.read(f"pm list packages {APP}").split().count(f"package:{APP}") != 1:
        raise Refused("Granger isn't installed; run install first")
    if phone.read(f"[ -d {ROOT}/packs ] && echo yes || true") != "yes":
        raise Refused("Granger hasn't made its folders yet; open it on the phone once")


def sizes_on_phone(phone):
    """{path under ROOT: size} for every file there."""
    out = phone.read(f"find {ROOT} -type f -exec stat -c '%s %n' {{}} +")
    found = {}
    for line in out.splitlines():
        size, name = line.split(" ", 1)
        found[name.removeprefix(ROOT + "/")] = int(size)
    return found


def folders_on_phone(phone):
    return {d.removeprefix(ROOT + "/") for d in phone.read(f"find {ROOT} -type d").splitlines()}


def voice_folder(f):
    """A voice's zip is unpacked and removed by Granger: the folder it leaves, else None."""
    return f["path"].removesuffix(".zip") if f["path"].startswith("voices/") else None


def plan_copy(files, sizes, folders):
    """The files still to push: not already there whole, as the finished file, the .part, or an unpacked voice."""
    return [f for f in files
            if sizes.get(f["path"]) != f["size"] and sizes.get(f["path"] + ".part") != f["size"]
            and voice_folder(f) not in folders]


def cmd_check(phone, args):
    report(phone)


def cmd_install(phone, args):
    missing = [a for a in args.apk if not Path(a).is_file()]
    if missing:
        raise Refused(f"no such file: {missing[0]}")
    phone.change("install" if len(args.apk) == 1 else "install-multiple", "-r", *map(str, args.apk))
    phone.shell("am", "start", "-W", "-n", f"{APP}/.MainActivity")


def cmd_copy(phone, args):
    files = load_manifest(args.set, args.only)
    require_app(phone)
    if not phone.read("cmd wifi status").startswith("Wifi is disabled"):  # "Wifi is enabled" otherwise
        raise Refused("turn Wi-Fi off first, so Granger can't download into the files being copied")
    folders = folders_on_phone(phone)
    todo = plan_copy(files, sizes_on_phone(phone), folders)
    for f in todo:
        local = Path(args.set) / f["path"]
        if not local.is_file() or local.stat().st_size != f["size"]:
            raise Refused(f"{f['path']} is missing or short on this computer; run fetch.py")
    need, free = sum(f["size"] for f in todo), free_bytes(phone)
    phone.out(f"{len(todo)} of {len(files)} files to copy, {need / 1e9:.2f} GB; {free / 1e9:.1f} GB free")
    if need + RESERVE_BYTES > free:
        raise Refused("not enough free space on the phone")
    new = sorted({f["path"].rsplit("/", 1)[0] for f in todo} - folders)
    if new:
        phone.out(f"folders Granger hasn't made, created by this script: {', '.join(new)}")
        phone.shell("mkdir", "-p", *(f"{ROOT}/{d}" for d in new))
    done = 0
    for n, f in enumerate(todo, 1):
        phone.change("push", str(Path(args.set) / f["path"]), f"{ROOT}/{f['path']}.part")
        done += f["size"]
        if not phone.dry_run and (f["size"] > 200_000_000 or n % 100 == 0 or n == len(todo)):
            phone.out(f"copied {n}/{len(todo)}, {done / 1e9:.1f} of {need / 1e9:.1f} GB")


def phone_hashes(phone, paths, batch=50):
    hashes = {}
    for i in range(0, len(paths), batch):
        out = phone.read("sha256sum " + " ".join(shlex.quote(f"{ROOT}/{p}") for p in paths[i:i + batch]))
        for line in out.splitlines():
            digest, name = line.split(None, 1)
            hashes[name.removeprefix(ROOT + "/")] = digest
    return hashes


def judge(files, sizes, folders, hashes_of):
    """Each file's state: installed, unpacked, copied (still .part), bad or missing. {state: [paths]}."""
    at, states = {}, {}
    for f in files:
        if f["path"] in sizes:
            at[f["path"]] = (f["path"], "installed")
        elif voice_folder(f) in folders:
            states.setdefault("unpacked", []).append(f["path"])
        elif f["path"] + ".part" in sizes:
            at[f["path"]] = (f["path"] + ".part", "copied")
        else:
            states.setdefault("missing", []).append(f["path"])
    hashes = hashes_of([name for name, _ in at.values()])
    for f in files:
        if f["path"] in at:
            name, state = at[f["path"]]
            states.setdefault(state if hashes.get(name) == f["sha256"] else "bad", []).append(f["path"])
    return states


def extras(files, sizes):
    """Packs, books and models on the phone that aren't in the set: something else was chosen in Granger."""
    ours = {f["path"] for f in files}
    return sorted(p for p in sizes if p.startswith(("packs/", "books/granger/", "models/"))
                  and p.removesuffix(".part") not in ours)


def cmd_verify(phone, args):
    files = load_manifest(args.set, args.only)
    require_app(phone)
    sizes = sizes_on_phone(phone)
    states = judge(files, sizes, folders_on_phone(phone), lambda p: phone_hashes(phone, p))
    if not args.only:
        for path in extras(files, sizes):
            phone.out(f"  not in the set: {path}")
    phone.out(", ".join(f"{k}: {len(v)}" for k, v in sorted(states.items())) + f" (of {len(files)})")
    wanted = {"installed", "unpacked"} | ({"copied"} if args.copied else set())
    failed = [(k, p) for k, v in states.items() if k not in wanted for p in v]
    for state, path in failed[:40]:
        phone.out(f"  {state}: {path}")
    if states.get("unpacked"):
        phone.out("unpacked voices can't be checksummed; Granger checked each zip before unpacking it")
    if failed:
        raise Refused(f"FAIL: {len(failed)} files")
    phone.out("PASS")


def saved_networks(phone):
    """Ids from `cmd wifi list-networks` (a header, then one line per network, the id first)."""
    return sorted({line.split()[0] for line in phone.read("cmd wifi list-networks").splitlines()
                   if line.split()[:1] and line.split()[0].isdigit()}, key=int)


def cmd_cleanup(phone, args):
    ids = saved_networks(phone)
    phone.out(f"forgetting {len(ids)} saved Wi-Fi networks")
    for ident in ids:
        phone.shell("cmd", "wifi", "forget-network", ident)
    if not phone.dry_run and saved_networks(phone):
        raise Refused("a saved Wi-Fi network is still there; forget it in Settings")


def cmd_rearm(phone, args):
    wizard = args.wizard
    if f"package:{wizard}" not in phone.read(f"pm list packages {shlex.quote(wizard)}").split():
        others = " ".join(x for x in phone.read("pm list packages").split() if "setup" in x.lower())
        raise Refused(f"{wizard} isn't on this phone; pass --wizard. Packages naming setup: {others or 'none'}")
    if saved_networks(phone) and not phone.dry_run:
        raise Refused("run cleanup first: a Wi-Fi network is still saved")
    phone.shell("settings", "put", "secure", "user_setup_complete", "0")
    phone.shell("settings", "put", "global", "device_provisioned", "0")
    phone.shell("pm", "uninstall", "--user", "0", wizard)
    phone.shell("cmd", "package", "install-existing", wizard)
    if not phone.dry_run and f"package:{wizard}" not in phone.read(f"pm list packages {shlex.quote(wizard)}").split():
        raise Refused(f"{wizard} did not come back; run: adb shell cmd package install-existing {wizard}")
    phone.shell("settings", "put", "global", "development_settings_enabled", "0")
    # Last: after this the phone no longer answers.
    phone.shell("settings", "put", "global", "adb_enabled", "0")
    phone.out("done; power the phone off by hand, then on, and confirm the first welcome screen")


def parser():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial", required=True, help="the USB phone, from `adb devices -l`")
    p.add_argument("--adb", default="adb")
    p.add_argument("--dry-run", action="store_true")
    sub = p.add_subparsers(dest="command", required=True)
    sub.add_parser("check", help="refuse the wrong phone; report version, free space, battery").set_defaults(run=cmd_check)
    i = sub.add_parser("install", help="install Granger's APK(s) and open it")
    i.add_argument("apk", nargs="+", type=Path)
    i.set_defaults(run=cmd_install)
    for name, run, text in (("copy", cmd_copy, "copy the set as .part files (Wi-Fi off)"),
                            ("verify", cmd_verify, "checksum the set on the phone")):
        c = sub.add_parser(name, help=text)
        c.add_argument("--set", required=True, type=Path, help="fetch.py's folder, with manifest.json")
        c.add_argument("--only", action="append", default=[], metavar="ID", help="just these items (repeatable)")
        c.set_defaults(run=run)
        if name == "verify":
            c.add_argument("--copied", action="store_true", help="before Granger has installed them: .part files pass")
    sub.add_parser("cleanup", help="forget every saved Wi-Fi network").set_defaults(run=cmd_cleanup)
    r = sub.add_parser("rearm", help="re-arm setup, turn off developer options, then USB debugging")
    r.add_argument("--wizard", default=WIZARD)
    r.set_defaults(run=cmd_rearm)
    return p


def main(argv=None):
    args = parser().parse_args(argv)
    phone = Phone(args.serial, args.adb, args.dry_run)
    try:
        check_phone(phone)
        args.run(phone, args)
    except Refused as e:
        print(f"stopped: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
