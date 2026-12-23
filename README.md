# Diala — telecaller Android app

Native Kotlin + Jetpack Compose (Material 3) app for Diala telecallers. It tracks work-SIM calls and the phone
dialer's own recordings, and is the telecaller's daily work tool (My Day, leads, after-call sheet with Diala AI
pre-fill, calendar, site visits, attendance, performance, closes, leaderboard, inbox).

- Package: `in.diala.app` (dev build: `in.diala.app.dev`, installs side by side)
- `minSdk 29` (Android 10) · `targetSdk 35` · direct APK only (not on the Play Store)
- Backend contract: `diala-backend/docs/FRONTEND_ANDROID_APP_API.md` and `FRONTEND_AUTH_FLOWS.md`

## Build

Requirements: JDK 17, Android SDK 35 (Android Studio Ladybug or newer, or the command-line tools).

```bash
./gradlew testDevDebugUnitTest          # unit tests
./gradlew assembleDevDebug              # dev APK (mock backend)
./gradlew assembleProdDebug             # prod APK against https://diala.menntun.in (debug-signed)
./gradlew assembleProdRelease           # signed release APK (see docs/RELEASE.md)
```

APKs land in `app/build/outputs/apk/<flavour>/<type>/`.

## Flavours

| Flavour | `BASE_URL` | Use |
|---|---|---|
| `dev` | `mock` | Built-in mock backend (`app/src/dev/assets/mock`): every screen works with no server. The responses were recorded from the real backend. Login with any email/password. To use a local backend instead, set `BASE_URL` in `app/build.gradle.kts` to e.g. `http://10.0.2.2:8000` (emulator) or your PC's LAN IP; cleartext is allowed only in `dev`. |
| `prod` | `https://diala.menntun.in` | Real backend. HTTPS only (`usesCleartextTraffic=false`). |

## Architecture

```
app/src/main/java/app/diala/
  data/net      Retrofit API, models, headers/refresh/error-routing interceptors (Net.kt)
  data/local    Room (calls, recordings, outbox, cache), DataStore settings, encrypted token store
  data/repo     Offline outbox (idempotent writes), cache, config, user actions
  tracking      Call log → work-SIM filter → sync; recordings → match → S3; heartbeat;
                foreground service, WorkManager, boot receiver, OEM screens, notifications
  ui            Compose screens: onboarding/setup, My Day, leads, after-call, calendar, visits, me, inbox, update
```

- MVVM, Hilt, coroutines + Flow, Retrofit + OkHttp + kotlinx.serialization, Room, WorkManager, DataStore,
  EncryptedSharedPreferences (Keystore), CameraX, Fused Location, Media3.
- **Offline-first**: calls and recordings are written to Room first and synced by queues; every user action
  (outcome, follow-up, note, visit, attendance, booking, lead) goes through the outbox with a fixed
  `Idempotency-Key`, retried with backoff (2 s, 5 s, 15 s, 60 s, 15 min).
- **Work SIM only**: call-log rows are filtered by `PHONE_ACCOUNT_ID` against every known form of the work SIM's
  account (subscription id, ICCID, TelecomManager handle id). Personal-SIM calls are never stored or sent.
  Recordings that match no work call are ignored and never uploaded.
- **No Firebase, no push, no analytics/crash SDKs, no API keys.** Notifications are local only.

## Where things are configured

- Brand colours/logo: `ui/theme/Theme.kt` (`Brand`), `res/values/colors.xml`, `res/drawable/ic_launcher_foreground.xml`.
- Strings: `res/values/strings.xml` (English), `res/values-hi/strings.xml` (Hindi).
- Recording folders per brand: `tracking/Logic.kt` (`DEFAULT_FOLDERS`), plus `GET /app/config` per phone model.

## Docs

- `docs/RELEASE.md` — keystore, signing, versionCode rules, uploading through the super-admin console.
- `docs/DEVICE_COMPATIBILITY.md` — brands, folders, dialer settings, unsupported dialers.
- `docs/QA_CHECKLIST.md` — manual test plan on real phones.
- `docs/TELECALLER_SETUP_GUIDE.md` — one-page setup guide in Hindi and English.
- `docs/CHECKPOINTS.md` — build checkpoints and differences from the API documents.
