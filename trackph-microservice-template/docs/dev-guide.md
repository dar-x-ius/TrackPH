# TrackPH Developer Guide

A reference for developers working on any microservice in this repo.

---

## What is TrackPH?

TrackPH is a modular platform for monitoring Philippine government project implementation. Each folder in this repo is an **independent Spring Boot microservice** — no shared parent POM. Each service runs on its own port and can be developed, tested, and deployed independently.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 3.x |
| Build | Maven |
| Database | MySQL 8 |
| ORM | Spring Data JPA / Hibernate |
| Migrations | Flyway |
| UI | Thymeleaf (server-side rendering) |
| Auth | Stateless JWT (`jjwt`) |
| API Docs | SpringDoc OpenAPI (Swagger UI at `/swagger-ui.html`) |
| Dev DB | H2 in-memory (activated by `dev` profile) |
| Maps | Leaflet + OpenStreetMap, geocoded via Nominatim (see "Maps & Geocoding") |

---

## Repo Layout

```
TrackPH/
├── trackph-microservice-template/        ← copy this folder to start a new service
│   ├── docs/                             ← you are here
│   └── src/main/resources/static/css/
│       └── theme.css                     ← canonical stylesheet; see "Theme & UI" below
├── milestone-service/                    ← Milestone & Timeline Monitoring
└── scripts/
    └── sync-theme.sh                     ← pushes theme.css/theme-toggle.js to every service
```

Each microservice folder is a complete, self-contained Maven project. This guide lives inside the template (not at the repo root) so the template folder is self-contained when handed off to another team on its own — see "Maintaining This Documentation" below. For the full, current layout (every service folder, what each one contains), see the root `README.md`'s own "Repo Layout" section — this copy is kept intentionally short, just enough to orient a reader of this guide.

---

## Eclipse Setup

No plugins needed — the project does **not** use Lombok, so write getters, setters, constructors and loggers by hand.

1. **File → Import → Existing Maven Projects**, one service at a time (not the repo root).
2. Select the project → **Maven → Update Project** (Alt+F5, tick *Force update*).
3. Run the `@SpringBootApplication` class with **Run As → Java Application** (JDK 21+ under Window → Preferences → Java → Installed JREs).
4. If you see `Unresolved compilation problem` at runtime, delete the service's `target/` folder and rebuild.

Not using Eclipse? `mvn spring-boot:run` in the service folder works too.

---

## Inter-Service Contract

- Services talk to each other via **REST only**.
- Every HTTP response **must** use the `ApiResponse<T>` wrapper:
  ```json
  { "status": "success", "message": "...", "data": { ... } }
  { "status": "error",   "message": "...", "data": null }
  ```
- **Never** return a raw JPA entity from a controller. Always map to a DTO first.

---

## Auth Model

- Stateless JWT. No sessions.
- Token is passed as `Authorization: Bearer <token>`.
- JWT payload contains `userId` (Long) and `role` (String).
- **Roles**: `ADMIN`, `AGENCY`, `REVIEWER`, `PUBLIC`. `REVIEWER` only exists to vote on proofs (see "Derived Status"), and an ADMIN grants it.
- Role-based access rules live **only** in `SecurityConfig.java`. Do not add `@PreAuthorize` annotations elsewhere — keep access control in one place.
- Public endpoints (no token required) are listed in the `permitAll` section of `SecurityConfig`.

---

## Audit Logging

- `AuditInterceptor` automatically logs every `POST`, `PUT`, and `DELETE` request.
- It extracts the user from the JWT, records the action, entity type, entity ID, and IP address in `audit_logs`.
- **Do NOT call `AuditLogService` from your controllers** — the interceptor already handles it.
- A service can attach a before/after diff to the row the interceptor is about to write, without becoming a second writer: inject `AuditContext` and call `recordChange(entityType, entityId, before, after)` (or `recordDeletion(...)` for a delete) before the method returns. The interceptor picks these request attributes up if present; if a service doesn't call it, the row is still written, just without a `details` payload.
- **Default audit logs to public, not `ADMIN`/`AGENCY`-only.** This is a transparency platform, and an audit trail only staff can see doesn't actually constrain staff: nothing stops a bad actor from acting with no outside witness.
- Withhold only two things from a non-`ADMIN` reader, not the whole log: the IP address (a privacy concern, not a transparency one), and rows that are account-management noise rather than project activity, like sign-ins, registrations, and "marked an alert read." Everything else, who changed what project or milestone and what the before/after values were, stays visible to the public. See `milestone-service`'s `AuditLogController`/`AuditLogRepository` for a worked example.

