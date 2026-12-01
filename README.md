# Campus Club

Campus Club is Group 15's Software Engineering mini project for campus club activities. It is a responsive web app built with Kotlin, Ktor and SQLite.

## LAN edition · 0.6.0

Students can discover activities, register from the activity card, view their bookings and set reminders on the same Wi-Fi. Organisers manage drafts, participants, changes and cancellations. Reviewers compare versions and approve, return or reject submissions. The local administrator manages clubs, activities and account access.

| Milestone | Implemented scope |
| --- | --- |
| M0–M2 | Startup, simulated sign-in, clubs and locally managed roles |
| M3–M4 | Activity drafts, review, publication, booking and withdrawal |
| M5 | Changes after publication, cancellation and registration rounds |
| M6 | Personal notices, acknowledgement, optional SMTP delivery and retries |
| M7 | Responsive LAN site, app manifest and offline landing in a secure context |
| M8 | Requirement mapping, four-role walkthrough and regression evidence |

The LAN edition also supports club announcements. The [LAN acceptance record](docs/LAN_Acceptance.md) covers the four-role walkthrough and test evidence.

## Group 15 team responsibilities

Each member is the main point of contact for a set of features. Members coordinate the parts that connect through the UI, API and database and test those flows together.

| Member | Main responsibilities | Coordination and documentation |
| --- | --- | --- |
| **Haochen Lv** | Account sign-in and session handling, activity validation, and the submission and review workflow | Project coordination, GitHub repository management and meeting notes |
| **Sicheng Huang** | SQLite data model and persistence, registration and withdrawal rules, capacity and deadline checks, and reminder data | Document the data model and verify duplicate registration handling and restart persistence |
| **Han Luo** | Student interface for activity browsing, title search, activity details, direct registration and My activities | Shared interface conventions and local image assets |
| **Yusong Chen** | Organiser interface for drafting, submitting, editing and cancelling activities, and viewing participants | Coordinate cross-testing and maintain test evidence, Wiki content and demo notes |

Haochen and Yusong cross-test the organiser and reviewer flow from draft to publication. Sicheng and Han cross-test registration, booking history and reminders from the student interface through to SQLite. Each member records reproducible checks for their module. The team reviews progress and blockers at regular check-ins and shares upkeep of the project records.

## Requirements

- JDK 21
- Internet access for the first build to download Gradle and dependencies

Versions are pinned to Kotlin 2.4.21, Ktor 3.6.0, and Gradle 9.6.1.
SQLite is accessed using the Xerial JDBC driver 3.53.4.0.
The Gradle Wrapper is included, so a separate Gradle installation is not required.

## Run locally

Open a terminal in the `CampusClubApp` directory and run:

```sh
./gradlew run
```

Wait for both local addresses to appear. The command keeps running while the
servers are available; Gradle showing `EXECUTING` is normal. Press `Ctrl+C` to stop.

- Student / teacher page: <http://127.0.0.1:8080/>
- Administrator page: <http://127.0.0.1:8081/admin/>

These are separate Ktor applications with separate routes and session stores.
By default both bind only to `127.0.0.1`. The ordinary listener can opt into LAN
access with `CAMPUS_CLUB_HOST` and `CAMPUS_CLUB_ALLOWED_ORIGINS`; the administrator
listener always stays on `127.0.0.1`.
Stop the server before rebuilding Kotlin code, then restart it to load changes.

Open <http://127.0.0.1:8080/health> in a browser on the same Mac, or use another
terminal:

```sh
curl -i http://127.0.0.1:8080/health
```

The response includes `HTTP/1.1 200 OK`, an `application/json` content type, and:

```json
{"status":"ok"}
```

The home page is served by Ktor from bundled HTML, CSS, and JavaScript. No frontend
build tool or additional development server is needed. Assets are stored locally,
so the interface does not depend on a CDN or the university website at runtime.

## Open on a phone over Wi-Fi

Connect the phone and Mac to the same Wi-Fi, keep the Mac awake and run this command with the previous server stopped. The launcher builds the app on first use and when the application sources change. A fresh checkout needs internet access for the first build. An up-to-date installed build starts directly and works without internet access.

```sh
./scripts/run-lan.sh
```

