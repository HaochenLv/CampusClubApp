# Campus Club version history

The first two entries are tagged releases. Later entries describe the features delivered in each project snapshot.

## 2026-10-27 — Ktor startup and simulated sign-in

| Snapshot | Change | Verification |
| --- | --- | --- |
| [`v0.1.0`](https://github.com/HaochenLv/CampusClubApp/tree/v0.1.0) | Added the Gradle project, Ktor server and `GET /health`. | Ktor checked the health response and routing. |
| [`v0.2.0`](https://github.com/HaochenLv/CampusClubApp/tree/v0.2.0) | Stored demo student and teacher accounts in SQLite. Added login, logout and cookie-backed sessions. | Checked sign-in, invalid credentials, session expiry and persisted accounts. |

## 2026-11-16 — Club roles, review and registration

- Introduced the administrator, club creation and per-club organiser and reviewer permissions.
- Added drafts, submission, review decisions and publication of approved versions. The review milestone's recorded suite passed **41 tests**.
- Added registration, withdrawal and the student's booking list. Registration tests cover repeat requests and competition for the final place.

[Club roles, review and registration snapshot `d28cf3a`](https://github.com/HaochenLv/CampusClubApp/tree/d28cf3a)

## 2026-11-16 — Activity changes and browser checks

- Added reviewed edits to published activities, cancellation and registration rounds for capacity changes.
- Added personal notices, acknowledgement history and an optional SMTP queue.
- Added responsive pages and four-role acceptance checks.

[Snapshot `27d5f23`](https://github.com/HaochenLv/CampusClubApp/tree/27d5f23)

## 2026-12-01 — Version 0.6.0

- Added club announcements, personal booking reminders and deletion of saved drafts and activities.
- Added a dedicated administrator club page with activity management and retained the overall activity list.
- Refined the student search and mobile sign-in. The ordinary activity and review views, and the administrator activity lists, now refresh in the background.
- Ran **73 automated tests**. Chrome checks used separate sessions for organiser, reviewer, student and administrator. They covered review decisions, bookings, activity deletion, and updates across accounts while preserving search text, open details and form values.

[Activity and live-update snapshot `f671fe2`](https://github.com/HaochenLv/CampusClubApp/tree/f671fe2) · [Group 15 responsibilities `46efec9`](https://github.com/HaochenLv/CampusClubApp/tree/46efec9)

## 2026-12-01 — Project documentation and verification

- Published English and Simplified Chinese project introductions, a system architecture diagram and a database ER diagram.
- Consolidated login request checks and reused the database instance during startup. The 73-test suite and the four-role browser workflow passed again.
- The team confirmed successful tests on both iPhone and Android devices.

## Current checks

| Area | What is checked |
| --- | --- |
| Accounts and roles | Separate administrator access, sessions, per-club permissions, revocation and audit records |
| Drafts and review | Validation, stale edits, competing decisions, publication and review history |
| Bookings and activity changes | Deadline and capacity rules, duplicate requests, last-place concurrency, cancellation and history |
| Notifications and persistence | Reminders, announcement permissions, SMTP retries, restart and schema upgrades |

Run `./gradlew test` to reproduce the automated checks. The [acceptance record](docs/LAN_Acceptance.md) covers the four-role browser walkthrough, mobile-width Chrome checks and device test results.
