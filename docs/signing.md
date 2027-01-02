# Signing the app

Android installs an update only if it is signed with the key of the installed app. Debug builds use
the debug key of the PC that builds them, so they differ from one PC to another. Release builds use
one stable key, which the owner keeps in two copies outside the repository.

## Set up a PC
Add these lines to `~/.gradle/gradle.properties` (never to a file of the repository):

```properties
androidnotes.keystore=C:/path/to/androidnotes.jks
androidnotes.keyAlias=androidnotes
```

The password is written in no file, because agents can read the files of the PC. Type it in a
PowerShell window of your own, outside any agent session, then build there:

```powershell
$p = Read-Host "Password" -AsSecureString
${env:ORG_GRADLE_PROJECT_androidnotes.keystorePassword} = [Net.NetworkCredential]::new('', $p).Password
.\gradlew assembleRelease
```

Close the window when you are done. Only the owner can make a signed build: an agent never asks for
the password.

- `bash scripts/device.sh install release` builds, signs and installs the app. It needs the password
  in its environment too.
- Without the key or the password, debug builds and tests still work, and a release build says what
  is missing.

## Change the key of an installed app
Android refuses a release build over an app that has a debug key
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). **Never uninstall the app to get past this: it deletes the
notes.**

Not tried on a device yet. Try all of it on a test device with test notes first.

### 1. Copy the data
Debug builds only, in Git Bash, with the app closed:

```bash
adb exec-out run-as com.anvret.androidnotes tar -cf - databases files > androidnotes-data.tar
tar -tf androidnotes-data.tar
```

The list must show the database and the page files. Keep the copy until the notes are checked.

### 2. First choice: rotate the key, without uninstalling
An APK can carry a proof, signed with the old key, that the new key replaces it. It needs the debug
key that signed the installed app: `~/.android/debug.keystore` of the PC that built it (password
`android`). `apksigner` is in `build-tools/<version>` of the Android SDK, and asks for the passwords.

```bash
apksigner rotate --out androidnotes.lineage \
  --old-signer --ks debug.keystore --ks-key-alias androiddebugkey \
  --new-signer --ks androidnotes.jks --ks-key-alias androidnotes
./gradlew assembleRelease
apksigner sign --lineage androidnotes.lineage --out androidnotes-rotated.apk \
  --ks debug.keystore --ks-key-alias androiddebugkey \
  --next-signer --ks androidnotes.jks --ks-key-alias androidnotes \
  app/build/outputs/apk/release/app-release.apk
adb install -r androidnotes-rotated.apk
```

Check that the notes are intact, then that an ordinary `bash scripts/device.sh install release` is
accepted over it. Keep these files out of the repository.

### 3. If Android refuses: back up, uninstall, install, restore
This needs the backup of v2 (ADR 0006).

1. On the PC that built the installed app, install a debug build that has the backup, over the app.
   Version 1 cannot open the notes after that.
2. Settings: make a backup by hand, and copy the file to another device.
3. Restore that file on a test device, and check the notes there.
4. Only then, uninstall the app and run `bash scripts/device.sh install release`.
5. Settings: restore the backup, and check the notes.
