# Sale-phone prep

Loads Granger and its content set onto a Pixel 7 over USB, and leaves the phone at first-time setup for the buyer.
**Not yet run on a real phone.** No script here resets or reboots a phone.

| Script | Does |
|---|---|
| `fetch.py` | Downloads the set to this computer from the signed catalog (resumable, every checksum checked) |
| `prep.py` | Everything that talks to the phone |
| `catalogset.py` | Which items are in the set, and where each file goes in Granger's storage |

## Once

```sh
python3 tools/phone-prep/fetch.py --dest ~/phone-prep-packs --reuse ~/granger-packs
```

Needs `cryptography`. `--list` prints the count and size only. `--reuse` folders are read and copied from, never changed.
It stops if the drive would be left with less than 100 GB free. Run it again after the catalog changes.

## Per phone

On the phone first: skip setup (no Google account, no screen lock, no SIM), turn on USB debugging, approve this
computer. `adb devices -l` shows the serial. Don't write serials or IMEIs down in the repo or in tickets.

`P="python3 tools/phone-prep/prep.py --serial <serial>"`; add `--dry-run` before the command to see what it would do.

1. `$P check`
2. `$P install granger.apk` (several APKs for a split install)
3. By hand: join Wi-Fi, open Granger so it loads the catalog, then **turn Wi-Fi off**.
4. By hand: in Granger, choose the whole set (versions with pictures, nothing extra) and start. Downloads wait for
   Wi-Fi. `python3 tools/phone-prep/fetch.py --dest ~/phone-prep-packs --list` prints the size to expect.
5. `$P copy --set ~/phone-prep-packs`, then `$P verify --set ~/phone-prep-packs --copied`
6. By hand: turn Wi-Fi on. Granger checks the copied files instead of downloading them. Wait until Downloads is done.
7. `$P verify --set ~/phone-prep-packs`
8. `$P cleanup`, then `$P rearm`
9. By hand: power off, power on, see the first welcome screen, power off.

**Choose before copying (steps 4 and 5).** Granger refuses to queue a download unless its full size fits in free
space, and does not count the bytes already in a `.part` file (`QueuePolicy.check`). Copied first, an 83 GB set
leaves no room to choose it.

**Leftover:** the phone remembers this computer's USB approval. "Revoke USB debugging authorizations" in Developer
options clears it, by hand, only before `rearm` turns debugging off (it also cuts the script off).

## Trial one small group first

`--only <catalog id>` (repeatable) limits `copy` and `verify`. Before the first full load, do steps 1 to 7 with one
small pack that has search files (`wikipedia_en_knots_maxi`), one book, one voice and
`embeddinggemma-2-text-270m`. It answers two open questions:

- Granger makes only `packs/` and `books/` itself. The script creates the other folders (`vectors/`, `models/`,
  `voices/`, `books/granger/` and so on), and it is **unknown whether Granger can use a folder that adb created**.
- Whether choosing the set works with Wi-Fi off, and each kind of file is accepted without downloading.

## Tests

```sh
python3 -m pytest -q tools/phone-prep
```