---

## Alert System

- `AlertScheduler` runs a cron job daily at midnight (`0 0 0 * * ?`).
- Alerts on an archived project stay in the list, since they're part of the record. `AlertResponse.projectArchived` tells the pages to show them without a link, because the project page would be a 404.
- It scans milestones whose `due_date` has passed without a proof and asks `StatusService` to recompute them. That flips them to OVERDUE (and their project to DELAYED), and `StatusService` raises the `Alert`.
- `StatusService` raises the alert on any route into a new status, not only at midnight: going overdue gives a `DEADLINE_MISSED` alert, any other change gives `STATUS_CHANGE`. An edit that moves a due date into the past, a deleted proof, or a restore can all turn a milestone overdue, and the midnight scan never revisits milestones that are already overdue.
- On startup `StatusBackfillRunner` runs the same midnight check first, so a deadline that passed while the app was down still alerts, then does a silent catch-up of everything else (no alerts). Each milestone status that catch-up changes gets its own audit row, action `SYSTEM status recalculated`, no user, before and after status. That's the one audit row not written by `AuditInterceptor`: the catch-up has no request for the interceptor to see. Changing the votes needed runs the same catch-up, so it leaves the same rows.
- Severity is derived from delay duration: 1–3 days → LOW, 4–7 → MEDIUM, 8–14 → HIGH, 15+ → CRITICAL.
- **Dev-only trigger**: `POST /api/v1/dev/alerts/trigger` (only available when `spring.profiles.active=dev`).

---

## Derived Status (milestone-service)

Nobody types a milestone or project status. An agency says what state a milestone is in, but only by attaching a proof, and the milestones then decide the project.

This section is the developer version. For a plain-English one with flowcharts, written for advisers and the panel, see [`docs/status-rules.docx`](../../docs/status-rules.docx). If you change a rule here, update that document too.

- `StatusDeriver` holds every rule as pure static methods (no database, no clock), so the rules are easy to test. `StatusService` loads the facts, asks the deriver, and is the only code that writes `status`, `completedDate` and the clearing of `claim`. The column is still stored because the dashboard, the map's Delays lens and the sort columns query it.
- Milestone: the agency picks IN_PROGRESS or COMPLETED when it uploads a proof, and that claim is stored on the milestone. It only counts while a live proof backs it, so deleting the last proof withdraws it. With no proof the milestone is OVERDUE once the due date has passed, otherwise PENDING. A COMPLETED claim gives COMPLETED, or COMPLETED_LATE when the completion date (the system date of the claim, never typed in) is after the due date. An IN_PROGRESS claim gives IN_PROGRESS, or OVERDUE once the due date has passed. A milestone due today isn't overdue yet. COMPLETED_LATE keeps the word "completed" so a search still finds it, and the pages count it as completed.
- Project: PLANNED with no milestones. COMPLETED once every milestone is done and the last one is due on or after the project end date; without that check, one finished early milestone would complete a running project. After the end date has passed, finishing every milestone is enough, so a project that finished early doesn't read DELAYED forever. Against the end date, an unfinished milestone counts by its due date (the plan) and a finished one by its completion date (what happened). So a finished project reads COMPLETED_LATE only when the last completion came after the end date; a milestone that was due after the end date but got done in time doesn't make it late. COMPLETED_EARLY is COMPLETED with an approved end date earlier than `original_end_date` (see "End-date requests" below), and the pages count it as completed. DELAYED if any milestone is OVERDUE, the end date has passed, or an unfinished milestone is due after the end date. IN_PROGRESS if any milestone has started or is done, otherwise PLANNED. A project whose late milestone was later completed reads IN_PROGRESS, because DELAYED means late now.
- A milestone may be due after the project end date. The page asks for confirmation first, since the project reads DELAYED until the end date moves.
- `projects.original_end_date` is set once, when an end date first appears, and never changes. When the current end date is later, `ProjectResponse.endDateExtended` is true and the pages show an Extended badge with the original date, so repeated extensions can't hide a delay. Moving the end date recalculates the project status.
- Deleting a proof is a soft delete. `GET /api/v1/milestones/{id}/attachments/archived` says who uploaded it and when it was deleted, never the file name, since proofs can hold sensitive details. Once a proof is VERIFIED, only an ADMIN can delete it; the uploading agency is refused, because deleting it would quietly undo the reviewers' check.
- Milestones get the same treatment. `DELETE /api/v1/milestones/{id}` archives the milestone and its proofs with one shared `deleted_at`, then works the project status out again. The owning agency can't do it once any of its proofs is VERIFIED; an ADMIN still can. `GET /api/v1/projects/{id}/milestones/archived` is public, and `POST /api/v1/milestones/{id}/restore` (ADMIN) brings back the milestone plus only the proofs that share its timestamp, so a proof deleted on its own earlier stays deleted. It refuses while the project itself is archived. Project restore matches on timestamps the same way, so a milestone archived on its own stays archived when its project comes back.
- CANCELLED is the one manual status. `POST /api/v1/projects/{id}/cancel` needs a written reason, and `StatusService` never moves a project out of it. Cancelling an already-cancelled project is refused, so the first reason stays on the record. A cancelled project is closed: it takes no new milestones, milestone edits, reports or proofs, for admins too (`MilestoneService.requireNotCancelled`, and a check in `AttachmentService.upload`), and the project page hides those controls. Archiving still works.
- The leading asterisk (`*COMPLETED`) means the status rests on a proof nobody has reviewed yet. `MilestoneResponse` and `ProjectResponse` work it out on every read; it is never stored. It goes in front of the label so a narrow column that cuts the text off still shows it. `statusLabel()` in `static/js/status-label.js` is the one place the pages build the label.
- Every event that can change a status calls `StatusService`: attaching (with its claim), deleting or restoring a proof, creating or editing a milestone, restoring a project, the midnight job, and a startup pass (`StatusBackfillRunner`) that catches old data up and heals drift without raising alerts.
- The claim lives on each proof (`milestone_attachments.claim`), and the milestone takes the claim of its newest proof that isn't rejected. So if an agency uploads a real IN_PROGRESS photo and then a fake COMPLETED one, rejecting the fake drops the milestone back to IN_PROGRESS instead of leaving it finished. `milestones.claim` is still stored, but only as `StatusService`'s copy of that answer.

