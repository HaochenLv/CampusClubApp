# M3 — Activity drafts, review, and publication

This page records the original milestone. See the [current LAN acceptance record](LAN_Acceptance.md) for later changes.

## Scope

This increment delivers one complete workflow: an organiser drafts and submits an
activity, an assigned reviews it, and a student browses the approved version.
The existing local listeners, sessions, account data, club roles, and monochrome web
interface remain in use. No dependencies were added for M3.

Not implemented: registrations, participant counts, editing an already published
activity, cancellation, notifications, public networking, or PWA installation.

## States and version history

- `DRAFT`: organisers of this club can edit it and submit it.
- `PENDING_REVIEW`: its content is immutable; an assigned reviewer can decide once.
- `CHANGES_REQUESTED`: feedback is required. An organiser can create the next draft,
  copying the previous content while retaining the reviewed version and its comment.
- `REJECTED`: feedback is required; this activity cannot be revised in M3.
- `APPROVED`: the version becomes visible through the published-activity endpoints.

Draft saves increment a `revision` counter. Saving or submitting requires both the
current `versionId` and `revision`, so a stale browser cannot overwrite a newer draft
or submit a version it has not seen. Creating a revision is permitted only after
changes were requested; repeated requests cannot create parallel drafts.

SQLite enforces at most one working draft/pending version per activity, and one
review decision per version. Write transactions reserve the writer before checking
permissions and state. The first reviewer to commit wins; a competing decision
returns `409`. The review record, version status, and published-version reference
commit or roll back together.

## API contract

All routes below are on `127.0.0.1:8080` under `/api/v1` and require a valid ordinary
user session. Mutations reject browser origins other than the ordinary listener.
Both student and teacher identities can receive either club role. The role must be
assigned for the specific club; identity alone grants no management access.
Administrator sessions do not grant organiser or reviewer access.

| Method and path | Permission | Success |
| --- | --- | --- |
| `GET /activities` | Any active signed-in user | `200`, list of published activities in active clubs |
| `GET /activities/{activityId}` | Any active signed-in user | `200`, published details; unpublished/inactive records return `404` |
| `POST /activities` | Organiser of the supplied club | `201`, workspace with initial draft |
| `GET /activities/managed` | Signed-in user | `200`, workspaces from clubs where the user is an organiser |
| `GET /activities/{activityId}/workspace` | Organiser of this club | `200`, all versions, newest first, including review comments |
| `PUT /activities/{activityId}/draft` | Organiser of this club | `200`, updated workspace |
| `POST /activities/{activityId}/submit` | Organiser of this club | `200`, workspace with pending version |
| `POST /activities/{activityId}/revisions` | Organiser of this club | `201`, next draft after changes requested; no body required |
| `GET /reviews/pending` | Signed-in user | `200`, pending versions from assigned reviewer clubs |
| `POST /reviews/{versionId}/decision` | Reviewer of this club | `200`, reviewed version |

Errors use the existing JSON `{"error":"..."}` format: `400` invalid payload/fields,
`401` invalid session/inactive account, `403` missing club permission/inactive club
or forbidden origin, `404` missing record, `409` stale or invalid state/expired dates,
and `415` a body-bearing request without JSON content type.

### Create

```json
{
  "clubId": 1,
  "details": {
    "title": "Campus Photo Walk",
    "description": "Explore campus with your camera.",
    "location": "North gate",
    "requirements": "Bring a camera or a phone.",
    "capacity": 30,
    "registrationOpensAt": "2030-01-02T09:00:00+08:00",
    "registrationClosesAt": "2030-01-03T18:00:00+08:00",
    "startsAt": "2030-01-04T14:00:00+08:00",
    "endsAt": "2030-01-04T16:00:00+08:00"
  }
}
```

Use an actual club ID and suitable future dates. This example does not seed an
activity. A workspace contains `id`, `clubId`, `clubName`, and `versions`. Each version
contains `id`, `versionNumber`, `revision`, `status`, `details`, `createdBy`,
`createdAt`, `submittedAt`, and an optional `review` record.

### Edit, submit, and review

- Edit body: `{"versionId":1,"revision":1,"details":{...}}`, where `details` has the
  same fields as creation. The club and activity IDs cannot be changed by an edit.
- Submit body: `{"versionId":1,"revision":2}` using the latest values returned by
  saving the draft. Submitting never implicitly saves unsaved form content.
- Review body: `{"decision":"REQUEST_CHANGES","comment":"Clarify the location."}`.
  Decisions are `APPROVE`, `REQUEST_CHANGES`, or `REJECT`. Approval may omit a comment.
- Revision creation copies an existing returned version into a new draft. Its ID
  and revision must be read from the response rather than reused from the old version.

Public responses contain only activity ID, club ID/name, approved version ID, and
approved details. They do not contain review comments, draft content, or reviewer IDs.

## Validation and current limits

- Title: 1–120 characters; description: 1–5,000; location: 1–200, after trimming.
- Optional participation requirements and review comments: at most 2,000 characters.
- Capacity: an integer from 1 to 10,000. This is a planned limit, not a registration count.
- All four dates are required with a timezone offset, and are stored as UTC instants.
- Registration opens < registration closes < activity starts < activity ends.
- Drafts may retain old dates, but both submission and approval require a registration
  closing time strictly after the server's current time. A reviewer can return an
  expired submission for changes so its dates can be corrected.
- The form uses the browser's local timezone, shown above separate date, hour, and
  minute controls. Hours use a 24-hour clock and minutes allow the full 00–59 range.
