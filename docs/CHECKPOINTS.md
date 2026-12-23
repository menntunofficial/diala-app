# Build checkpoints (section 15 of the build prompt)

Status as of 23 Dec 2026. ✅ = done and verified, 🟡 = built and verified as far as possible
without real phones, ❌ = not done.

**How it was verified**
- **Unit tests:** 31 tests (22 tracking logic, 9 network/queue). All pass in both the `dev` and `prod` builds.
- **Android lint:** no errors.
- **Release build:** the `prod` release APK is shrunk with R8 (about 7 MB). All 75 JSON data models keep their
  serializers, and the release APK launches cleanly to the login screen.
- **Software emulator** (Android 10, no Google Play services, one SIM), running the `dev` build against the
  built-in fake backend. The full first run and every main screen were driven by script. Calls were simulated
  on the emulator's SIM, and recording files were dropped into `Recordings/Call` the way a Samsung dialer saves them.

| # | Checkpoint | Status | Evidence / what's left |
|---|---|---|---|
| 1 | Skeleton, DI, theme, strings en/hi, networking, error routing, mock server | ✅ | Both flavours build; error-code routing and single-flight token refresh are unit-tested. |
| 2 | Auth: login, change password, consent, device wait, logout | ✅ / 🟡 | Login, consent, resume-after-kill verified on the emulator. Device-approval wait and forced password change are covered by routing tests, not yet clicked through on a phone. |
| 3 | Work SIM + setup wizard | 🟡 | Every row reads the phone's real state; battery Fix opened the system dialog; the test call turned green (call + recording detected). Still needs: two different OEM phones. |
| 4 | Call tracking engine | 🟡 | 4 work-SIM calls detected, synced and given server ids; no duplicates after reinstall and resync. Personal-SIM exclusion is unit-tested only: the emulator has one SIM. Needs a dual-SIM phone. |
| 5 | Recordings: detect, match, upload | 🟡 | 4/4 recordings matched to the right call (±90 s) and uploaded (presigned PUT, then complete). Capture ≥ 95 % on a real 10-call day is still to measure. |
| 6 | Heartbeat, foreground service, boot/update restart, notifications | 🟡 | Foreground service starts in working hours with its silent notification; WorkManager periodic job scheduled. Reboot/Doze/8-hour idle need a Xiaomi and a Samsung. |
| 7 | My Day, Leads, Lead detail, Add lead, Call button | ✅ | All render with data; work-SIM call intent uses the saved SIM handle. |
| 8 | After-call sheet + AI polling + chips | ✅ | Diala AI summary, "Use ₹75 L / 2 BHK / Wakad" chips, prefilled result and temperature; outcome saved through the queue. |
| 9 | Calendar, follow-ups, site visits GPS + photo | ✅ | Visit booked (date, time, project); check-in with GPS fix and camera photo; booking outcome ₹72.5 L / unit saved. |
| 10 | Me, performance, closes, leaderboard, tracked, phone health, attendance, settings, inbox | ✅ | Every page opened; attendance check-in synced. |
| 11 | In-app update | 🟡 | Download, size/sha check and installer are built. v1 → v2 with pending uploads must be tried on a phone once the first release is uploaded. |
| 12 | Offline, empty/error states, Hindi pass, accessibility | 🟡 | Hindi verified on My Day and the after-call sheet; queue retry rules unit-tested. A full TalkBack pass is not done. |
| 13 | Final review against the prompt; nothing stubbed | ✅ | No stubs. Real-phone items above are listed in `QA_CHECKLIST.md`. |

## Bugs found and fixed during the emulator run
1. **Android 10 crash in the setup wizard.** It called an Android 11-only storage check. That check is now guarded, and legacy storage is on for Android 10.
2. **Setup wizard race.** A screen refresh could overwrite the test-call result. Updates are now atomic.
3. **Recordings could get stuck.** A call the server left out of its sync reply was marked sent with no server id, so its recording never uploaded. It now stays queued.
4. **Site-visit check-in hung** on phones without Google Play services. The app now falls back to Android's own GPS, with a clear "couldn't get location" message.
5. **Raw codes on screen** ("done_on_time", "assigned:incoming_call"). They are now readable labels in English and Hindi.
6. **Text fixes:**
   - "Use₹75 L" had a missing space.
   - "1 bookings" and similar counts now use plurals.
   - The consent line showed an empty date.
7. **Greeting and target nudge** were always English and always "Good morning". The phone now builds them for the time of day and in the chosen language.
8. **Blue status chips showed a "NEW" icon** for every status. They now show a neutral info icon.

## Differences between the build prompt and the backend API
- **Config lists:** the app needs projects, lead statuses, result tags and lost reasons. Backend PR #7 adds them to `GET /app/config`. Until that PR is merged, the app uses built-in defaults.
- **Attendance:** `my-day` returns no attendance status, so the app keeps today's check-in/check-out on the phone.
- **Discarding queues:** there is no endpoint for it. When a different user logs in on the same phone, the app clears the queues locally.
- **`inbox/read`:** takes a raw JSON array of ids as its body, not an object.
- **`ring_seconds`:** can't be derived from Android's call log, so it is always sent as null.
- **APK checksum and size:** `apk_sha256` and `apk_size` are optional in version-check because admin releases don't store them. The app checks them only when present.
- **Server text is English only:** `my-day.greeting` and `progress.nudge` are English. The app builds its own (see fix 7). A localised server field would be cleaner later.