### End-date requests (phase 1c)

- Once a project has an end date, the only way to move it is `EndDateRequestService`. The Edit form can still set a missing end date, but a different date on a project that has one is refused with "Use an end-date change request to move a set end date".
- `POST /api/v1/projects/{id}/end-date-requests` (owning AGENCY or ADMIN) takes `newEndDate`, a `reason` (required, up to 500 characters, shown publicly) and `amountSpent`. An agency's request waits as PENDING; a project can have one pending request at a time. An ADMIN's own change applies at once and is stored as APPROVED with the note "Changed directly by an admin", so the history has no gaps.
- `POST /api/v1/end-date-requests/{id}/approve` and `.../reject` are ADMIN only. Rejecting needs a note; approving takes an optional one. Both notes are public. `GET /api/v1/end-date-requests/pending` feeds the admin table on `/reviews`. `GET /api/v1/projects/{id}/end-date-requests` is public and feeds the project page's "End date history".
- An earlier date is an early finish. Every milestone has to be done, the date can't be in the future or before the last milestone was finished, and `amountSpent` is required; on approval it's copied to `projects.amount_spent` and the page shows "Spent ₱X of ₱Y". For a later date `amountSpent` is dropped. All of these checks run again on approval, because milestones can be added or reopened while a request waits.
- Cancelled projects can't move their end date. Archiving a project rejects its pending request with the note "Project archived", since an archived project can't be loaded and the request would otherwise break the admin's pending list. Each new request raises an END_DATE_CHANGE alert (MEDIUM), each decision another (LOW), and each request and decision goes to the audit log as an `EndDateRequest` change.
- The project page shows the plan's buffer under Schedule ("Last milestone due ... · N days of buffer before the end date"). Padding an end date is normal practice; the page shows it and leaves the judging to the people reading it. It's hidden on COMPLETED_EARLY projects, where the end date is the finish date.
- `V18` adds `end_date_requests`, `projects.amount_spent`, COMPLETED_EARLY on `projects.status` and END_DATE_CHANGE on `alerts.type`. End dates moved before `V18` have only audit-log rows, so the history list starts there.

### Proof review (phase 3)

