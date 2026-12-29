# Spotter platform: hosting, environments and versioning

_Written 2026-10-24; updated the same day with the audit (`audit-2026-10.md`), on 2026-10-25
when the website went live, and on 2026-10-31 (environments, backups, roadmap). Covers the
apps, the website (`web/`) and the Supabase backend. The product itself (screens, training
rules) is in `PLAN.md`._

## How it fits together today

```
Android app (Room, offline-first) ──push_rows / select──▶ Supabase (Auth + Postgres: sync_rows)
                                                              ▲
Website (Next.js on Vercel) ── server components, RLS ────────┘
```

Production addresses: website **https://spotter.northstarsolutions.se** (Vercel, functions in
London `lhr1`; setup in `web/README.md`, "Deploy"), Supabase project `gaherwthntdonrsuowbh`
(London, `eu-west-2`). Auth emails are sent as `noreply@northstarsolutions.se` through Google
Workspace (`auth-emails.md`, "SMTP sender").

- **Single source of truth per user** is `sync_rows`: one JSON row per Room row, last-write-wins on
  the client's `updated_at`. The phone owns the schema; the website writes the same shapes.
- **No server of our own.** The website talks to Supabase over HTTPS (PostgREST), so there are no
  database connections to pool and nothing to keep running besides Vercel and Supabase.
- **Security boundary is the database**: row-level security on `sync_rows`, security-invoker
  views, revoked anon access. The website's checks (middleware, server actions) are extra layers.
- **Units have one source of truth**: the synced `user_profile.units` field (kg or lb). The app
  writes it when its unit setting changes (and mirrors it back into the setting on sync); the
  website reads the same field. Neither side keeps a unit preference of its own.

## Roadmap

The app stays offline-first and free of ads. Around it, Spotter grows into a small platform:

1. **Website** (live): dashboard, history, calendar, per-exercise progress, profile, and a plan
   editor whose changes sync to the phone (written through `push_rows` exactly as the app
   writes them). See `web/README.md`.
2. **Scheduled sessions** (in the app since 1.1.0): a synced `scheduled_session` table (date,
   plan day or free workout, notes, linked workout), planned on the website's calendar (single
   days, or "plan weeks ahead" on chosen weekdays) and shown on the app's Today tab, where
   starting one links the workout so it counts as done. See "Scaling the data model".
3. **Personal trainers** (foundation built, switched off): see "Trainer foundation" for what's
   built and what's left, in order. Plan suggestions, later: a plan stored as JSON that the
   client accepts, which writes normal plan rows.
4. **iOS**: every screen runs; signing and the App Store are left (`docs/platform/ios-port.md`).
5. **Freemium** (low priority): logging, history, plans, sync and the basic dashboard stay
   free. Candidates for paid: advanced analytics, program templates, and a recurring trainer
   tier for coaching many clients. Entitlements in one table, fed by Google Play Billing and
   Stripe webhooks; app and web both read it. Needs the paid plans first ("Hosting").

## Sign-in links: PKCE now, App Links later

Every auth email (confirm, sign-in, reset) carries a **link** and a **code**
(`auth-emails.md`). They are deliberately different in where they work:

- The **link works only on the device that asked for it.** The app and the website use the
  PKCE flow: the client that starts a flow keeps a random secret (the code verifier) and sends
  its hash to Supabase; the link that comes back carries a one-time `code`, which the client
  exchanges for a session together with the secret it kept. A link opened anywhere else has no
  verifier to pair with and is useless. The website has used this since the start
  (`@supabase/ssr`); the app switched to it in the 2026-10 audit. As implemented in the app:
  `SupabaseProvider` installs Auth with `flowType = FlowType.PKCE`; `SignInLinks.parse` accepts
  only `spotter://login?code=…` and ignores everything else, so a link carrying a session in the
  fragment (`#access_token=…`) is dropped; a password-reset link is recognised from the
  exchanged token's `amr` claim containing `recovery`, with the old `type=recovery` query
  parameter as a fallback. The session itself is stored in `EncryptedSharedPreferences` (file
  `spotter_auth`), with a one-time migration from the previous plain store. Before the audit the
  app used the implicit flow: the link itself carried the session in the URL fragment, and the
  app imported whatever session a link handed it, so a link crafted by someone else could sign a
  phone into their account. The audit fix also stops the first sync after a link sign-in from
  uploading the phone's data to an empty account without asking: the app asks first.
