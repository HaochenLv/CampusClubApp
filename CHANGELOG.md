# Campus Club version history

The first two entries are tagged releases. The later entries are milestones in the LAN edition. Commit links identify the snapshots used for each entry.

## 2026-10-27 — Ktor startup and simulated sign-in

| Snapshot | Change | Verification |
| --- | --- | --- |
| [`v0.1.0`](https://github.com/HaochenLv/CampusClubApp/tree/v0.1.0) | Added the Gradle project, Ktor server and `GET /health`. | Ktor checked the health response and routing. |
| [`v0.2.0`](https://github.com/HaochenLv/CampusClubApp/tree/v0.2.0) | Stored demo student and teacher accounts in SQLite. Added login, logout and cookie-backed sessions. | Checked sign-in, invalid credentials, session expiry and persisted accounts. |

## 2026-11-16 — Club roles, review and registration

- **M2** introduced the local administrator, club creation and per-club organiser and reviewer permissions.
- **M3** added drafts, submission, review decisions and publication of approved versions. The milestone's recorded suite passed **41 tests**.
- **M4** added registration and withdrawal, deadline and capacity checks, and a student's booking list. Registration tests cover repeat requests and competition for the final place.

[M2–M4 snapshot `d28cf3a`](https://github.com/HaochenLv/CampusClubApp/tree/d28cf3a)

## 2026-11-16 — Activities after publication and LAN access

- **M5** added reviewed edits to published activities, cancellation and registration rounds for capacity changes.
- **M6** added personal notices, acknowledgement history and an optional SMTP queue.
- **M7–M8** added the LAN launch script, responsive pages, and four-role acceptance checks. The administrative listener stays bound to the host's loopback address.

[LAN snapshot `27d5f23`](https://github.com/HaochenLv/CampusClubApp/tree/27d5f23)

## 2026-12-01 — LAN edition 0.6.0

- Added club announcements, personal booking reminders and deletion of saved drafts and activities.
- Added a dedicated administrator club page with activity management and retained the overall activity list.
- Refined the student search and mobile sign-in. The ordinary activity and review views, and the administrator activity lists, now refresh in the background.
- Ran **73 automated tests**. Chrome checks used separate sessions for organiser, reviewer, student and administrator. They covered review decisions, bookings, activity deletion, and updates across accounts while preserving search text, open details and form values.

[Activity and live-update snapshot `f671fe2`](https://github.com/HaochenLv/CampusClubApp/tree/f671fe2) · [Group 15 responsibilities `46efec9`](https://github.com/HaochenLv/CampusClubApp/tree/46efec9)

## 2026-12-01 — Repository cleanup

- Updated the README to match the LAN edition and collected milestone notes in this file.
- Removed the superseded M3 and M4 guides, an unused login image and inactive CSS rules. The original milestone files are available in the M2–M4 snapshot.
- Reused the shared HTTP checks in the sign-in routes and the existing database instance during startup. The 73-test suite and the four-role browser workflow passed again, including mobile sign-in and activity list updates.

## Current checks

| Area | What is checked |
| --- | --- |
| Accounts and roles | Separate administrator access, sessions, per-club permissions, revocation and audit records |
| Drafts and review | Validation, stale edits, competing decisions, publication and review history |
| Bookings and activity changes | Deadline and capacity rules, duplicate requests, last-place concurrency, cancellation and history |
| Notifications and persistence | Reminders, announcement permissions, SMTP retries, restart and schema upgrades |

Run `./gradlew test` to reproduce the automated checks. See the [LAN acceptance record](docs/LAN_Acceptance.md) for the browser walkthrough and outcomes. Mobile-width Chrome checks are recorded there. Physical iPhone and Android checks are still pending.
