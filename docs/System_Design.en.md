# Campus Club system design

**English** · [简体中文](System_Design.md)

Group 15

Campus Club supports activity submission, review, publication, registration and follow-up notifications. Students and teachers sign in with demo university accounts. Organiser and reviewer permissions are assigned per club.

## System architecture

```mermaid
flowchart TB
    Student["Student"] --> UserPage["User site<br/>Discover, My activities, My clubs"]
    Organiser["Organiser"] --> UserPage
    Reviewer["Reviewer"] --> UserPage
    Admin["Administrator"] --> AdminPage["Admin site<br/>Club management"]
    UserPage --> PublicRoutes["User-facing Ktor routes<br/>Accounts, activities, reviews, registrations, announcements"]
    AdminPage --> AdminRoutes["Admin Ktor routes<br/>Clubs, accounts, activities, audit logs"]
    PublicRoutes --> Repositories["Kotlin repositories<br/>Permission checks, business rules and transactions"]
    AdminRoutes --> Repositories
    Reminders["Background reminder task"] --> Repositories
    Repositories --> Database[("SQLite<br/>campus_club.db")]
```

The user site and admin site maintain separate sessions. The background task checks for due reminders and delivers them as in-app notifications.

## Pages and permissions

| Role | Pages | Main actions |
| --- | --- | --- |
| Student | **Discover**, **My activities** | Search by activity title, view details, register, withdraw, check registration history and set reminders |
| Organiser | **My clubs → Open club** | Save or remove drafts, submit activities for review, view participant lists, propose edits, cancel or remove published activities |
| Reviewer | **My clubs → Pending reviews** | Compare versions, approve publication, return submissions for changes or reject them, and view review history |
| Administrator | **All clubs → Manage**, **Activity overview** | Create or deactivate clubs, manage club roles and accounts, remove activities and announcements, and view audit logs |

All signed-in users can read announcements. Organisers can publish or remove announcements for their clubs. Administrators can remove announcements from any club.

## Code structure

| Layer | Location | Responsibility |
| --- | --- | --- |
| Browser interface | [`src/main/resources/web/`](../src/main/resources/web/) | HTML, CSS and JavaScript render forms and lists, send requests and display results |
| Routes and sessions | [`Application.kt`](../src/main/kotlin/com/campusclub/Application.kt), `auth/`, `admin/` and feature routes | Separate sessions for the user and admin sites. Protected routes check authentication and permissions |
| Business logic and storage | [`data/`](../src/main/kotlin/com/campusclub/data/) | Validate activities, save review decisions, calculate available places, and manage registrations and the SQLite schema |
| Notifications | [`notifications/`](../src/main/kotlin/com/campusclub/notifications/) | Handle personal notifications, acknowledgements and reminders |

## Activity lifecycle

1. An organiser enters the activity description, venue, participation requirements, capacity and schedule. They can save a draft. On submission, the server validates required fields and checks the order of the dates and times.
2. A reviewer opens the submitted version in the review queue. Returning or rejecting a submission requires a reason. When a submission is returned, the organiser can prepare and submit a new version while the review feedback remains available.
3. Approval records the review decision and updates the published version in one transaction. A student finds the activity in **Discover** and registers. The server checks the registration window, capacity and duplicate registrations within one database transaction.
4. To edit a published activity, the organiser submits a new version. Students keep seeing the published version during review. Approval preserves the existing registrations if the new capacity can accommodate them. If it cannot, a new round can open at a future registration start time, with earlier registrations retained in the history.
5. Cancelling an activity closes registration and notifies registered students. Removing an activity takes it out of management lists and preserves its registration and review records.

A registered student can set an in-app reminder. When it is due, the system uses the latest approved time and venue in the notification. Withdrawing, cancelling the activity or closing an old registration round clears the associated reminders.

## Database ER diagrams

### Activities, reviews and registrations

```mermaid
erDiagram
    CLUBS ||--o{ ACTIVITIES : "organises"
    ACTIVITIES ||--o{ ACTIVITY_VERSIONS : "has versions"
    ACTIVITY_VERSIONS ||--o| REVIEW_DECISIONS : "receives a decision"
    APP_USERS ||--o{ REVIEW_DECISIONS : "records"
    ACTIVITIES ||--o{ REGISTRATION_ROUNDS : "has rounds"
    REGISTRATION_ROUNDS ||--o{ REGISTRATIONS : "contains"
    APP_USERS ||--o{ REGISTRATIONS : "makes"
    REGISTRATIONS ||--o| ACTIVITY_REMINDERS : "has a reminder"
```

### Accounts, announcements and audit logs

```mermaid
erDiagram
    UNIVERSITY_IDENTITIES ||--o| APP_USERS : "links to an account"
    APP_USERS ||--o{ CLUB_ROLES : "holds"
    CLUBS ||--o{ CLUB_ROLES : "grants"
    CLUBS ||--o{ CLUB_ANNOUNCEMENTS : "has announcements"
    APP_USERS ||--o{ CLUB_ANNOUNCEMENTS : "writes"
    ACTIVITIES ||--o{ NOTIFICATIONS : "has notifications"
    APP_USERS ||--o{ NOTIFICATIONS : "receives"
    NOTIFICATIONS ||--o| EMAIL_OUTBOX : "has an email delivery record"
    ADMIN_CREDENTIALS ||--o{ AUDIT_LOGS : "identifies the administrator"
```

| Data | Constraint |
| --- | --- |
| Club permissions | `club_roles` identifies an assignment by club, user and role |
| Published activities | `activities.published_version_id` points to the currently published version. Each activity version can have at most one review decision |
| Registration rounds and history | Each round is identified by activity ID and round number in `registration_rounds`. Registrations reference their round. A student can have at most one active registration per activity |
| Activity reminders | `activity_reminders` stores each reminder's due time against its registration. The reminder is cleared when the registration stops being active |

## Verification

Run `./gradlew test` to check authentication, permissions, activity review, concurrent registration, notifications and data persistence. The relevant lists check for updates every 10 seconds while open and check again when the browser tab regains focus. [Acceptance record and four-role walkthrough](LAN_Acceptance.md)
