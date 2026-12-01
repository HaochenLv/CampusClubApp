# Group 15 project work log

**English** · [简体中文](Work_Log.md)

Campus Club · Software Engineering mini project

Haochen Lv, Sicheng Huang, Han Luo and Yusong Chen attended all six discussions listed below. The team worked to a weekly rhythm of two discussions and two rounds of follow-up work. [Team responsibilities](../README.md#group-15-team-responsibilities)

The team confirmed the meeting dates. The discussion summaries draw on the work completed afterwards, the code commits and the test results. Commit dates are taken from Git.

## Team discussions and follow-up

| Meeting date | Discussion and follow-up work | Related Git commit date and records |
| --- | --- | --- |
| **2026-10-25** | Establish a project the team could run, sign in to and use to reproduce issues. The follow-up added the Gradle and Ktor setup, a health check, demo accounts in SQLite, and tests for sign-in, sign-out and session expiry. | 2026-10-27 · [Server setup](https://github.com/HaochenLv/CampusClubApp/commit/dfe8a5c), [Demo account sign-in](https://github.com/HaochenLv/CampusClubApp/commit/e670b75) |
| **2026-11-03** | Work out how permissions would be assigned within each club. The follow-up let administrators create clubs and assign roles, organisers save drafts and submit them, and reviewers open their pending queue. | 2026-11-16 · [Clubs, permissions and review](https://github.com/HaochenLv/CampusClubApp/commit/d28cf3a) |
| **2026-11-09** | Connect review and publication to student registration, then handle changes after publication. The follow-up made activities visible on approval, added direct registration and a participant list, and kept the published version visible while edits were under review. Cancellation moved bookings into history and notified students. Tests covered repeat registration and concurrent requests for the last place. | 2026-11-16 · [Registration workflow](https://github.com/HaochenLv/CampusClubApp/commit/d28cf3a), [Activity changes and notices](https://github.com/HaochenLv/CampusClubApp/commit/27d5f23) |
| **2026-11-20** | Work through how announcements and reminders should work. The follow-up added an announcement area for signed-in users in response to review feedback. Organisers can manage their own club's announcements and administrators can remove announcements. Booked students can set in-app reminders in **My activities**. | 2026-12-01 · [Announcements and booking reminders](https://github.com/HaochenLv/CampusClubApp/commit/f671fe2) |
| **2026-11-26** | Give administrators a club-specific page for managing activities and reduce manual refreshes when using multiple accounts. The follow-up added the dedicated club page, activity removal and automatic updates for activity lists, booking counts and pending reviews. Browser checks confirmed that updates preserved search terms, expanded details and form input. | 2026-12-01 · [Activity management and live updates](https://github.com/HaochenLv/CampusClubApp/commit/f671fe2), [Acceptance record](LAN_Acceptance.md#测试结果) |
| **2026-12-01** | Confirm the completed project and prepare to demonstrate its design and features. The design material covers the system architecture and database ER diagram. The demonstration follows administrator role assignment, organiser submission, reviewer approval and student registration. The acceptance record documents 73 passing automated tests, a four-role Chrome walkthrough and successful iPhone and Android tests confirmed by the team. | 2026-12-01 · [Design diagrams and device results](https://github.com/HaochenLv/CampusClubApp/commit/225a541), [System design](System_Design.en.md), [Acceptance record](LAN_Acceptance.md) |

See the [development history](../CHANGELOG.md) for the code changes and test summary.