Open the first address printed by the script on the phone. The second address opens administration on the Mac. Run the script again after switching networks. On a machine with multiple network adapters, set `CAMPUS_CLUB_LAN_IP` to the IPv4 address of the Wi-Fi adapter. Normal browsing, booking and club management work over LAN HTTP. The service worker's offline landing requires a secure context, such as localhost or HTTPS.

## Demonstration accounts

These fictional accounts are initialized automatically on startup. Use only
these demonstration passwords; this application does not connect to campus login.

| Account type | Campus number | Name | Demo password |
| --- | --- | --- | --- |
| `STUDENT` | `s1` | Alex Chen | `123` |
| `STUDENT` | `s2` | Jamie Lee | `123` |
| `TEACHER` | `t1` | Morgan Wu | `123` |

All local demo passwords are `123`, including the administrator. Campus numbers
accept either uppercase or lowercase input. Legacy demo numbers are renamed in place
on startup, preserving user IDs, club roles, and activity history. Later starts do
not reset passwords for existing short logins.

Account type describes identity, not a club role. Students and teachers can hold
either club role; neither identity automatically grants organiser or reviewer access.

## Try the login flow

Keep the server running and execute these commands from another terminal.
The cookie file contains a session identifier, not an account database.

```sh
# Without a session, this returns 401.
curl -i http://127.0.0.1:8080/api/v1/users/me

# Log in and save the cookie.
curl -i -c campus.cookies \
  -H 'Content-Type: application/json' \
  -d '{"accountType":"STUDENT","campusNumber":"s1","password":"123"}' \
  http://127.0.0.1:8080/api/v1/auth/login

# Send the cookie to retrieve the current user's profile.
curl -i -b campus.cookies http://127.0.0.1:8080/api/v1/users/me

# Log out, invalidate the server record, and clear the saved cookie.
curl -i -X POST -b campus.cookies -c campus.cookies \
  http://127.0.0.1:8080/api/v1/auth/logout

# This returns 401 again.
curl -i -b campus.cookies http://127.0.0.1:8080/api/v1/users/me
```

Successful login and current-user lookup return a profile such as:

```json
{"id":1,"accountType":"STUDENT","campusNumber":"s1","fullName":"Alex Chen","status":"ACTIVE"}
```

IDs are assigned by the database. Responses never contain passwords or hashes.

| Endpoint | Successful response | Expected failures |
| --- | --- | --- |
| `GET /health` | `200`, `{"status":"ok"}` | — |
| `POST /api/v1/auth/login` | `200`, profile and session cookie | `400` invalid input; `401` invalid credentials; `403` suspended account or foreign origin; `415` non-JSON body |
| `GET /api/v1/users/me` | `200`, own profile | `401` missing, invalid, expired, revoked session, or inactive account |
| `POST /api/v1/auth/logout` | `204`, empty body, including when already logged out | `403` foreign origin |

Errors use a JSON body, for example `{"error":"Invalid credentials."}`.
The account type must be `STUDENT` or `TEACHER`. Campus numbers are trimmed and
normalized to lowercase. Passwords must contain 1–128 characters; account numbers
must contain 1–32 ASCII letters or digits.

## Storage and session behavior

- SQLite data lives at `data/campus_club.db`. The file remains after shutdown.
  Set `CAMPUS_CLUB_DB` to use another database path.
- `university_identities` holds the simulated identities and password hashes;
  `app_users` holds their application IDs and account status.
- Startup adds missing demo accounts without resetting existing data.
- Passwords use salted PBKDF2-HMAC-SHA256 with 600,000 iterations, implemented
  using the JDK's cryptography API.
- `SessionStore` keeps random session identifiers, user IDs, and expiration times
  in server memory. A restart discards every session, so users must log in again.
- A session lasts one hour from login. The server checks expiry independently of
  the browser. Login replaces the current cookie; logout invalidates it server-side.
- Cookies use `HttpOnly`, `SameSite=Strict`, and `Path=/`. `Secure` is disabled
  for this local HTTP milestone and must be enabled when HTTPS is introduced.
- Login and logout reject foreign browser origins. Requests without an `Origin`
  header, such as the curl examples, are accepted. Responses containing identity
  information use `Cache-Control: no-store`.

