# Device compatibility

**Status: not yet tested on real phones.** The table below is what the app supports by design. Fill in the
"Tested" columns as the QA checklist (`docs/QA_CHECKLIST.md`) is run on each phone.

| Brand / dialer | Recording folder(s) the app scans | Dialer "auto record" path | Work-SIM `PHONE_ACCOUNT_ID` form | Tested model / Android | Result |
|---|---|---|---|---|---|
| Samsung (Samsung Phone) | `Recordings/Call`, older `Call` | Phone → ⋮ → Settings → Record calls → Auto record calls → All calls | subscription id | — | — |
| Xiaomi / Redmi / Poco (MIUI dialer) | `MIUI/sound_recorder/call_rec` | Phone → ⋮ → Settings → Call recording → Record calls automatically | ICCID (sometimes trailing `F`) | — | — |
| Oppo / Realme / OnePlus (ColorOS dialer) | `Recordings/Call Recordings`, `Music/Recordings/Call Recordings` | Phone → ⋮ → Settings → Call recording → Auto record | subscription id or ICCID | — | — |
| Vivo / iQOO | `Recordings/Record/Call`, `Record/Call` | Phone → Settings → Call recording → Auto record all calls | subscription id | — | — |
| Motorola / others with AOSP-style dialer | generic scan: `Recordings`, `Music/Recordings`, `CallRecordings`, `PhoneRecord` | varies | handle id via TelecomManager | — | — |

Folders and filename patterns also come from the backend per model (`GET /app/config` → `recording`), and the
setup wizard's test call records the folder actually used on that phone.

## Known unsupported dialers

- **Google Phone app (Pixel, Motorola one, some Nokia)**: recordings are stored inside the Phone app's private
  storage that no other app can read. Diala detects it (`defaultDialerPackage == com.google.android.dialer`),
  shows "This phone's dialer keeps recordings private…", and reports `recorder_enabled: false` in setup-check so
  the admin sees it. Calls are still tracked.
- Any phone where the dialer has no built-in call recording (some carrier-locked models).

## Android versions

| Version | Notes |
|---|---|
| 10 (API 29) | `PhoneStateListener`; storage via `READ_EXTERNAL_STORAGE` or all-files access. |
| 11–12 | All-files access recommended; TelecomManager handle → subscription mapping available. |
| 13 | Notification permission; `READ_MEDIA_AUDIO` fallback. |
| 14–15 | Foreground service type `specialUse` with a stated purpose; `dataSync` not used. |
