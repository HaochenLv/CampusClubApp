# Student registration

This page records the original milestone. See the [current LAN acceptance record](LAN_Acceptance.md) for later changes.

## User flow

Discover shows each approved activity's current participant count and registration
action. A student can register while the activity is open and places remain.
The card then shows Registered; My activities lists that student's current
registrations. Withdrawing before the deadline releases the place and removes the
activity from the current list. A later signup creates a new history record.

Discover and My activities keep their main titles without decorative subtitles.
The existing desktop and mobile sign-in appearance is independent of this flow.

## Rules

- Identity controls participation: an active Student may register, including a
  student who also holds a club organiser or reviewer role. Teachers may browse
  but cannot register or withdraw as students.
- New signup requires a published approved version and an active club.
- Opening is inclusive; closing is exclusive: opens <= server time < closes.
- A repeat request returns the existing effective registration without consuming
  another place. Existing membership is checked before rejecting a full activity.
- Capacity checking and insertion share one SQLite immediate transaction. A
  partial unique index also prevents two active rows for one student/activity.
- Only the owning student can withdraw. Active withdrawals stop at the deadline;
  repeat withdrawals of the owner's already-withdrawn record are harmless.
- Withdrawn records remain in the database. Current registrations remain readable
  after the deadline and across server restarts; session cookies require a new
  login after restart.
- Existing registrations for a deactivated club remain readable and can be
  withdrawn before the deadline. Deactivation prevents new registrations. Automatic
  activity cancellation and re-registration rounds belong to later activity-edit
  work, so this increment does not silently discard existing registrations.

## API

All routes require the ordinary user's session on port 8080. Write operations
check the local origin, and responses use the existing no-store policy.

| Method and path | Response |
| --- | --- |
| GET /api/v1/registrations/availability | Activity counts, remaining places, window state, own registration ID and available actions |
| GET /api/v1/registrations/me | Own current registration records with approved activity details; an empty array for teachers |
| POST /api/v1/activities/{activityId}/registrations | 201 for a new record; 200 for the existing active record |
| POST /api/v1/registrations/{registrationId}/withdraw | 204 on successful or repeated withdrawal by the owner |

No student identifier is accepted in a registration request: it always comes from
the authenticated session. Unauthenticated requests receive 401, teacher writes
receive 403, and another student's registration is not exposed for withdrawal.
Unavailable windows or full activities receive 409. The browser refreshes counts
and actions after writes and conflicts; lists also refresh when revisited.

## Responsibilities

- `RegistrationRoutes` resolves the session, checks origin, and maps HTTP actions.
- `RegistrationRepository` validates identity, activity, dates and capacity inside
  the same transaction that records signup or withdrawal.
- SQLite stores current and withdrawn records; the browser holds display state.
- `activities.js` loads availability and current registrations, renders card
  actions, and updates Discover and My activities from server results.

## Validation

Tests use temporary SQLite files and an injected clock for date boundaries.
Coverage includes the HTTP signup/withdraw/rejoin flow, duplicate requests,
concurrent competition for the last place, identity and ownership checks, origin
checks, unpublished/inactive activities, and persistence after repository restart.
Live browser checks use the existing approved activities; any registration made
for verification is withdrawn before finishing.