- Review is a vote. ADMIN, REVIEWER and AGENCY accounts can vote up or down on a proof, once each, and can change their vote later. A downvote needs a reason. `PUT /api/v1/milestones/{m}/attachments/{a}/vote` records it; `ReviewService` is the only code that writes votes and review states.
- Nobody votes on their own agency's projects or on a proof they uploaded. "Own agency" means the project's owner account, or any account with the same agency name, since two accounts can share one and the owner check alone would let an agency approve itself from a second login.
- `StatusDeriver.reviewState` turns votes into UNREVIEWED, VERIFIED or REJECTED. Below the votes-needed threshold, or on a tie, a proof stays UNREVIEWED. The result is stored in `milestone_attachments.review_state` so the status rules can skip rejected proofs cheaply.
- The threshold is `review.min_votes` in the `app_settings` table. It starts at 1 (one reviewer decides) and an ADMIN changes it on the Review page (`PUT /api/v1/admin/review-settings`). Changing it recomputes every proof and every status without raising alerts. Anyone can read it at `GET /api/v1/reviews/settings`.
- A rejected proof stays on the page with its votes, but it no longer backs a status. The asterisk now means "at least one proof behind this status is still unreviewed", so it goes away once every live proof is verified or rejected.
- Votes are public. `GET /api/v1/milestones/{m}/attachments` returns each proof's current votes (voter, up or down, reason) and its `history`: every vote ever cast on it, oldest first, from the append-only `proof_vote_events` table (`V17`). A voter can change their mind, but the earlier vote stays visible, so nobody can quietly flip an assessment. `V17` rebuilt the history of older votes from the general audit log. For a signed-in reader it also returns `yourVote` and `voteBlockedReason`, and the page shows that reason instead of hiding the buttons.
- `/reviews` lists the unreviewed proofs the signed-in account may still vote on. Flagged ones come first, the rest oldest first. Two flags exist so far: the same file (by SHA-256, stored at upload) is attached to another milestone, and the upload came the day before the due date or later. Rows from before `V15` have no hash, on purpose: every seed proof is the same bundled PDF, so hashing them would flag them all.
- Proof categories (phase 2, `V19`). Every new upload needs a `categoryId` from `GET /api/v1/proof-categories`, which lists the ones that aren't hidden; the server refuses a missing, unknown or hidden one. An ADMIN manages the list on the Review page (`/api/v1/admin/proof-categories`): add, rename, change what file a category expects (photo, document or any), hide or show. There's no delete, so a proof never loses its label. Proofs from before `V19` have a NULL category and read "Uncategorized", which isn't a row, so it can't be edited or picked. A category whose expected kind doesn't fit the file gets a third review-queue flag and a "Check the label" note on the proof card; it's a hint, never a block. Renames and hides go to the audit log with before and after, and a proof's own audit row keeps the category name it had at upload.
- Still shelved: per-milestone lists of required categories, and the photo GPS flag (see milestone-service TODO.md §11 and §12).
- The seed migration `V13` adds a placeholder proof to the demo agency's COMPLETED milestones so the demo still shows every status. Those rows point at `seed-proof-*` files that don't exist on disk; `FileStorageService.read` serves one bundled PDF for them. `V14` widens both status columns for COMPLETED_LATE, adds `milestones.claim` and `projects.original_end_date`, and turns each existing proof into a COMPLETED claim. `V15` adds votes, review state, the per-proof claim (copied from each milestone), the file hash, the REVIEWER role and `app_settings`. `V16` seeds `reviewer_demo` and a few demo votes.

---

## Maps & Geocoding

