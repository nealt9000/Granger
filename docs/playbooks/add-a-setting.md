# Add a setting

Copy the closest existing one. For an on/off switch the model is "Keep adult topics out of suggestions".

## Android

1. Stored value: `app/src/main/kotlin/app/granger/settings/`. Copy `ContentPrefs.kt`: an interface with a
   `StateFlow` and a setter, a `Memory` class for tests and a `Prefs` class over `SharedPreferences`. Choose the
   default on purpose and never rename a stored key.
2. Create it once in `app/src/main/kotlin/app/granger/GrangerApp.kt` (search `contentPrefs`).
3. Pass it to the settings screen in `GrangerNavHost.kt` (search `content = container.contentPrefs`).
4. Row: `app/src/main/kotlin/app/granger/settings/SettingsScreen.kt` (search `settings_keep_adult_off`). Give
   the `Switch` a test tag in `SettingsTags`.
5. Make the feature read the value.
6. Title and summary strings: follow [add-a-string.md](add-a-string.md) (`strings_settings.xml`, English and Spanish).
7. Test the screen row in `app/src/test/kotlin/app/granger/settings/SettingsScreenTest.kt`.

## iPhone

1. `ios/Granger/Sources/App/AppSettings.swift`: search `keepAdultOff` and repeat each of its places for your value
   (property with `didSet`, default in `init`, entry in `Keys`). Copy the `LibraryGate` part only if code off the
   main thread has to read it.
2. `ios/Granger/Sources/Settings/SettingsScreen.swift`: add a `Toggle` beside the one for `keepAdultOff`.
3. Add a row to `docs/superpowers/ios-parity.md`. If you leave the iPhone for later, the row is `[ ]`.

## Proving command

```sh
./gradlew :app:testDebugUnitTest --tests 'app.granger.settings.SettingsScreenTest' \
  --tests 'app.granger.settings.SettingsViewModelTest' --tests 'app.granger.SpanishStringsTest'
```

Pass: `BUILD SUCCESSFUL`. This does not build the iPhone app.