- The **code works anywhere.** It's the 6-digit `{{ .Token }}` for the same email, typed into
  the app or the website, and it is tied to the email address, not to a device.

**Follow-up, now unblocked (the website has had its domain since 2026-10-25): https App Links.** `spotter://login` is a
custom scheme, and Android lets any installed app register for a custom scheme, so another app
could in principle receive our links (with PKCE it can't use them, but it could swallow them).
The fix is to make the link an https URL on our domain, e.g. `https://spotter.northstarsolutions.se/auth/app`, with
`android:autoVerify="true"` on the intent filter and the website serving
`/.well-known/assetlinks.json` listing the app's package name and signing-certificate
fingerprint (the Play App Signing key, from Play Console → App integrity). Android verifies the
file at install time and routes the link to this app only. The page at that URL also gives
desktop users somewhere sensible to land. Was deferred until the domain existed (listed in
`audit-2026-10.md`).

## Environments

There are two environments: local and production. **There is no staging project.**

| | Local | Production |
|---|---|---|
| Supabase | `supabase db start` (Docker; OrbStack on this Mac), see "Database migrations" | `gaherwthntdonrsuowbh` |
| Website | `npm --prefix web run dev` | Vercel production (`main`), spotter.northstarsolutions.se |
| App | debug build | Play production (the testing tracks aren't used) |

**Vercel preview deploys can only reach the production database**, since it's the one
project: when Vercel's *Preview* environment has the Supabase variables, signing in to a
pull request's preview reads and writes real data. Use a test account there.

Deferred on 2026-10-24 (revisit before public launch or paid features). In the dashboards:
1. **Create a staging Supabase project** in the same region as production. Apply
   `supabase/migrations` to it, and point Vercel's *Preview* environment variables at it, so
   pull-request previews stop touching real data.
2. **Point debug builds at staging**: add `supabase.staging.url` / `supabase.staging.publishableKey`
   to `local.properties` and pick them per build type in `app/build.gradle.kts`.
3. **Production region: checked 2026-10-25, staying in London (`eu-west-2`).** Supabase can't
   move a project; moving means a new project, a new URL and key in a new app release (old
   installs keep syncing to the old project until they update), and copying accounts with their
   password hashes. London is close to Sweden (~30 ms), only the website waits on the database,
   and the UK has an EU adequacy decision, so GDPR allows it. If an EU region is ever wanted,
   move once, before public launch, together with creating the staging project. The Vercel
   function region is London (`lhr1`) to match; every page makes several database calls, so a
   cross-region hop would multiply.
4. **Send auth email through a send-only provider** (Resend, Postmark, Brevo or Amazon SES).
   Today Supabase logs in to Google Workspace with an app password on a Workspace user
   (`auth-emails.md`, "SMTP sender"); that password can also read the mailbox. A provider
   verified for `northstarsolutions.se` (DNS records at Inleed) gives Supabase a key that can
   only send, with higher limits and delivery logs. Switch before public launch, and update the
   privacy policy's "sent … through Google Workspace" line when it happens.

## Hosting and what it costs as it grows

| Users (monthly active) | Supabase | Vercel | Notes |
|---|---|---|---|
| < 100 (now) | Free | Hobby | Free projects pause after a week idle and have **no backups**. Hobby is non-commercial only. |
| Launch / paid features (deferred for now) | **Pro, $25/mo** | **Pro, $20/mo** | Daily backups, no pausing, 8 GB database included. Required once money is involved. |
| ~10 000 | Pro + Point-in-time recovery add-on, small compute upgrade | Pro | ~5 000 synced rows per active user per year ≈ 50 M rows / ~15 GB a year. |
| ~100 000 | Larger compute, read replica for the web | Pro / Enterprise | Move heavy reads off `sync_rows` (see "Scaling the data model"). |

The phone works offline, so a backend outage only delays sync; the website is the part that
needs the backend to be up.

## Delivery pipeline

1. **Branch and pull request** for every change; `main` is protected and always deployable.
2. **CI on every pull request** (`.github/workflows/ci.yml`; read-only `permissions`, every
   action pinned to a commit SHA). The GitHub ruleset on `main` requires the `Website` and
   `App` checks; `App` passes only when every job did:
   - Website: `npm audit` on production dependencies (visible, non-blocking), lint, type check,
     unit tests (including the payload-vs-Room-schema test), build.
   - Android checks: unit tests, Roborazzi screenshot tests against the committed goldens,
     `lintRelease`, a debug build and a debug-signed `assembleRelease` (proves the R8 shrink
     step works). On failure the reports are uploaded as a workflow artifact.
   - Shared code on iOS: the shared modules' tests in the iOS simulator, then the Xcode app build.
   - Database: every migration on an empty local database, every `supabase/tests/*.sql`, and
     the website's generated types against the schema.
3. **Preview**: Vercel builds a preview of every pull request that touches the website, against
   the production database (see "Environments").
4. **Database migrations**: see the next section. Tested on a local database, then applied to
   production by hand, after asking, before the code that needs them is deployed or released.
   Later this can run from CI with a protected "production" environment that needs a manual
   approval.
5. **Website release**: merging to `main` deploys production. Vercel keeps every deploy, so a bad
   release is rolled back in one click.
6. **App release**: `/release`, as in `docs/play-store/README.md`. Every build goes straight to
   Play production; the testing tracks aren't used. The checks before the build (every test,
   screenshot test and lint) are the gate, and a smoke test on a real phone right after Play
   updates it catches the rest, with a patch release if needed. Add staged rollouts
   (10 % → 50 % → 100 %) once there are enough users for it to matter.

### No over-the-air updates

The app is native Kotlin, compiled for each platform, so there's no equivalent of EAS Update or
CodePush. Both stores forbid downloading new code, and there's no JavaScript bundle to swap.
Every app change, however small, ships as a store release. Only the website updates instantly,
on merge. For an urgent app fix: a patch release (`/release patch`) straight to production.
Play usually reviews it within hours.

### Feature flags: not yet

Turning a risky feature off without a release would need a flags table in Supabase that the app
reads on sync, defaults built in for offline use, and someone to clean up old flags. At this
size, with one developer and a few users, that costs more than it saves. The checks before
every build, the smoke test right after, and a fast patch release cover the same risk.

Revisit when any of these is true:
- a feature needs to reach some users before others, such as trainers or an A/B test;
- a change can't be checked before release, because it depends on real users' data;
- releases are frequent enough that a flag beats a patch.

A sketch for then: a `public.feature_flags` table (name, enabled, min_version_code), readable
by `authenticated` under RLS. The app caches it in DataStore on each sync and reads it through
a `FeatureFlags` repository with safe defaults. The website reads the same table.

## Database migrations

Migrations live in `supabase/migrations/<timestamp>_<name>.sql`, are additive and are written
so they can be re-run (`create or replace`, `if not exists`, `drop policy if exists` before
`create policy`). The timestamp prefix is the migration's **version**, and versions must be
unique: two files with the same prefix can't both be recorded.

Apply them in one of two ways, both of which record the version in the server's history table
(`supabase_migrations.schema_migrations`):

- **Supabase CLI**, linked once per machine: `supabase link --project-ref gaherwthntdonrsuowbh`,
  then `supabase db push` (applies every file not yet in the history, in order; `--dry-run`
  shows what it would do).
- **Supabase MCP** (`.mcp.json`): `apply_migration` with the file's name and SQL. Same effect,
  usable from a Claude Code session.

**Never paste a migration into the SQL editor.** The SQL runs, but nothing is recorded, so the
history no longer says what the database contains, and the next `db push` tries to apply the
file again. (Production was in that state until the 2026-10 audit; the history has matched
since.) `supabase migration list` shows the local and remote columns side by side; check it
before a push, and before a release (`/release` does).

If the history ever drifts again, repair it: after linking, mark the versions that are already
live as applied, check, then push the rest:

```bash
supabase migration repair --status applied <version> <version> …
supabase migration list   # local and remote should now match, except the ones to push
supabase db push          # applies the rest and records them
```

**Save a copy of production first** ("Operations", "Backups"): there's nothing else to go back to.

**Test a migration locally before applying it.** There's no staging project, so new migrations
are checked on a local stack first, with the commands in `CLAUDE.md`, "Build and test"
(`supabase db start` builds a fresh database from every migration, as CI does).
`supabase/config.toml` holds the local settings, not production's.

Each test file prints "… all checks passed" or stops at the first failing check. CI's
Database job does the same on every pull request (a fresh database from every migration, then
every test file, including `rls.sql`: row-level security on every table, views that respect it,
pinned search paths, nothing granted to `anon`). After a schema change, regenerate the website's
types with the stack running, `npm --prefix web run db:types`, and commit them; CI fails when
they're out of date, and `web/src/lib/supabase/schema-check.ts` fails the type check when a
column the website reads changed. For a policy
change, also `explain` the app's pull as `authenticated` and check it still uses
`sync_rows_pull_idx` (an unfiltered pull, as older apps send, included).

## Versioning: keeping app, website and database compatible

There are always several app versions in use, while the website and database run one version.
Rules that keep that safe:

1. **Database changes are expand-then-contract.** Add tables, columns, views and functions; never
   rename or drop something an app version still in use reads. Remove things only after the
   oldest supported app no longer uses them.
2. **Room migrations that add a synced column must give it a default** (`ALTER TABLE … ADD COLUMN
   … DEFAULT …`). Rows written by older apps or by the website won't have the field, and the
   phone inserts with `ContentValues`, so a NOT NULL column without a default would fail there.
   **Every Room migration must also re-create the sync triggers** through
   `SyncSchema.TriggerSpec` (the triggers that stamp `updatedAt` and write tombstones are created
   once, in the database callback, not on every open, so a migration that rebuilds or alters a
   synced table has to put them back). The exported schema JSON, one file per version, lives
   in `core/data/schemas/`.
   **The seeded exercise catalog** (`core/data/catalog/exercises.json`) is versioned by
   `EXERCISE_CATALOG_VERSION` in `SeedExercise.kt`; bump it whenever the JSON changes, or
   installed apps keep the old catalog (`ExerciseSeedTest` fails when they disagree).
3. **The phone ignores payload fields it doesn't know, and skips rows it can't hold**
   (`LocalSyncStore.upsert`), such as a plan exercise using an exercise from a newer catalog,
   so a newer app or the website can't block an older app's sync. Such rows simply don't
   appear on that phone until it's updated.
4. **The website writes the newest Room schema it knows.** `web/src/lib/sync-writer.test.ts` reads
   the newest exported schema (`core/data/schemas/…/N.json`), so a Room change the website hasn't
   followed fails CI.
5. **Minimum supported app version** (to build): a public `app_config` row with
   `min_version_code`. The app checks it on sync and asks for an update instead of syncing; this
   is the emergency brake for an incompatible change.
6. **Record what each phone runs** (in the app since 1.1.0, versionCode 8; the code first went
   into the never-uploaded versionCode 7): at the end of every successful
   sync the app calls `check_in_device(device_id, version_code, schema_version)`
   (`SyncEngine`, `DeviceIdentity`), which upserts the caller's row in `devices`: a random
   per-install UUID (kept in plain SharedPreferences, so it isn't copied to a new phone), the
   `versionCode`, the Room schema version and `last_synced_at`. Each account keeps its 20 most
   recently synced installs; `delete_my_account` removes them. A failed check-in never fails
   the sync. The versionCode spread is on the usage overview (`/admin`, see "Operations").
   An account that syncs but never checks in runs 1.0.0 (versionCode 6) or older (or uses
   only the website). Still to build on top of it: the website warning ("your phone needs an update
   before this plan syncs").

## Scaling the data model

`sync_rows` (one generic JSON table) is right for sync: the phone never needs a server
migration. It's not ideal for reading many users' data at once, which trainers and analytics will
need. The plan:

1. **Now:** expression indexes for the joins the views do, and `v_session_summary` aggregated with
   one grouped join instead of a subquery per session, and a set-history view the website
   filters on the server (`supabase/migrations/20261024000000_hardening_and_performance.sql`).
   Pages load a user's data in a handful of requests.
2. **Scheduled workouts** (Room v7, `scheduled_session`) follow the same pattern: one more synced
   table, one more view (`v_scheduled_session`), and `push_rows` allows the new table name. Older
   apps skip the rows until they update.
3. **When trainers arrive:** typed tables (`sessions`, `sets`, …) maintained by a trigger on
   `sync_rows`, with their own indexes and RLS (owner, or linked trainer). The website reads those;
   sync keeps writing `sync_rows`. The groundwork is in place, see "Trainer foundation" below.
4. **Past ~50 M rows:** hash-partition `sync_rows` by `user_id`, and pre-aggregate weekly stats.

### Trainer foundation

Built (`supabase/migrations/20261027000000_trainer_foundation.sql`, tests in
`supabase/tests/trainer_links.sql`). Trainers are **still switched off**: no account can read
another account's rows.

- **Owner filters everywhere.** The app's pull and `hasRows` filter `sync_rows` on
  `user_id = signed-in user` (`SupabaseSyncRemote`, from 1.1.0). Every website read goes
  through `ownedBy()` in `web/src/lib/queries.ts`, which adds `user_id = signed-in user`, and the
  query functions only accept that client. RLS stays as the second wall. Without these filters a
  trainer's phone would pull client rows into its own database and push them back as its own.
- **`profiles`**: user id, display name, timestamps; each user reads and writes only their own
  row. There is no fixed trainer or client role: any account can be either, or both.
- **`trainer_links`**: trainer, client, status (`pending` → `active` → `ended`), a 32-character
  random invite code, and when it was created, accepted and ended. Trainer ≠ client. A client
  has at most one trainer at a time; a trainer can have any number of clients. Each side reads its own links. There are no direct writes, only:
  - `create_trainer_invite(label)`: a pending link with the caller as trainer (at most 20 open
    invites). The optional label ("Anna", "Tuesday group") tells open invites apart and is
    cleared when the invite is accepted;
  - `accept_trainer_invite(code)`: the caller becomes the client of a pending invite less than 14
    days old; nobody can activate a link for anyone else;
  - `end_trainer_link(id)`: either side ends it at any time.
- **`can_read_user(owner_id)`**: the one access check in the `sync_rows` read policy. Today it is
  `owner_id = auth.uid()`. It's plain SQL without `SET search_path` so Postgres inlines it into
  the policy (the advisor's search_path WARN on it is expected).
- **`delete_my_account()`** also deletes the account's profile and every link it's part of.

Applied to production on 2026-10-25. Advisors afterwards, all expected: security WARNs for
the SECURITY DEFINER functions callable by signed-in users (`push_rows`, `delete_my_account`
and the three link functions) and for `can_read_user`'s search_path (needed for inlining),
plus the existing leaked-password-protection WARN; performance INFOs for unused indexes (the
two `trainer_links` indexes, on an empty table, and `sync_rows_set_entry_exercise_idx`).
`explain` on production confirms an unfiltered pull still uses `sync_rows_pull_idx`.

**Left to do before trainers can read a client's data, in order:**

1. **Keep trainers off old apps.** The owner-filtered pull shipped in 1.1.0 (versionCode 8,
   live since 2026-10-31). Apps on versionCode 6 or older pull `sync_rows` unfiltered, so a
   trainer still on one of those would pull client rows. Before step 3, make sure no trainer
   runs an old app. Each install now reports its
   `versionCode` on sync ("Versioning", step 6), but an old app never reports anything, so
   the gate is the absence of old apps, not the presence of new ones: wait until `/admin`
   shows (close to) no active accounts without a check-in, and have `create_trainer_invite`
   refuse an account that synced rows in the last 30 days without a versionCode ≥ 7 check-in
   after them.
2. **Build the read path for trainers:** typed tables or views for what a trainer sees (step 3
   above), plus a `profiles` read policy so a linked trainer sees the client's display name.
3. **Switch reads on:** change only `can_read_user` to also allow an active link (the `exists`
   query in the function's comment), and add SQL tests that a trainer reads an active client,
   loses access the moment the link ends, and still never sees pending or ended clients' rows.
4. **UI:** invites, accepting a code, the client list and ending a link, on the web and in the
   app. Then plan suggestions and, if wanted, a paid trainer tier ("Roadmap", step 5).

## Operations

- **Backups: by hand, before every migration.** The project is on Supabase Free, which has no
  backups (see "Hosting"). Moving to Pro gives daily backups; add point-in-time recovery once
  paying users exist. Until then, before applying a migration, and now and then in between, save a
  copy to `.private/` (git-ignored: it holds everyone's data and password hashes, so it never
  leaves this Mac, and old ones get deleted):

  ```bash
  mkdir -p .private/backups && supabase db dump --project-ref gaherwthntdonrsuowbh --data-only --use-copy --schema auth,public -f .private/backups/$(date +%Y-%m-%d-%H%M).sql
  ```

  Each phone also holds its own user's data, but only sends what changed since its last sync.
  **After rows are lost or an old copy is put back**, add a row to `backup_restores` in the SQL
  editor (`insert into public.backup_restores default values;`). Every phone (from the version after
  1.6.0) then notices on its next sync, compares everything and sends what's missing. Edits made
  only on the website after the copy are gone.

  **Putting a whole copy back:** into a Supabase project with every migration applied and no data,
  as the `postgres` user, in one transaction:
  `psql "$DB_URL" -v ON_ERROR_STOP=1 --single-transaction -f <file>`. Rehearsed with test data on
  the local stack only (2026-12-29), never on a real project.

  **Getting back single tables or accounts:** load the copy into the local stack and take the rows
  from there. Production's sign-in tables can be newer than the local ones, so this leaves out
  sessions and other short-lived sign-in data (tested with a production copy 2026-12-29):

  ```bash
  supabase db start && supabase db reset --local
  ```

  ```bash
  awk '/^COPY /{skip = !/^COPY "(public"|auth"."(users|identities)")/} !skip; /^\\\.$/{skip=0}' <file> | docker exec -i supabase_db_spotter psql -U postgres -d postgres -v ON_ERROR_STOP=1 --single-transaction -q
  ```

  Afterwards, `supabase stop --no-backup` deletes the local database, and everyone's data with it.
- **Usage overview:** `/admin` on the website (an Admin item in the navigation for accounts
  tagged admin) shows accounts and
  sign-ups per week, last sign-in, last active (the newer of the account's newest synced row
  and its newest device check-in; the app stays signed in for months, so last sign-in says
  little), workouts and weekly active users per week, and the versionCode spread. It reads
  `admin_stats()`, a SECURITY DEFINER function that answers only for accounts tagged admin:
  `"admin": true` in the auth user's `app_metadata`, which only the SQL editor or the service
  key can set (unlike `user_metadata`, which users change themselves). Everyone else gets "not
  found". No allow-list or secret key on the website. Dates and counts only, never workout
  contents. The tag is in the session token, so the website shows the Admin menu without a
  query; it appears or disappears when the token next refreshes (sign out and in to see it at
  once), while `admin_stats` checks the tag in the database on every call. Tag or untag an
  account in the SQL editor (the repository is public, so never in a migration):
  `update auth.users set raw_app_meta_data = coalesce(raw_app_meta_data, '{}') || '{"admin": true}' where email = '…';`
  `update auth.users set raw_app_meta_data = raw_app_meta_data - 'admin' where email = '…';`
  Applied to production on 2026-10-25. Expected advisor results since then: the security
  WARN for SECURITY DEFINER functions callable by signed-in users also lists
  `check_in_device` and `admin_stats`.
- **Errors and logs:** Vercel function logs and Supabase logs to start with. The privacy policy
  promises no analytics or tracking services and describes exactly what the app reports on sync
  and what the usage overview shows; if error reporting (e.g. Sentry) is added, or the overview
  shows anything new, configure it without personal data and update the policy first.
- **Abuse limits:** Supabase Auth rate limits on sign-in emails (dashboard). `push_rows` is the
  only way to write: it accepts known table names only, at most 1000 rows per call and 16 KB
  per row, and always writes as the caller. An account can store 100,000 rows and 50 MB. Several
  accounts together can still fill the database, so look at its size now and then
  (`select pg_size_pretty(pg_database_size(current_database()));`, 13 MB on 2026-12-29; Free allows 500 MB).
- **Secrets:** only the publishable key is used by the app and website (`web/.env.example` says
  so; `NEXT_PUBLIC_*` values are compiled into the browser bundle). The secret/service key is
  never put in Vercel or the app; anything that needs it later (webhooks for payments) goes in a
  Supabase Edge Function.
- **Tooling access:** `.mcp.json` enables a write-capable Supabase MCP server for this project.
  Anyone who authenticates with a Supabase account that can see the project can change the
  production database through it, so project membership is production access.
- **GDPR:** EU hosting, data processing agreements with Supabase and Vercel (both offer them),
  in-app and on-web account deletion, data export.