- No Google Maps, Mapbox, or any other paid mapping service — there's no billing account behind this project. Maps are **Leaflet** (a free JS library) tiled from the public **OpenStreetMap** server, and a location string is turned into coordinates via **Nominatim**, OSM's free geocoder. None of this needs an API key.
- `milestone-service/static/js/maps-widget.js` is the frontend helper for this — not yet synced across services the way `theme.css` is (see "Theme & UI"), so a second service that wants a map should start by copying it over. It lazy-loads Leaflet (plus the `leaflet.heat` plugin for heat layers) from a CDN the first time a page actually calls `TrackPHMaps.load()`, so a page that never shows a map pays nothing for it. It also exposes `initPinPicker(elementId, initialLatLng, onChange)` for a click-to-place marker (used on a create/edit form) and `baseLayer()` for the shared OSM tile layer, so a new page doesn't have to re-implement either from scratch.
- Geocoding a free-text address happens server-side and in the background, not on the request that saves the record — Nominatim's public server is rate-limited to about one request per second, which is far too slow to hold a save request open for. The pattern: give the entity a `latitude`/`longitude` pair plus a `geocodeStatus` enum (`PENDING` / `DONE` / `FAILED`), set it to `PENDING` whenever the address text changes, and let a scheduler pick up pending rows and fill them in.
- `GeocodingScheduler` is that scheduler for `milestone-service`'s projects, built on the same `@Scheduled` pattern as `AlertScheduler` above, polling every 60 seconds. It's deliberately *not* `@Transactional`: geocoding a batch means sleeping ~1.1 seconds between calls to stay under Nominatim's rate limit, and holding a database transaction open for that whole sleep would tie up a connection for no reason. It geocodes with no transaction open, then saves each result with `ProjectRepository.saveGeocode`, an update that touches only the latitude, longitude and geocode status. Don't go back to saving the whole `Project` here: the copy it loaded is a minute old by then, and saving it put back any status `StatusService` had written in between. The update also skips the row if its address changed or someone dropped a manual pin during the lookup.
- Address fields also get search-as-you-type through `TrackPHMaps.attachAddressSearch(input, pinPickerPromise)`. It runs in the browser against **Photon** (`photon.komoot.io`), another free OSM geocoder, because Nominatim's usage policy forbids autocomplete. Results are limited to a Philippines bounding box. The closest match only *previews* on the pin picker; the pin is kept only when the user picks a suggestion (which also swaps in the corrected address), clicks the map, or drags the marker. That's on purpose: Photon's top hit for a misspelled street can be somewhere else entirely, and saving that guess would be worse than letting the background geocoder try. Photon is a shared public server, so the helper waits for a 350 ms pause in typing and needs 3+ characters before it asks.
- The map's Delays lens weighs only DELAYED projects. That's a business rule, not an oversight: COMPLETED_LATE is still completed, and delayed means unfinished work that's behind. A "has ever run late" lens would light up nearly every area and tell nobody anything.
- Milestones can carry their own optional pin (`V20`, `milestones.latitude/longitude`), for long road or rail projects where each stretch of work sits somewhere else. It's set by hand in the milestone's add or edit form, never geocoded, and the project page draws pinned milestones as numbered markers next to the project pin. `MilestoneRequest` leaves the pin alone when it doesn't send one (the report form doesn't), and takes `clearPin: true` to remove it. One gotcha if you touch the inline scripts: Thymeleaf reads `[[...]]` in a `<script>` as its own expression syntax, so a nested JS array has to be written `[ [a, b] ]`.
- `GeocodingService.geocode()` sends a descriptive `User-Agent` header identifying the app, which Nominatim's usage policy requires of anyone calling its public server. Don't strip that header if you touch this class — a generic or missing one risks getting the server's IP blocked.

---

## Database Migrations (Flyway)

- All schema changes go through Flyway migrations in `src/main/resources/db/migration/`.
- File naming: `V{n}__{snake_case_description}.sql` (two underscores).
  - Example: `V3__create_milestones.sql`