This is a local demonstration with known sample credentials. Public deployment
and its remaining protections, including login rate limiting, are outside this local milestone.
Database files, initial administrator credentials, and `*.cookies` are excluded from Git.

## Administrator setup and browser walkthrough

Create the single local administrator before first use:

```sh
./gradlew initAdmin
```

For this local course demo, initialization uses `admin / 123` and saves the credentials in
`data/admin-initial-password.txt`, readable and writable only by your macOS user.
Read that file locally to sign in at <http://127.0.0.1:8081/admin/>.
The database stores a password hash. Running initialization again never resets an
existing administrator or overwrites a credentials file. If `CAMPUS_CLUB_DB` is
set, the credentials file is created next to that database instead. Use the same
environment setting for initialization and server startup.

1. Sign in to the administrator page and select **New club**.
2. Enter a club name and optional description. Choose Alex Chen as the initial
   organiser and Morgan Wu as the initial reviewer, then select **Create club**.
3. Open the student page on port 8080 and sign in as `STUDENT / s1` using the
   demonstration password above. Open the top-right account menu and select **My clubs** to see the club with an **Organiser** badge.
4. Select **Open club** to enter its activity management workspace.
5. In the administrator page, select **Manage** to assign or remove roles, or to
   deactivate/reactivate the club. Open student pages automatically update their lists.
   The server checks current permissions on every request, including stale buttons.
6. Use **Sign out** to revoke the session. Restarting the server also requires a
   new login, while clubs, accounts, roles, and audit records remain in SQLite.

An empty club list is expected in a new database. Automated tests use separate
temporary databases. Use the M3 walkthrough below to publish an activity, then the
M4 walkthrough to register for it.

## Student and teacher navigation

Student and teacher accounts share three main entries and an account menu:

- **Discover** shows approved activities with an upcoming registration deadline. Type a full title or parts of it in order to find an activity. Each card shows the local start time and the number registered out of capacity. Expand **View full details** for the registration window and participation requirements. Select **Register** to book a place. Once booked, the card shows **Registered**.
- **Announcements** lists posts from active clubs, newest first.
- **My activities** lists current bookings and keeps cancelled and superseded bookings in a separate history. On an upcoming booking, use **Set reminder** to choose a local time. Before the registration deadline, withdrawal releases the place.
- **Account menu → My clubs** opens the organiser workspace or assigned review queue and review history. An organiser can use **Publish announcement** for their club.
- **My profile** shows identity and current club roles. Unread updates appear on the dashboard. Acknowledging one keeps it in that user's notice history.

Both sign-in pages have a password visibility toggle and inline error messages.
The ordinary sign-in page provides Student/Teacher switches. The account menu closes
on outside click, Escape, or focus leaving it; Escape returns focus to its trigger.
Time ordering is checked in the form and on the server. A draft can be incomplete. Publishing a new activity requires all fields and a future registration deadline. An edit can retain the original deadline after registration closes if the activity has yet to start.

## Try the M3 activity workflow

Use a club with Alex Chen (`s1`) assigned as organiser and Morgan Wu (`t1`)
as reviewer. This is only an example: a teacher can organise and a student can review
when assigned those roles. All three demonstration accounts use the passwords listed above.

1. Sign in as Student `s1`, open **My clubs → Open club**, and choose **New activity**.
2. Complete the activity fields. For each schedule entry, select a date, hour (00–23),
   and minute (00–59), then **Save draft**. Dates must follow: registration opens < registration closes < activity starts < activity ends.
   Use future dates so the registration deadline has not passed.
3. The form stays open and confirms that the draft is saved but invisible to reviewers.
   Choose **Save and submit for review** to save the latest changes and submit them.
   Alternatively, close the form and choose **Submit for review** on the draft card.
   A successful submission shows **Pending review** and locks the version.
4. Sign out and sign in as Teacher `t1`. Open **My clubs → Open club → Review activity**.
5. Choose **Request changes**, enter a comment, and confirm the decision.
6. Return as `s1`. Open **My clubs → Open club → Revise activity**, edit the new draft, save,
   and submit again. **View history** retains the first version and reviewer feedback.
7. Return as `t1` and choose **Approve and publish** for the second version.
8. Sign in as Student `s2`. The **Discover** page now shows the approved activity; **View full details** expands all its details,
   without internal review comments. Activities whose registration deadline has passed
   are omitted from this browsing list.

