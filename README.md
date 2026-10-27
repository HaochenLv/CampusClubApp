# Campus Club

A campus club activity management system developed incrementally.

## Milestone 0

The current application is a minimal Ktor server with one endpoint:

- `GET /health` returns HTTP `200 OK` with `Content-Type: application/json`.
- The response body is `{"status":"ok"}`.
- The server listens only on `127.0.0.1:8080`.

This endpoint confirms that the server can handle an HTTP request. There is no
database, authentication, frontend, or deployment configuration in this milestone.

## Requirements

- JDK 21
- Internet access for the first build to download Gradle and dependencies

Versions are pinned to Kotlin 2.4.21, Ktor 3.6.0, and Gradle 9.6.1.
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

Only `/health` is registered; `/` returns `404 Not Found`. Other devices cannot
connect to this local-only server.

## Test and build

```sh
./gradlew test
./gradlew build
```

`test` checks the status code, JSON content type, and response body using Ktor's
in-memory test application. It does not require a separately running server or
an available port 8080. `build` also runs tests and produces application archives.
To compile and test from a clean build directory, run `./gradlew clean build`.

The HTML test report is at `build/reports/tests/test/index.html`.

## Read the code in IntelliJ IDEA

1. Open this directory as a project.
2. If it is already open as a plain project, right-click `build.gradle.kts` and
   choose **Link Gradle Project**, or use **Load Gradle Project** when prompted.
3. Use the Gradle Wrapper and JDK 21 for the Gradle JVM, then let Gradle sync.
4. Start with `src/main/kotlin/com/campusclub/Application.kt`. You can run its
   `main()` function using the editor's run button or use `./gradlew run`.
5. Read `src/test/kotlin/com/campusclub/ApplicationTest.kt` to see how the endpoint
   contract is checked.

## Project structure and request flow

- `settings.gradle.kts`: project name.
- `build.gradle.kts`: dependencies, JDK version, entry point, and test setup.
- `gradlew`, `gradlew.bat`, `gradle/wrapper/`: the pinned Gradle launcher.
- `src/main/kotlin/com/campusclub/Application.kt`: server startup and routing.
- `src/test/kotlin/com/campusclub/ApplicationTest.kt`: the health endpoint test.
- `.gitignore`: excludes generated files, local IDE settings, and temporary files.

`./gradlew run` starts `main()`, which creates the Netty server and loads
`Application.module()`. The module registers the route. For each request:

`browser/curl -> Netty -> Ktor routing -> GET /health -> respondText -> HTTP response`

`respondText` sends a fixed JSON string with an explicit content type and status.
No serialization plugin is needed for this constant response.

The existing `Campus_Club_System_Design_V1.0.md` is a long-term design reference;
it does not describe features already implemented by M0.

## Version control

Use Git locally to review and commit each completed milestone. A GitHub remote is
optional for local development and can be connected after creating an empty
repository. Include all four Gradle Wrapper files, including the wrapper JAR,
in version control.
