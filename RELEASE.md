# Building the release app

The release build strips unused code and resources and shortens names (R8). It is what you would install for everyday use.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
./gradlew :app:assembleRelease
```

Without a signing key the result is `app/build/outputs/apk/release/app-release-unsigned.apk`, which Android will not install.
It still proves the release build compiles.

## Signing it

Android only installs an update over an existing app when both are signed with the same key, so make the key once and keep it.
Losing it means the app can never be updated in place again; the data would have to come across by backup and restore.

1. Make a keystore (you choose the passwords; they are asked for on the terminal and not stored anywhere by this command):

   ```bash
   keytool -genkeypair -v -keystore passbook-release.jks -alias passbook -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Next to this file, create `keystore.properties` (it is ignored by git, as is the keystore):

   ```
   storeFile=passbook-release.jks
   storePassword=...
   keyAlias=passbook
   keyPassword=...
   ```

3. Build again. The signed app is `app/build/outputs/apk/release/app-release.apk`.

The debug app on your phone is signed with the debug key, so the release app cannot be installed over it. Make a backup in the
debug app, uninstall it, install the release app, and restore.

To try a debug build on a phone that already has a Passbook signed with another key, without touching it, build with
`./gradlew installDebug -PbesideOwn`: it installs as a second app, `app.passbook.dev`, for sample data (`--ez demo true`),
since Gmail and Drive sign-in are tied to the app id.

A backup locked with a password is written in a newer format since 11 December 2026 (`PBKENC3`, sealed a chunk at a time).
A build from before that day cannot open it and will say the file is not a Passbook backup; newer builds open the older
formats. So restore a new backup only into a build at least as new as the one that made it, and keep the old build's own
backup until the new build has been seen to restore.

Google sign-in is tied to the signing key: the release key's SHA-1 must be added to the OAuth client in Google Cloud, or Gmail
and Drive will refuse to connect from the release app.