- **Never edit a committed migration file.** If you need to change a schema, add a new migration (`Vn+1__...`).
- **Squashing old migrations into one (e.g. folding a later patch back into the seed migration it's fixing) is fine, but only once you've confirmed no one has actually run that migration against a real database yet.** Flyway tracks what ran by filename + checksum in `flyway_schema_history`; deleting or renaming an applied migration makes Flyway refuse to start for anyone whose database still has the old record, until they drop and recreate their schema. On a team project, that means asking before squashing, not just checking your own machine — a teammate's local MySQL DB is just as real as yours here. In `dev` (H2, `create-drop`) this is a non-issue since nothing persists between restarts.
- In the `dev` profile, H2 is used with `ddl-auto=create-drop` — Flyway is disabled there.

### Seed Data

- A service may ship a seed migration (e.g. `V8__seed_demo_data.sql`) that inserts demo rows — users, sample records — instead of leaving a fresh database empty. It's a normal numbered migration, nothing special: plain `INSERT` statements, following the same `Vn__description.sql` naming and "never edit a committed one" rule as a schema migration.
- Because it's Flyway-managed, it runs automatically and exactly once, on anything the `dev` profile doesn't touch — point a fresh MySQL database at the service and start it; no manual step, no seed script to remember to run.
- **To force a full reseed** (e.g. to verify seed data still works end-to-end, or to wipe out accumulated manual-testing cruft): dropping and recreating the schema is the only way — Flyway won't re-run a migration it's already recorded as applied. This is destructive to whatever is currently in that database, so don't do it to a database with real work in it without being sure; a disposable throwaway schema is a safer way to test a seed migration in isolation.
- **If you edit a seed migration's `INSERT` values after it's already been applied somewhere** (only safe before it's committed — see the rule above), Flyway will refuse to start with a checksum mismatch on any database that already recorded the old version. Either reseed that database (see above), or run `flyway:repair` (or update that migration's `checksum` column in `flyway_schema_history` to match the new file) to bring the recorded checksum back in line — repair only fixes the bookkeeping, it doesn't retroactively insert the new rows, so a database fixed this way keeps whatever the old migration inserted until it's reseeded or backfilled by hand.
- Demo account credentials and what's seeded are service-specific, not part of this shared guide — see the root `README.md`'s "Seed Data" section.

---

## Theme & UI

- CSS variables are defined in `static/css/theme.css`. Use only these variables in your styles — no hardcoded hex
  colors. The full set, with live swatches, is on `/style-guide` (see below); the ones worth knowing by name:
  - `--primary` / `--primary-dark` / `--primary-light` (TrackPH red `#DA1219` and its hover/gradient shades)
  - `--text-accent` — heading/link/stat-number color on top of `--bg`/`--surface`. Same as `--primary` in light
    mode, but swaps to `--primary-light` in dark mode, since full-saturation red is harsh on a near-black page.
    Use this, not `--primary` directly, for text that sits straight on the page — `--primary` itself stays correct
    for anything with its own background (a button, a badge).
  - `--bg` / `--surface` / `--surface-raised` — the base lightness steps a theme offers
  - `--page-bg` / `--card-bg` — which of the above the page canvas vs. a `.card` actually uses. Kept as separate
    tokens (not just "page = `--bg`, card = `--surface`") because the two themes need the relationship in opposite
    directions for a card to read as "elevated": white-on-light-gray in light mode, light-gray-on-near-black in
    dark mode. Use `.card`/`.card-table`/`.stat-tile` rather than wiring these up yourself.
  - `--text`, `--text-muted`, `--border`
  - `--success` / `--warning` / `--danger` / `--info`, each with a `-bg`/`-text`/`-border` triple for badges and
    alerts. `--warning` also doubles as the landing page's single decorative accent color (feature icons, the
    hero's highlighted word, the navbar brand's hover state) — reuse it there rather than adding a second accent.