**Reject** and **Request changes** require a reason. Organisers can propose changes to a published activity before it starts. The old version stays available during review. Approval keeps existing places when the new capacity can fit all current bookings. If it cannot, a future opening is required and a new registration round begins. Stale saves, duplicate submissions and competing reviews return `409`. Dates are displayed in the browser's local timezone.

Organisers can use **Delete draft** on a saved draft. Deleting a proposed edit keeps the published version available. Use **Delete activity** to remove a published activity from the lists. The Mac administrator can open **All clubs → Manage** to see a club's people and activities, or use **Activity overview** on the dashboard. Deleting an upcoming or ongoing public activity closes registration, notifies booked students and keeps their bookings in history. Review decisions remain available in review history.

See [M3 workflow and API contract](docs/M3_Activity_Workflow.md) for payloads, state
transitions, validation limits, and verification evidence.

## Club and administrator API

All ordinary endpoints below require a student or teacher session.

| Endpoint on port 8080 | Purpose |
| --- | --- |
| `GET /api/v1/clubs` | List active clubs |
| `GET /api/v1/users/me/roles` | List own roles in active clubs |
| `GET /api/v1/activities/{activityId}` | Published activity details. A cancelled public link returns `410` with the reason |
| `POST /api/v1/activities/{activityId}/edits` | Create a draft based on the current published version |
| `POST /api/v1/activities/{activityId}/cancel` | Confirm the published `versionId` and `title` and provide a `reason` |
| `DELETE /api/v1/activities/{activityId}/draft` | Discard the current draft using its `versionId` and `revision` |
| `DELETE /api/v1/activities/{activityId}` | Remove a published activity using the latest `versionId`, `revision` and a `reason` |
| `GET /api/v1/activities/{activityId}/participants` | Organiser-only current list and capacity |
| `GET /api/v1/reviews/pending`, `GET /api/v1/reviews/history` | Pending submissions and recorded decisions in the reviewer's assigned active clubs |
| `GET /api/v1/notifications/me` | Own unread notifications. Add `?history=true` to include acknowledged items |
| `POST /api/v1/notifications/{id}/acknowledge` | Confirm an update for the signed-in user |
| `GET /api/v1/clubs/{clubId}/management` | Return club and own roles; `403` without a role in this active club |

Only the independent port 8081 serves administrator routes. Protected endpoints
require an administrator session; ordinary user cookies never authorize them.

| Endpoint on port 8081 | Purpose / successful status |
| --- | --- |
| `POST /admin/api/auth/login` | JSON `username`, `password`; `200` and admin cookie |
| `GET /admin/api/auth/me` | Current administrator; `200` |
| `POST /admin/api/auth/logout` | Revoke session; `204`, also when already logged out |
| `GET /admin/api/users` | Demo users and status |
| `GET /admin/api/accounts` | Account directory with roles, clubs and access status |
| `GET /admin/api/activities` | Activities available for management, with club and workflow status |
| `DELETE /admin/api/activities/{activityId}` | Remove an activity using the latest `versionId`, `revision` and a `reason`. Records the action in the audit log and returns `204` |
| `PATCH /admin/api/users/{userId}/status` | Confirm `campusNumber`, `expectedStatus`, new `status` and `reason`. Revokes existing sessions |
| `GET /admin/api/clubs` | All clubs including inactive clubs; `200` |
| `POST /admin/api/clubs` | JSON `name`, `description` (optional), `organiserId`, `reviewerId`; `201` |
| `GET /admin/api/clubs/{clubId}/roles` | Club assignments; `200` |
| `POST /admin/api/clubs/{clubId}/roles` | JSON `userId`, `role` (`ORGANISER` or `REVIEWER`) and `reason`. Returns `201` |
| `DELETE /admin/api/clubs/{clubId}/roles/{userId}/{role}` | JSON `reason`. Revokes the assignment and returns `204` |
| `PATCH /admin/api/clubs/{clubId}/status` | JSON `status` (`ACTIVE` or `INACTIVE`); `200` |
| `GET /admin/api/audit-logs` | Latest 100 administrator audit entries; `200` |

