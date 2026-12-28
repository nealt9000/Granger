# Release to Granger's F-Droid repo

Only when Neal asked, in the same pass as [release-play.md](release-play.md), with the same version code. The APK is
made from the Play AAB.

The F-Droid workspace is the folder `granger-fdroid`, beside this repository's folder. It is not in git and holds
secrets: don't open `config.yml`, don't copy it anywhere. The exact signing and upload commands are in the headers
of its `publish.sh`; follow them.

## Steps

1. From the release AAB make a universal APK with `bundletool`, remove every native library that isn't arm64 and
   the old `META-INF` signature files, `zipalign`, then `apksigner` with the upload key.
2. In the workspace: copy it to `repo/app.granger_<code>.apk` and run `fdroid update`.
3. `./r2-upload.sh repo/app.granger_<code>.apk` (publishes the APK). The public URL must answer 200 and its
   SHA-256 must match the index.
4. `./publish.sh` copies the index into the `granger-site` repository.
5. In `granger-site`: a branch and a pull request "F-Droid: publish <code>". Neal merges; it is live then.

Never serve an APK with a redirect (3xx): F-Droid clients refuse it.

## Proving command

After Neal merges:

```sh
curl -sf https://opengranger.org/fdroid/repo/index-v2.json | python3 -I -c 'import json,sys; v=json.load(sys.stdin)["packages"]["app.granger"]["versions"].values(); print(max(x["manifest"]["versionCode"] for x in v))'
```

Pass: it prints the version code you released. Then this prints `200`:

```sh
curl -s -o /dev/null -w '%{http_code}\n' https://opengranger.org/fdroid/repo/app.granger_<code>.apk
```