- Dark mode is toggled by setting `data-theme="dark"` on `<html>`. The `theme-toggle.js` script handles this and persists to `localStorage` under the `trackph-theme` key.
- **Avoiding a flash of the wrong theme on page load**: this is a server-rendered multi-page app, so every navigation is a full page load/repaint, not client-side routing. `theme-toggle.js`'s `initTheme()` only runs on `DOMContentLoaded`, which is too late to prevent a flash of the default light `--bg` before it fires. `layout.html`'s `<head>` therefore has a small inline `<script>`, placed before the `theme.css` link, that reads `localStorage` synchronously and sets `data-theme` on `<html>` before first paint. Do not remove it or move it after the CSS link.
- **Do not add a second theme toggle** — `layout.html` already has one in the navbar.
- All Thymeleaf pages must extend `layout.html` via `th:replace` or `th:insert`. Do not write standalone HTML pages.
- **Cross-service consistency**: `trackph-microservice-template/src/main/resources/static/css/theme.css` and `theme-toggle.js` are the canonical copies — every service's copy must be byte-identical, there's no legitimate reason to diverge. Edit the template's copy, then run `./scripts/sync-theme.sh` from the repo root to push the change to every service. Run `./scripts/sync-theme.sh --check` to verify no service has drifted (fails with a diff if one has).
- **`layout.html` is shared structure, not a shared file** — it is deliberately *not* byte-synced, because a service is allowed to add its own global script to it (e.g. `milestone-service` appends an alert-badge poller after `initTheme()`). What must stay identical is the *structure*, which `sync-theme.sh --check` also verifies:
  - It must declare `th:fragment="layout(pageTitle, content)"` on the `<html>` tag — without this the service's own pages fail to resolve the fragment at all.
  - Its navbar links must come from `th:replace="~{fragments/nav :: links}"`, not be hardcoded inline. Each service owns its own `templates/fragments/nav.html` (not synced — it's meant to differ) defining its actual links; the template's copy ships a generic sign-in/sign-out-only default. **Do not hardcode nav `<li>` entries directly into `layout.html` again** — that was the original bug that made the template's navbar break for any team whose service doesn't have `/dashboard`, `/projects`, `/alerts`, `/admin/audit-logs` routes.
  - Brand name and footer tagline come from the `appName` / `appTagline` model attributes (used via `${appName} ?: 'TrackPH'` so a missing bean still degrades gracefully) rather than hardcoded text, supplied per service by a small `@ControllerAdvice` class — see `config/BrandConfig.java`. Edit its two constants for your service instead of editing strings in `layout.html`.
- **Landing pages / public marketing content are not part of the shared template.** `theme.css` ships generic, reusable primitives for building one (`.hero`, `.features`, `.recent-projects`, `.cta-band`, etc.) but the template's own `index.html` stays a minimal generic placeholder. A service's actual landing page (see `milestone-service/.../index.html` for an example) will usually fetch from that service's own domain API, so it isn't portable as-is — build your own content on top of the shared CSS classes rather than copying another service's `index.html` wholesale.
- **Hero photos are service-owned, not synced.** If a service's landing page uses a photo background (`.hero-photo` in `theme.css`), the image file lives at `<service>/src/main/resources/static/images/`, created by that service, not pushed by `sync-theme.sh` (only `theme.css`/`theme-toggle.js` are). Unlike the project's hand-rolled SVGs, a sourced photo has a real license to track — add a short `CREDITS.md` next to it recording where it came from and under what license.
- **`/style-guide` is the living reference for every shared primitive** — colors, typography, buttons, badges, cards, stat tiles, tables, forms, alerts, the page-header/filter-bar/back-link/empty-state patterns, the milestone timeline, and the misc components (info tooltip, password-field toggle). It's template-only: defined in this service's own `PageController`/`style-guide.html`, permitted in `SecurityConfig`, and deliberately not linked from any navbar or synced to other services — open `/style-guide` directly on a running instance. Toggle dark mode from the navbar while you're on it to check both themes at once. When you add a new shared class to `theme.css`, add a matching example here in the same change; this page existing is also why a new component variant should be rare — check it before inventing a new class.

---

## Page Routing (Thymeleaf)

- `PageController` is the only controller allowed to return view names (page routes like `/projects`, `/dashboard`).
- It injects nothing and calls no services — every page loads its data client-side via the REST API (`fetch` calls to `ApiResponse<T>` endpoints).
- Adding a page = add one `@GetMapping` method returning the template path, plus the Thymeleaf template itself under `templates/`.
- Do not put `@RestController` logic or DB/service calls in `PageController` — that belongs in the REST controllers.

---

## How to Add a New Entity (Step-by-Step)

Follow this order — skipping steps causes JPA startup failures:

1. Write a Flyway migration: `Vn__create_{entity}.sql`
2. Create the `@Entity` class in `model/`
3. Create a `JpaRepository` in `repository/`
4. Create a `@Service` class in `service/`
5. Create a `@RestController` in `controller/`
6. Create request/response DTOs in `dto/request/` and `dto/response/`
7. Annotate the controller with `@Tag` and each endpoint with `@Operation` (Swagger)

---

## Swagger / API Docs

- Swagger UI: `http://localhost:{port}/swagger-ui.html`
- OpenAPI JSON: `http://localhost:{port}/v3/api-docs`
- **Every controller must have `@Tag(name = "...")`.**
- **Every endpoint must have `@Operation(summary = "...")`.**
- This is the inter-team API contract. Other microservice teams depend on it.

---

## Testing

- Unit tests go in `src/test/java/`.
- Use `@SpringBootTest(properties = "spring.profiles.active=dev")` to boot with H2.
- Flyway is disabled in the `dev` profile — schema comes from `ddl-auto=create-drop`.
- Integration tests that need data: use `@Sql` to load fixtures, or `@BeforeEach` with repository saves.

---

## Deploying to Railway

Every service ships with a `Dockerfile`, and that's all Railway needs. It builds the jar with Maven on Java 21, then runs it on a slim Java 21 image set to Manila time. The time zone matters: the overdue check compares milestones against "today", and a container on UTC would be eight hours behind.

To deploy a service (one-time setup, all in the Railway dashboard):

1. **New Project → Deploy from GitHub repo**, and pick the TrackPH repo.
2. In the service's **Settings → Root Directory**, enter the service folder, e.g. `/milestone-service`. The repo holds several services, so without this Railway looks at the repo root, finds no Dockerfile, and the build dies in a few seconds with "Railpack failed to prepare the build".
3. **Add → Database → MySQL** in the same project.
4. In the service's **Variables**, add:

   | Variable | Value |
   |---|---|
   | `SPRING_DATASOURCE_URL` | `jdbc:mysql://${{MySQL.MYSQLHOST}}:${{MySQL.MYSQLPORT}}/${{MySQL.MYSQLDATABASE}}?useSSL=false&serverTimezone=Asia/Manila&allowPublicKeyRetrieval=true` |
   | `DB_USERNAME` | `${{MySQL.MYSQLUSER}}` |
   | `DB_PASSWORD` | `${{MySQL.MYSQLPASSWORD}}` |
   | `JWT_SECRET` | a fresh random string, 32+ characters. Never reuse the default in `application.yml`, since it's public in this repo and anyone could forge a login with it |
   | `PORT` | `8080` |

   The `${{MySQL.…}}` parts are Railway references, filled in from the MySQL service at deploy time, so no database password is ever typed by hand. Railway's own `MYSQL_URL` won't work here because it starts with `mysql://`, not `jdbc:mysql://`.
5. **Settings → Networking → Generate Domain**, target port `8080`.
6. Click **Deploy**. The first build takes a few minutes. On first boot Flyway creates the schema and loads the seed data, so the demo logins from the README work straight away.

After that, every push to `main` redeploys on its own.

**Uploaded files don't survive a redeploy** unless you add a volume. Proofs are saved to `/app/uploads` inside the container, and Railway throws the container's disk away on each deploy. For anything past a demo, add a volume in **Settings → Volumes** mounted at `/app/uploads`. The seeded demo proofs are unaffected, since they're served from inside the jar.

---

## Copying the Template for a New Microservice

1. Copy `trackph-microservice-template/` to a new folder (e.g., `budget-service/`).
2. Global replace: `ph.trackph.template` → `ph.trackph.{your-service}`.
3. Global replace: `TemplateApplication` → `{YourService}Application`.
4. Delete `Sample.java`, `SampleController.java`, `SampleService.java`, `SampleRepository.java`, `SampleRequest.java`, `SampleResponse.java`, and `V1__init.sql`.
5. Update `application.yml`: set `spring.application.name`, `server.port` (pick a unique port), and DB credentials.
6. Add your first entity following the step-by-step above.

---

## Anti-Patterns — Do Not Do These

- Do not add a new Maven dependency for something a few lines can do.
- Do not return raw JPA entities from controllers.
- Do not write SQL outside of Flyway migrations.
- Do not add a new role without updating `SecurityConfig`.
- Do not add `@Transactional` on controller methods — it belongs in the service layer.
- Do not write inline styles in Thymeleaf templates — use `theme.css` variables.
- Do not call `AuditLogService` from controllers — the interceptor handles it.
- Do not set a milestone's or project's `status` anywhere except `StatusService`, and do not add a status dropdown back. Cancelling a project is the only manual status, and it goes through `ProjectService.cancel`.
- Do not gate a whole feature behind `ADMIN` just because it touches account or security data — gate the specific field or row that's actually sensitive (see "Audit Logging" above) and leave the rest visible.
- Do not create a new `theme.css` — every service shares the same one from the template.
- Do not hardcode navbar links directly into `layout.html` — add them to your service's `templates/fragments/nav.html`.
- Do not hardcode the brand name or footer tagline into `layout.html` — edit the constants in `config/BrandConfig.java`.
- Do not add Lombok — write getters, setters and constructors by hand.
- Do not reach for Google Maps, Mapbox, or another paid/API-key mapping service — see "Maps & Geocoding" for the free Leaflet + OpenStreetMap + Nominatim stack this project already uses.

---

## Maintaining This Documentation

- **This file is the single source of truth for anything platform-wide**, and the only doc file tracked in git besides the root `README.md`. Everything that applies to every service goes here, once — not copied into each service's own notes. It lives inside the template, not at the repo root, so that handing off just the `trackph-microservice-template/` folder to another team gives them the whole guide too — no separate `docs/` folder to remember to include. Other services (e.g. `milestone-service/`) link to it with a relative path (`../trackph-microservice-template/docs/dev-guide.md`); they do not get their own copy.
- **Service-specific facts** (port number, DFD-to-controller mapping, demo credentials) belong in the README's "Seed Data" section or inline in that service's own code/config — not duplicated here.
- **`research-paper/`** (per-service, e.g. `milestone-service/research-paper/`) holds that service's capstone research paper — a separate deliverable from this dev guide, not covered by the single-source-of-truth rule above. Each service's paper is its own content; don't merge or link them together.