- **Save draft** keeps the form open with a saved confirmation. Drafts are absent
  from the review queue. **Save and submit for review** saves the latest fields,
  then submits the returned version ID and revision. A successful submission closes
  the form and shows Pending review. If submission fails after saving, the form
  retains that draft and revision so correction and retry do not create another activity.
- Required fields and date ordering errors are shown in the form. Both save buttons
  are disabled during a save/submit operation to prevent overlapping writes.
- Club-role and account checks use current server records, including inside write
  transactions. Revocation and suspension affect existing sessions immediately.
- Inactive clubs block authoring/review and hide published activities. During M3,
  reactivation restores access to existing records. Permanent cancellation and
  invalidation on deactivation belong to M5, as do revisions of published activities.
- Lists are unpaginated for this small local demonstration. Existing local-only
  authentication limitations still apply; this is not a public deployment increment.

## Files and responsibilities

- `activities/Activity.kt`: data exchanged by the API and field/time validation.
- `activities/ActivityRoutes.kt`: HTTP endpoints, session checks, and JSON responses.
- `data/ActivityRepository.kt`: persistence, club permissions, transitions, and review transactions.
- `data/Database.kt`: additive `activities`, `activity_versions`, and `review_decisions` tables.
- `web/index.html`, `web/assets/activities.js`, `web/assets/style.css`: activity views and forms.
- `activities/ActivityWorkflowTest.kt` under test sources: HTTP, persistence, validation,
  authorization, concurrency, history, and rollback checks.

## Verification

Run `./gradlew build` for compilation and all 41 automated tests, including the 26
M0–M2 checks. Tests use temporary SQLite files and Ktor's test engine. The new cases
cover the full approval flow, returned-for-changes revisions, immutable history,
stale edits, duplicate submissions, per-club restrictions, revoked access, date
validation at submission and approval, simultaneous reviewers, publication rollback,
restart persistence, preserving existing M2 records during schema initialization,
and a teacher-organiser/student-reviewer workflow with draft visibility checks.

Browser acceptance uses a separate temporary database. It verifies creating and
editing a draft, submitting it, hiding pending content from another student,
requesting changes with feedback, creating and correcting version 2, approving it,
and showing only the revised published content to the other student. It also checks
history, validation errors, and the new forms/details at a 390px viewport width.
The width check simulates a mobile display on the desktop; no physical phone access
is enabled. Test clubs and activities are not written into the project's database.

### M3 usability fixes verified

- Administrator club creation offers both students and teachers for either role.
- A teacher creates a draft, changes its start time from 14:35 to 14:42, and submits it.
  An assigned student reviewer sees the submitted time and approves publication.
- Saving alone keeps the review queue empty. The form remains open with a saved
  confirmation and both actions visible; incomplete time fields show an error.
- A submission with expired dates saves a draft and reports the rejected submission.
  Correcting the dates and retrying submits the same activity ID, without a duplicate.
- At a 390px viewport, the form has no horizontal overflow, and the saved confirmation
  and submit button remain visible together. This is desktop browser emulation.

### Navigation and feedback refinement

All student and teacher accounts share Activity list, My clubs, My activities, and
My identity. Club workspaces are entered through My clubs and show only activities
for that club and actions allowed by its assigned roles. My activities is a clearly
labelled registration placeholder until M4; it contains no organiser work.

The browsing list shows full approved details and omits activities whose registration
deadline has passed. This display filter is not an authorization rule; the server
continues to validate permissions and time independently. Incorrect credentials are
reported beside the login form's password field for ordinary and admin accounts.

The navigation refinement was checked in a separate local preview using two clubs:
club-specific activity lists, ordinary-account empty states, complete approved
activity details, hidden past registration windows, and the full submit/approve
flow. Wrong passwords show inline messages on both login pages. The final local
server also passed sign-in checks for s1, s2, t1, and admin with password 123.
At a 390px browser viewport, identity and activity pages have no horizontal overflow,
and the login error stays visible beside the password field. Existing project
records were backed up before the requested credential change and preserved.

### Account menu and sign-in layout

Discover and My activities are the primary navigation. My profile and My clubs are
inside the account menu at the top right, along with Refresh data and Sign out.
Activity entries emphasize the date, title, club, location, and capacity; expanding
View full details reveals the complete approved content. No registration behavior
or permission rules change in this presentation update.

The student/teacher sign-in page uses an explicit identity switch, password visibility
control, inline errors, and optional demo-account shortcuts. Shortcuts only fill the
form; the user still chooses Sign in. The administrator page shares the same visual
layout and password control.

Layout references: [Luma Discover](https://luma.com/discover),
[Luma sign-in](https://luma.com/signin), and the account-navigation guidance in
[CIBSE's Eventbrite guide](https://www.cibse.org/media/vlvhkhw2/creating-an-event-in-eventbrite.pdf).
The implementation retains the project's local password authentication and monochrome
SWJTU branding, without adding third-party login or hosted services.

The desktop sign-in panel uses the project owner's supplied photograph as a local
background asset, with a CSS gradient to keep the text readable. The photo is hidden
on small screens so the sign-in form remains immediately accessible.

Browser checks covered desktop and 390px layouts, account-menu navigation and
dismissal, profile and empty registration views, expanded activity details,
organiser and reviewer club entry points, demo-account selection, password
visibility, and inline sign-in errors. These checks used an isolated preview
database; existing project activity records were not changed.
