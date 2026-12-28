# Add a string (English, Spanish, iPhone)

One string per pass. Files are named by screen area, for example `settings`.

## Steps

1. Add the English to `app/src/main/res/values/strings_<area>.xml`:
   `<string name="<area>_<what>">Words</string>`
2. Add the same name to `app/src/main/res/values-es/strings_<area>.xml`. Spanish is neutral Latin American and
   says "tú". Keep every placeholder (`%1$s`, `%2$d`). A plural needs `one` and `other` in both files.
3. Use it:
   - Android screen: `stringResource(R.string.<name>)`.
   - Shared model in `core/screens`: `UiText.Res("<name>")` or `UiText.Plural("<name>")`, then run
     `python3 tools/ios/make_text_ids.py --build /nonexistent`.
   - Some modules (`core/downloads`, `core/player`, `core/speech`) have their own `values` and `values-es`
     `strings.xml`; use the module's own pair there.
4. iPhone, only if the iPhone shows it: write the English literal in SwiftUI (`Text("Words")`). Then:
   - Same English as the Android string: the generator copies the Spanish.
   - iPhone-only words: add `"Words": "Palabras"` to `ios/Granger/Resources/ios-only-strings.json`
     (placeholders there are `%@` and `%lld`).
5. Update `ios/Granger/Resources/Localizable.xcstrings`, one of two ways:
   - With an iPhone Simulator build **of this worktree**: `python3 tools/ios/make_text_ids.py`.
   - Without one: add the one entry by hand, copying the shape of its neighbours (keys are sorted).

## Warning

`make_text_ids.py` with no `--build` uses the newest Granger build on the Mac. If that build is from another
checkout, it **empties** `Localizable.xcstrings`. After any run check `git diff --stat`. If that file lost
thousands of lines: `git checkout -- ios/Granger/Resources/Localizable.xcstrings`, then use `--build /nonexistent`.

## Proving command

```sh
./gradlew :app:testDebugUnitTest --tests 'app.granger.SpanishStringsTest' --tests 'app.granger.ScreenTextIdsTest' \
  --tests 'app.granger.HardcodedStringsTest' && python3 tools/ios/make_text_ids.py --check --build /nonexistent
```

Pass: `BUILD SUCCESSFUL` and exit code 0. The note "catalog not checked" is expected: this does not check the
iPhone catalog. To check that too, build the iPhone app in this worktree and run the script with `--check` alone.