Club names contain 1–100 characters after trimming and descriptions at most 2,000.
SQLite's `NOCASE` uniqueness rejects duplicate ASCII names regardless of case.
Both students and teachers may be organisers or reviewers, provided their account
is active and an administrator assigns the role. People may have assignments in several clubs. Missing records return `404`, invalid inputs
`400`, duplicate names or roles and inactive targets `409`, and missing/expired
sessions `401`. Body-bearing endpoints require JSON (`415` otherwise).

Club creation and initial roles commit together. Changes and their audit records
also share a transaction, so a failure leaves no partial update. Revocation and
club deactivation take effect on the next protected request, without a new login.
Deactivating a club cancels its future published activities, closes their bookings and invalidates pending submissions. Started activities retain their booking records. Reactivation restores access to the club and its history. Cancelled activities stay cancelled.

Administrator cookies use a separate name, `campus_admin_session`, and `Path=/admin`.
Cookies are not isolated by port, so administrator writes also check the exact
local origin on port 8081. A request to an admin path on port 8080 returns `404`.
The administrator login is never available through ordinary student/teacher auth.

## Try registration

1. Sign in as a Student and open **Discover**.
2. Choose an activity with an open registration window and select **Register**.
3. The card changes to **Registered**, and the place count updates.
4. Open **My activities** to see the registration, then use **Withdraw** before the
   deadline to release the place. You can register again while places remain.
5. Refresh or sign in again: current registrations are loaded from SQLite.

Teacher identities can browse activities and use assigned club roles but cannot
register as students. Repeated registration requests return the existing active
registration; they never consume another place. SQLite serializes the capacity
check and insert so competing requests cannot exceed capacity. Time checks use the
server clock: opening is inclusive, and the deadline is exclusive for both signup
and withdrawal. An organiser role does not prevent a Student from signing up.

| Endpoint on port 8080 | Result |
| --- | --- |
| `GET /api/v1/registrations/availability` | Published activity counts, window states, and own available actions |
| `GET /api/v1/registrations/me` | Own current, cancelled and superseded bookings in date order. Teachers receive an empty list |
| `PUT /api/v1/registrations/{registrationId}/reminder` | Set or replace the signed-in student's reminder with `{"remindAt":"…"}`. Set `remindAt` to `null` to remove it |
| `POST /api/v1/activities/{activityId}/registrations` | `201` for a new registration, `200` for an existing active registration |
| `POST /api/v1/registrations/{registrationId}/withdraw` | `204`; only the owning student can withdraw |

New signup and withdrawal reject foreign origins. Unauthenticated access returns
`401`, teacher write attempts return `403`, and a closed/not-yet-open window or a
full activity returns `409`. Registration history is retained rather than deleted.
The ordinary dashboard checks activities, booking counts, pending reviews and notices every 10 seconds while visible and checks again when you return to it. The administrator's club activity list and Activity overview update on the same schedule. In-progress actions and open dialogs take priority. Manual data refresh remains available.
The original [M4 registration contract](docs/M4_Registration.md) describes booking and withdrawal. The [LAN acceptance record](docs/LAN_Acceptance.md) covers later edits, cancellations and rounds.

## Club announcements and reminders

The announcement feed is available to signed-in students and teachers, including those who have no bookings. Current organisers of active clubs can publish and delete announcements for those clubs. The Mac administrator can delete any club announcement from **Club announcements**. Administrator deletions appear in the audit log.

Each upcoming booking can have one reminder. The chosen time is stored in SQLite. When it falls due, the server creates an in-app update with the latest approved start time and venue, and the open dashboard checks for new updates periodically. Withdrawal, cancellation and a superseded booking clear the pending reminder. Moving the activity earlier removes a reminder that would fall on or after the new start. After downtime, the server delivers overdue reminders for activities that are still upcoming.

## Email delivery

Important changes create personal in-app notices. To also deliver email, set `CAMPUS_CLUB_MAIL_TO` to a comma-separated mapping of campus numbers to consenting recipients (for example `s2=student@example.test`). Set `CAMPUS_CLUB_SMTP_HOST`, `CAMPUS_CLUB_SMTP_PORT` (default `587`) and `CAMPUS_CLUB_MAIL_FROM` before starting the app. Set `CAMPUS_CLUB_SMTP_USER` and `CAMPUS_CLUB_SMTP_PASSWORD` when the server requires login.

