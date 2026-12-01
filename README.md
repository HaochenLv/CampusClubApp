# Campus Club

**English** · [简体中文](README.zh-CN.md)

Campus Club is Group 15's Software Engineering mini project. It is a web app for publishing campus club activities, reviewing submissions and managing student registrations.

## What the app does

| Role | What they can do |
| --- | --- |
| Student | Search published activities by title, view details, register from the activity card, withdraw before registration closes and set a reminder. **My activities** shows current bookings and booking history. |
| Organiser | Save or remove drafts, submit an activity for review, check the participant list, and propose changes to a published activity. Organisers can also cancel or remove activities and manage their club's announcements. |
| Reviewer | Open a club's review queue, compare versions, and approve, return for changes or reject a submission. Earlier decisions are available in **Review history**. |
| Administrator | Create clubs, assign roles and manage account access. **All clubs → Manage** opens an individual club page with its activities. The administrator can also moderate announcements and review recorded administrative actions. |

Organiser and reviewer permissions are assigned per club. A published activity stays visible while an edit is under review. Approval updates the published version and preserves existing places when the new capacity allows it. Cancellation closes registration and notifies booked students. Signed-in users can read announcements without a booking. Activity lists, booking counts and pending reviews refresh in the background on an open page.

## Group 15 team responsibilities

| Member | Main responsibilities | Coordination and documentation |
| --- | --- | --- |
| **Haochen Lv** | Sign-in, sessions, activity validation, submission and review | Project coordination, repository management and meeting notes |
| **Sicheng Huang** | SQLite storage, registration and withdrawal rules, capacity and deadline checks, and reminder data | Data model, duplicate registration checks and restart persistence |
| **Han Luo** | Student activity browsing, title search, details, direct registration and **My activities** | Shared interface conventions and local image assets |
| **Yusong Chen** | Organiser interface for drafts, submissions, changes, cancellations and participant lists | Cross-testing, test evidence, Wiki content and demo notes |

Haochen and Yusong cover the draft-to-publication flow together. Sicheng and Han cover registration, booking history and reminders from the interface through to SQLite.

## Run the app

Install **JDK 21**. The Gradle Wrapper downloads the build dependencies on first use. From the project directory run:

```sh
./gradlew initAdmin
./gradlew run
```

| Entry | Address |
| --- | --- |
| Student, organiser and reviewer | [127.0.0.1:8080](http://127.0.0.1:8080/) |
| Administrator | [127.0.0.1:8081/admin/](http://127.0.0.1:8081/admin/) |

If using the Mac desktop test copy, double-click **启动 Campus Club.command**. Keep the terminal window open while the app is running.

The app uses simulated campus identities and direct browser registration.

## Try the workflow

All four demo accounts use the password `123`.

| Sign-in type | Account | Suggested use |
| --- | --- | --- |
| Administrator | `admin` | Create a club and assign its initial organiser and reviewer |
| Student | `s1` | Work as the club's organiser once assigned |
| Teacher | `t1` | Review the club's submissions once assigned |
| Student | `s2` | Find an activity and register |

1. Sign in as `admin` and create a club. Assign `s1` as organiser and `t1` as reviewer.
2. In separate browser profiles, open the ordinary page as `s1`, `t1` and `s2`. In **My clubs**, let `s1` create and submit an activity. For an immediately bookable example, set registration to have opened already and close before the future activity starts.
3. Let `t1` approve the activity in **Pending reviews**. Let `s2` find it in **Discover**, register and open **My activities**. Verify the booking in the organiser's **Participant list**.
4. Repeat with a venue change or cancellation to see how the student's booking and updates change. The [acceptance record](docs/LAN_Acceptance.md) has the longer walkthrough.

## How it is built

- **Browser** – HTML, CSS and JavaScript in `src/main/resources/web/`. The browser sends JSON requests to Ktor.
- **Backend** – Kotlin and Ktor in `src/main/kotlin/com/campusclub/`. `Application.kt` starts the student and teacher site and the separate admin interface. Each has its own routes and session store.
- **Storage** – SQLite via JDBC. The repository classes in `data/` check permissions and write activity, review and registration changes in transactions. Data is stored in `data/campus_club.db`. Set `CAMPUS_CLUB_DB` to use another file for both setup and startup. Restarting the server keeps the database and requires a new sign-in.
- **Tests** – Ktor and JUnit tests in `src/test/kotlin/` use temporary databases.

## Tests and project records

Run `./gradlew test` and open `build/reports/tests/test/index.html`. Run `./gradlew build` to test and build the application.

The 73 automated tests and four-role browser walkthrough passed. The team also confirmed successful tests on iPhone and Android devices.

- [Group 15 work log (Chinese)](docs/Work_Log.md)
- [Development history and test summary](CHANGELOG.md)
- [Acceptance record and browser checks](docs/LAN_Acceptance.md)
- [System architecture and database ER diagram (Chinese)](docs/System_Design.md)

## Image credits

The university emblem and wordmark are stored with the web assets. They belong to Southwest Jiaotong University. See [SWJTU emblem](https://xcb.swjtu.edu.cn/newdDetails.jsp?urltype=news.NewsContentUrl&wbnewsid=2279&wbtreeid=1733) and [SWJTU wordmark](https://swjtu.edu.cn/images/logo.png).
