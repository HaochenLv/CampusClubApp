# Campus Club

A campus club activity management system developed incrementally.

## Current milestone: M1

The application supports demonstration student and teacher accounts, login,
current-user lookup, and logout. It still listens only on `127.0.0.1:8080`.
Club roles, account-management APIs, activities, frontend pages, and deployment
are outside this milestone.

| Milestone | Scope | Version |
| --- | --- | --- |
| M0 | Ktor startup, health endpoint, Gradle Wrapper, test | `v0.1.0` |
| M1 | Simulated identity and login | `v0.2.0` |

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

Wait for the server to report `http://127.0.0.1:8080`. The command keeps running
while the server is available. Press `Ctrl+C` in that terminal to stop it.

Open <http://127.0.0.1:8080/health> in a browser on the same Mac, or use another
terminal:

```sh
curl -i http://127.0.0.1:8080/health
```

The response includes `HTTP/1.1 200 OK`, an `application/json` content type, and:

```json
{"status":"ok"}
```

`/` returns `404 Not Found`; there is no home page yet. Other devices cannot
connect to this local-only server.

## Demonstration accounts

These fictional accounts are initialized automatically on startup. Use only
these demonstration passwords; this application does not connect to campus login.

| Account type | Campus number | Name | Demo password |
| --- | --- | --- | --- |
| `STUDENT` | `S1001` | Alex Chen | `StudentDemo123!` |
| `STUDENT` | `S1002` | Jamie Lee | `StudentDemo456!` |
| `TEACHER` | `T2001` | Morgan Wu | `TeacherDemo123!` |

Account type describes identity, not a club role. Teacher identity alone does
not grant reviewer permissions.

## Try the login flow

Keep the server running and execute these commands from another terminal.
The cookie file contains a session identifier, not an account database.

```sh
# Without a session, this returns 401.
curl -i http://127.0.0.1:8080/api/v1/users/me

# Log in and save the cookie.
curl -i -c campus.cookies \
  -H 'Content-Type: application/json' \
  -d '{"accountType":"STUDENT","campusNumber":"S1001","password":"StudentDemo123!"}' \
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
{"id":1,"accountType":"STUDENT","campusNumber":"S1001","fullName":"Alex Chen","status":"ACTIVE"}
```

IDs are assigned by the database. Responses never contain passwords or hashes.

| Endpoint | Successful response | Expected failures |
| --- | --- | --- |
| `GET /health` | `200`, `{"status":"ok"}` | — |
| `POST /api/v1/auth/login` | `200`, profile and session cookie | `400` invalid input; `401` invalid credentials; `403` suspended account or foreign origin; `415` non-JSON body |
| `GET /api/v1/users/me` | `200`, own profile | `401` missing, invalid, expired, revoked session, or inactive account |
| `POST /api/v1/auth/logout` | `204`, empty body, including when already logged out | `403` foreign origin |

Errors use a JSON body, for example `{"error":"Invalid credentials."}`.
The account type and campus number are case-sensitive. Passwords must contain
1–128 characters; account numbers must contain 1–32 uppercase letters or digits.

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
and its remaining protections, including login rate limiting, are outside M1.
Database files and `*.cookies` are excluded from Git.

## Test and build

```sh
./gradlew test
./gradlew build
```

`test` checks the health endpoint, login and logout, isolated user identities,
invalid requests and credentials, cookie rotation and revocation, expiry,
restart behavior, account persistence, and password hashing. Tests use Ktor's
in-memory HTTP engine and temporary SQLite files, leaving `data/` untouched.
They do not require a separately running server or an available port 8080.
`build` also runs tests and produces application archives.
To compile and test from a clean build directory, run `./gradlew clean build`.

The HTML test report is at `build/reports/tests/test/index.html`.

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

## Project structure and request flow

- `settings.gradle.kts`: project name.
- `build.gradle.kts`: dependencies, JDK version, entry point, and test setup.
- `gradlew`, `gradlew.bat`, `gradle/wrapper/`: the pinned Gradle launcher.
- `src/main/kotlin/com/campusclub/Application.kt`: startup, JSON support, and health route.
- `src/main/kotlin/com/campusclub/auth/Account.kt`: request and response data types.
- `src/main/kotlin/com/campusclub/auth/AuthRoutes.kt`: login, current user, and logout.
- `src/main/kotlin/com/campusclub/auth/SessionStore.kt`: in-memory session lifecycle.
- `src/main/kotlin/com/campusclub/auth/PasswordHasher.kt`: password hashing and verification.
- `src/main/kotlin/com/campusclub/data/AccountRepository.kt`: SQLite schema, demo data, and queries.
- `src/test/kotlin/`: endpoint, persistence, and password tests.
- `.gitignore`: excludes generated files, local IDE settings, and temporary files.

`./gradlew run` starts `main()`, which creates the Netty server and loads
`Application.module()`. The module initializes accounts, installs JSON conversion,
and registers the routes. The health request still follows this flow:

`browser/curl -> Netty -> Ktor routing -> GET /health -> respondText -> HTTP response`

For login, JSON is converted to `LoginRequest`. The route loads the account from
SQLite, checks the password hash, creates a session, and returns the profile and
cookie. Subsequent `/users/me` requests resolve that cookie to a user ID, then
load the current account status from SQLite.

The existing `Campus_Club_System_Design_V1.0.md` is a long-term design reference;
it includes future features that have not yet been implemented.

## Version control

The private remote is <https://github.com/HaochenLv/CampusClubApp>.
Review and test each milestone before committing it. Push reviewed commits and
create a version tag for each completed milestone. `v0.1.0` preserves M0.
Include all four Gradle Wrapper files, including the wrapper JAR, in version control.