Mail for mapped recipients is queued in SQLite alongside the notice. A background sender retries after delivery failures and resumes after a restart. External SMTP connections require STARTTLS. The LAN acceptance run delivered to a temporary SMTP inbox on the Mac.

## Web interface and assets

- `src/main/resources/web/index.html`: student/teacher login, clubs, published activities, draft and review forms.
- `src/main/resources/web/admin.html`: administrator login, clubs and role management.
- `src/main/resources/web/assets/style.css`: shared black, white, and gray responsive layout.
- `src/main/resources/web/assets/experience.css`: sign-in layout, account menu, and activity cards.
- `src/main/resources/web/assets/login-desktop.png` and `login-mobile.png`: user-supplied full-screen sign-in photos; the portrait image is selected at widths of 760px or less.
- `src/main/resources/web/assets/common.js`: HTTP requests, safe text rendering, dismissible notifications, confirmation dialog.
- `src/main/resources/web/assets/student.js` and `admin.js`: login and club page interactions.
- `src/main/resources/web/assets/activities.js`: activity forms, review decisions, history, and activity lists.
- `src/main/kotlin/com/campusclub/web/WebRoutes.kt`: explicit HTML entry routes and static assets.

The browser sends same-origin JSON requests; Ktor checks the session and permissions,
then reads or updates SQLite and returns JSON. JavaScript updates the visible page.
Business data is not stored in localStorage or a browser database. A refresh retrieves
current server data; `HttpOnly` session cookies are sent by the browser automatically.

