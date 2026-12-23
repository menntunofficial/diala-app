# Manual QA checklist (real phones)

Run on at least: one Samsung, one Vivo, one Xiaomi/Redmi, one Oppo/Realme. Each phone dual-SIM: work SIM +
personal SIM. Record results in the table at the bottom. **Status: not run on real phones yet.** The emulator results (Android 10, one SIM) are in `CHECKPOINTS.md`.

## A. First run
1. Fresh install → language → intro → login with a temporary password → forced password change.
2. Consent text shows the backend's version; Decline logs out; Accept continues.
3. New phone for an existing telecaller → "Waiting for your admin" → approve in dashboard → log in → continues.
4. Work SIM screen pre-selects the SIM whose number matches the admin's work number.
5. Setup wizard: every row has a working Fix button on this brand; test call turns green within 2 minutes.

## B. Call tracking
6. Make 10 calls on the work SIM and 10 on the personal SIM (mix of outgoing, incoming, missed, rejected).
   Expected: only the 10 work-SIM calls appear in the dashboard; none of the personal ones.
7. Force 3 resyncs (Me → Phone health → Sync now): no duplicate calls.
8. Delete one work-SIM call from the phone's call log → manager gets a "calls deleted from call log" alert.
9. Airplane mode during 3 calls, then back online → all 3 appear within 15 minutes.

## C. Recordings
10. 10-call test day (connected ≥ 10 s): ≥ 95 % recordings uploaded within 2 hours; Diala AI summary appears.
11. Personal-SIM recordings: never uploaded (check S3 / dashboard).
12. Turn off data for 3 hours → "Recordings waiting to upload" notification → turn on → uploads finish.

## D. Reliability
13. Reboot → tracking resumes without opening the app (heartbeat in dashboard within 15 min).
14. Leave idle 8 hours (screen off) on Xiaomi and Samsung → no "phone offline" alert in working hours.
15. Force stop → next open shows the red banner; heartbeat resumes after opening.
16. Revoke call-log permission → "Diala stopped tracking" notification and red banner.
17. Update the app (v1 → v2) with recordings pending → pending uploads finish after the update.

## E. Work screens
18. My Day: rings, nudge, to-do order (red first), Call opens the dialer on the **work SIM**.
19. After-call sheet opens on return from a Diala-started call; AI chips fill only empty fields; Lost needs a reason.
20. Leads search/filters; lead detail timeline plays own recordings; add lead with an existing number shows the existing lead.
21. Calendar day/week/month, reschedule, mark done; site visit check-in with GPS + photo; outcome; booking.
22. Me: performance, closes, leaderboard (hidden when the tenant turns it off), what is tracked, phone health, settings.
23. Hindi: switch language; every screen readable, no clipped text.
24. Offline: open every tab offline → cached data with "Offline, will sync" banner; actions say "Saved on the phone".

| # | Samsung | Vivo | Xiaomi | Oppo/Realme | Notes |
|---|---|---|---|---|---|
| 1–24 | | | | | |
