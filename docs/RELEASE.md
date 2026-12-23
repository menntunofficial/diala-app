# Releasing the Diala APK

The app is distributed as a signed APK through the Diala super-admin console (no Play Store).
Phones check `GET /auth/app/version-check` on launch and once a day.

## 1. Create the release keystore (once, ever)

```bash
keytool -genkeypair -v -keystore diala-release.jks -alias diala -keyalg RSA -keysize 4096 -validity 10000
```

**Keep it safe.** Every future update must be signed with this exact key; if it is lost, every phone has to
uninstall and reinstall Diala (losing unsent queues). Store:
- the `.jks` file in two places: a password manager (as an attachment) and an encrypted offline backup;
- the store password and key password in the password manager;
- never in git, chat or email.

## 2. Point the build at it

Create `keystore.properties` in the project root (git-ignored):

```
storeFile=/absolute/path/diala-release.jks
storePassword=…
keyAlias=diala
keyPassword=…
```

Or set `DIALA_KEYSTORE_FILE`, `DIALA_KEYSTORE_PASSWORD`, `DIALA_KEY_ALIAS`, `DIALA_KEY_PASSWORD` in CI.

## 3. Version numbers

In `app/build.gradle.kts`:
- `versionCode`: an integer that **must go up by 1** for every APK you upload. The backend compares it with
  `min_supported` and `latest_version_code`.
- `versionName`: human text, e.g. `1.2.0`.

## 4. Build

```bash
./gradlew testProdReleaseUnitTest assembleProdRelease
# → app/build/outputs/apk/prod/release/app-prod-release.apk
```

Check it: `apksigner verify --print-certs app-prod-release.apk` (the certificate must be the same every release).

## 5. Upload through the super-admin console

1. `POST /admin/releases/upload-url {version_code, version_name}` → PUT the APK to the returned URL.
2. `POST /admin/releases {version_code, version_name, apk_s3_key, min_supported, force_update, notes, published: true}`.
   - `min_supported`: oldest versionCode still allowed. Raising it forces older phones to update (they get `426`).
   - `force_update: true` makes the update screen blocking for everyone below this version.
3. Watch `devices_updated_pct` in `GET /admin/releases`.

Unsent calls, recordings and actions are stored in Room and survive the update.