The university emblem is an unchanged PNG downloaded from the
[SWJTU Publicity Department emblem page](https://xcb.swjtu.edu.cn/newdDetails.jsp?urltype=news.NewsContentUrl&wbnewsid=2279&wbtreeid=1733)
([original image](https://xcb.swjtu.edu.cn/__local/8/71/9F/C1EB1DC15BB238A2E88FCFEE4DC_EC3ED835_12E57.png)),
retrieved on 2026-10-27. The page header uses the original emblem and bilingual university wordmark from the
[official SWJTU website](https://swjtu.edu.cn/images/logo.png), retrieved on 2026-11-09.
The emblem belongs to Southwest Jiaotong University. This is a course demonstration,
not an official university service. The sign-in pages contain no demonstration shortcuts or course-project messaging.
Global notifications dismiss after 4.5 seconds, pause on hover or keyboard focus,
and can be closed manually. Form errors remain next to the relevant fields.
No third-party font or icon framework is used.

## Test and build

```sh
./gradlew test
./gradlew build
```

The automated tests cover health, student/teacher/admin authentication, cookie
rotation and expiry, logout/replay, restart persistence, administrator initialization,
listener isolation, cross-origin protection, club-scoped permissions, role validation,
revocation, deactivation, transaction rollback, audit records, and static page serving.
M3 adds draft-to-publication and revision flows, field/date validation, stale edits,
concurrent reviewers and submitters, immutable history, publication rollback, and
M2 schema upgrade preservation. Tests use Ktor's
in-memory HTTP engine and temporary SQLite files, leaving `data/` untouched.
They do not require a separately running server or available ports 8080/8081.
`build` also runs tests and produces application archives.
To compile and test from a clean build directory, run `./gradlew clean build`.

The HTML test report is at `build/reports/tests/test/index.html`. The LAN suite also tests bookings made during a pending capacity cut, competing decisions, old links, scoped review history, cancellation, account restoration, mail retries and an upgrade of a populated M4 database.

The [LAN acceptance record](docs/LAN_Acceptance.md) describes the four-role Chrome run, including a 390px phone viewport, a cancelled activity link and local SMTP receipt.

## Read the code in IntelliJ IDEA

1. Open this directory as a project.
2. If it is already open as a plain project, right-click `build.gradle.kts` and
   choose **Link Gradle Project**, or use **Load Gradle Project** when prompted.
3. Use the Gradle Wrapper and JDK 21 for the Gradle JVM, then let Gradle sync.
4. Start with `src/main/kotlin/com/campusclub/Application.kt`. You can run its
   `main()` function using the editor's run button or use `./gradlew run`.
5. Read `auth/AuthRoutes.kt` for the HTTP flow, `data/AccountRepository.kt` for
   storage, and `auth/SessionStore.kt` for login state.
6. Read the tests under `src/test/kotlin` to see how each contract is checked.

M4 tests cover signup, withdrawal and rejoining, simultaneous duplicate requests,
the last available place, precise opening/closing boundaries, identity and ownership
checks, origin protection, and additive schema/persistence checks. Browser checks
also exercise a successful signup followed by a failed refresh, so a network error
cannot hide a confirmed registration or trigger an accidental repeated write.

## Project structure and request flow

- `settings.gradle.kts`: project name.
- `build.gradle.kts`: dependencies, JDK version, entry point, and test setup.
- `gradlew`, `gradlew.bat`, `gradle/wrapper/`: the pinned Gradle launcher.
- `src/main/kotlin/com/campusclub/Application.kt`: startup, JSON support, and health route.
- `src/main/kotlin/com/campusclub/auth/Account.kt`: request and response data types.
- `src/main/kotlin/com/campusclub/auth/AuthRoutes.kt`: login, current user, and logout.
- `src/main/kotlin/com/campusclub/auth/SessionStore.kt`: in-memory session lifecycle.
- `src/main/kotlin/com/campusclub/auth/PasswordHasher.kt`: password hashing and verification.
- `src/main/kotlin/com/campusclub/data/Database.kt`: additive schema initialization and SQLite transactions.
- `src/main/kotlin/com/campusclub/data/AccountRepository.kt`: demo accounts and identity queries.
- `src/main/kotlin/com/campusclub/data/ClubRepository.kt`: club and role rules, persistence, and audit writes.
- `src/main/kotlin/com/campusclub/data/AdminRepository.kt`: administrator lookup and audit reads.
- `src/main/kotlin/com/campusclub/admin/`: administrator initialization and protected HTTP routes.
- `src/main/kotlin/com/campusclub/clubs/`: club data types and ordinary user routes.
- `src/main/kotlin/com/campusclub/activities/`: activity payloads, validation, and ordinary HTTP routes.
- `src/main/kotlin/com/campusclub/data/ActivityRepository.kt`: activity versions, permissions, transitions, and atomic review decisions.
- `src/main/kotlin/com/campusclub/registrations/`: registration responses and authenticated HTTP routes.
- `src/main/kotlin/com/campusclub/data/RegistrationRepository.kt` checks booking windows, capacity, repeated registrations and withdrawals.
- `src/main/kotlin/com/campusclub/data/ActivityLifecycle.kt` handles approvals, rounds and cancellations in the same transaction as the affected registrations and notices.
- `src/main/kotlin/com/campusclub/data/CampusSchema.kt` upgrades existing databases and preserves their records.
- `src/main/kotlin/com/campusclub/notifications/` serves personal notices and delivers queued mail.
- `src/main/kotlin/com/campusclub/http/HttpSupport.kt`: JSON errors, origin checks, and cookies.
- `src/test/kotlin/`: endpoint, persistence, and password tests.
- `.gitignore`: excludes generated files, local IDE settings, and temporary files.

`./gradlew run` starts `main()`, which creates two Netty servers and loads
`module()` for ordinary users and `adminModule()` for administration. Both use the
same SQLite path, but register different routes and use independent session stores. The health request still follows this flow:

`browser/curl -> Netty -> Ktor routing -> GET /health -> respondText -> HTTP response`

For login, JSON is converted to `LoginRequest`. The route loads the account from
SQLite, checks the password hash, creates a session, and returns the profile and
cookie. Subsequent `/users/me` requests resolve that cookie to a user ID, then
load the current account status from SQLite.

For an activity action: browser form -> JSON request -> session/account check ->
club-role and version-state checks -> SQLite transaction -> JSON response -> page
refresh. Publishing updates the reviewed version and activity's public-version
reference in the same transaction; there is no partially published state.

The original [system design](Campus_Club_System_Design_V1.0.md) records the proposed architecture and wider deployment plan. The [LAN acceptance record](docs/LAN_Acceptance.md) tracks the implemented scope.

## Version control

The private remote is <https://github.com/HaochenLv/CampusClubApp>. Tags `v0.1.0` and `v0.2.0` preserve M0 and M1. Local commit `d28cf3a` preserves the working M2–M4 milestone before the LAN changes. Runtime data and credentials are excluded from Git.
