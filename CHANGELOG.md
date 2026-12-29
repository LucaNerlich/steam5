# Changelog

All notable changes to this project will be documented in this file.

## [2.2.0] - 2026-12-29

### Added

- Profile pages include the Year in Steam5 rewind with yearly statistics, season awards, and share controls

### Changed

- Reduced the backend, frontend, tests, and configuration by about 4,700 lines by sharing queries, job scheduling, cache and metrics helpers, page metadata, UI components, and test scaffolding while preserving features and security controls
- Review ingestion now uses Steam's `GetAppReviews` API
- Monitoring configuration is kept only in `monitoring/docker-compose.yml`; dashboards and alerts are edited inline there

### Fixed

- Year-rewind pages tolerate optional rewind lists and nullable award and spotlight fields, reject years outside Java's date range, and keep the profile page ISR
- Archive result checks validate against the served pick, archive failures are never cached, and the archive month uses the server UTC calendar
- Today's views and guess idempotency checks use the current picks, deferred guesses keep their round identity across the auth modal, and share and comment controls act only on pick-validated results
- Copy feedback reports failure instead of always reporting Copied, cancelled native shares do not copy, and share results are passed even when empty
- Leaderboard tabs expose the active tab with `aria-current`, and leaderboard views no longer keep stale data across Steam IDs
- Concurrent presence broadcasts for a scope are serialized
- Season countdowns survive a failed load, season end dates display in UTC, Reset Today clears only the UTC day, and archive reset controls follow the stored-day store
- Mentions avoid padding punctuation, reaction chips have accessible names, pickers restore trigger focus, and dialogs focus Cancel after opening
- Charts keep 30-day and 365-day windows exact, empty outcome bars show No data, and the OS theme keeps control after the first change
- AV1 DASH is preferred when native HLS is unavailable, failed dash.js chunk loads retry, and players are released when detached
- Steam details, reviews, blurhash, and leaderboard jobs resume or rotate their work instead of starving later rows, and failures propagate to Quartz
- Logout revocation upserts the saved cutoff instead of merging a null-filled user, and localhost redirects stay in the dev profile only
- Equal-width review buckets keep ordered ranges, tie-breaks for average submission time and season awards are deterministic, and season finalization clears the persistence context
- Materialized-view refreshes no longer hit the statement timeout

### Removed

- Removed the unused monthly leaderboard endpoint, refresh pipeline, and materialized view
- Removed the Signature game slide from the Year in Steam5 rewind
- Removed unused build wiring, dead header CSS, and superseded SQL scripts

### Security

- Upgraded Next.js to 16.4.6 for a security advisory
- Refused wildcard CORS origins while credentials are allowed
- Validated image URLs in the Steam about-HTML sanitizer and sanitized comment IDs in missing-auth logs
- Rejected reaction proxy bodies before the origin and auth gate, enforced pinned-socket connect timeouts, and rebuilt HTTPS URIs from raw components
- URL-decoded WebSocket handshake query values before validation

## [2.1.1] - 2026-11-27

### Changed

- Round and presence state are explicit state machines: a round moves through opening, submitting, graded or rejected, and presence through idle, connecting, live or reconnecting, with the transitions documented in `docs/state-machines.md`

## [2.1.0] - 2026-11-10

### Added

- Profile pages show an all-time perfect-days count, using the same definition as the perfect-days leaderboard

### Changed

- Profile stats and streaks come from SQL aggregates over the full guess history instead of loading a player's entire career, and only the 365-day display window is fetched for the day list
- Leaderboard streaks are computed as trailing runs in SQL, so a refresh returns one row per active player instead of one row per played day

### Fixed

- A profile streak longer than the 365-day history payload no longer renders truncated on the performance card
- Leaderboard streaks longer than 401 days are no longer truncated
- A failed auth check returns 5xx instead of showing the user as signed out
- Frontend-only builds skip the backend manifest check, and the OG card keeps its rank import
- pnpm is pinned to 10.33.2 so Railpack's bundled mise can resolve its release asset

## [2.0.0] - 2026-10-23

### Changed

- Perfect-day rankings and the PERFECT_DAY achievement now count only days where every generated round was answered with an exact hit; days still in progress no longer count
- The leaderboard materialized-view bootstrap repairs an invalid unique index and falls back to a non-concurrent refresh instead of leaving leaderboards frozen
- Hardest-games and perfect-days refreshes evict only their own cache keys, so weekly, monthly and season achievement aggregates keep their full TTL
- Case-insensitive developer, publisher, genre and category lookups use the lower() indexes, and the scheduler and cache definitions are table-driven
- Removed unused leaderboard avatar blurdata and spotlight aggregates

### Fixed

- Blurhash placeholders survive a details refresh, and an encode that cannot be saved now fails the job instead of reporting success
- Season awards resolve the same season identifier as the season detail route after a backfill renumbers seasons
- Daily average score cards require five distinct players, not five guesses
- Logout relays the client IP so token revocation is not rate-limited, and a failed revocation is logged
- Removed the route-level prerender from the cached GET proxies, so a deploy can no longer bake an upstream 404 or 502 into the route
- The archive month endpoint returns 400 instead of 500 for an out-of-range month
- Comments stay locked until the current pick set is complete, a mid-token mention no longer leaves text behind, and a draft survives a pending post
- Round pages keep the presence provider mounted when today's date cannot be loaded, and a raced presence send wrapper is released
- Reaction-picker options have accessible names for screen readers
- Profile charts use the server's UTC date, removing hydration mismatches around midnight
- OG profile cards omit the rank badge when the leaderboard is unavailable instead of showing Rookie and Top 100%
- Archive day links use client-side navigation, and llms.txt reports the real 5/3/1 scoring and stack versions
- `NEXT_PUBLIC_API_DOMAIN` is normalized once, so a trailing slash no longer breaks API, websocket and Steam-login URLs
- The monitoring quickstart creates the external Docker network, in the compose file and both READMEs

### Removed

- Removed the unused `/api/review-game/today/details` endpoint and the unreachable `/api/review-game/today` Next.js proxy
- Removed the `DB_POOL_*` environment aliases; use Spring's `SPRING_DATASOURCE_HIKARI_*` names
- Removed the unused `useServerGuesses` disabled option; the two comment-mutation proxies now share one helper

### Security

- Screenshot links accept only http(s) URLs, so a data-driven `javascript:` URL can no longer become an anchor href
- pnpm refuses package versions younger than seven days, with the already-locked versions exempted

## [1.20.6] - 2026-10-22

### Changed

- Moved the frontend toolchain to Node 24 and pnpm 12, and bumped happy-dom

## [1.20.5] - 2026-10-22

### Fixed

- Graded a guess from the answer recorded on the pick, so a later Steam review-count refresh can no longer score a round against a different bucket than the one its result and the archive show
- Stopped "Reset all archive progress" from deleting today's live results, and kept the current day out of archive resets
- Let comment lists follow the route's own Cache-Control again: archived comments no longer linger past the freshness window, and live lists keep their 30-second window
- Reported a failed seasons list as an error instead of "No completed seasons yet", and kept the last leaderboard table when a refresh fails
- Treated a missing Steam price as unknown instead of "Free to play"
- Rejected zero-padded round URLs like `/01` instead of silently rendering round 1
- Stopped the activity heatmap from marking days that have not happened yet as "No play"
- Kept the perfect-days "last updated" time out of the prerendered HTML, removing the hydration mismatch for visitors outside the server's timezone
- Redirected logout with 303, so reload or Back no longer replays the logout POST
- Showed a real message when a reaction is rejected, for example by the rate limit, instead of silently doing nothing
- Bounded the footer, how-to-play, OG, page and action fetches so a stalled backend fails in ten seconds, and sized the profile rate limit for the Next server's shared bucket
- Pruned presence sessions that exceed the send limit, serialized the per-IP counter, clamped over-long Steam app names so one bad row cannot wedge the ingest cursor, and applied the Steam response cap on the error path

### Changed

- Saved an app-list page in one transaction instead of one per app, bounded the leaderboard streak query to 400 days, and computed the global hit rate on the server instead of downloading the whole board per profile view
- Made user writes column-scoped and removed the merge-based bootstrap, so a concurrent login can no longer undo a logout
- Rejected unknown achievement timeframes with 400 and removed the inert `@Validated` annotations
- Bound the CORS allow-list to `CORS_ALLOWED_ORIGINS`, failing fast on an empty value
- Removed dead code: job lifecycle logging now lives in one Quartz listener, and unused props, SWR cache surgery, badge state and backend sample payloads are gone

### Security

- Rejected script and style nodes in the Steam about-HTML allowlist, closing a stored-XSS gap
- Extended the SSRF guard to NAT64 and 6to4 literals, including the RFC 8215 local-use prefix
- Gated the Steam login callback's token exchange on the trusted-origin policy

## [1.20.4] - 2026-10-21

### Fixed

- Recorded each day's pick answer when it is generated, so archive answers, per-user history and always-pick scores no longer drift when Steam review counts change later
- Kept the shared review-game cache bounded: bulk details ingestion clears it once per batch, empty archive months and canonical season IDs no longer mint keys, and the all-time achievement stats have their own cache
- Validated completion against the games actually served, so stale stored rounds after a pick regeneration can no longer unlock comments, hide the Share button or leak into shared scores
- Restored archive progress: resets reach mounted round cards, signing in no longer wipes locally saved archive days, and share completeness merges stored and server results
- Fixed the theme and font toggles when site data is blocked, and the theme choice persists across reloads again
- Made the performance cards honest: an empty rolling window shows "No data" instead of 0%, the heatmap no longer averages daily averages, bucket bars render at full opacity, and season ranks and recap links meet AA contrast
- Pinned server-rendered dates and prices to en-US, closed the 45–59 second "0m" gap, and pinned the season countdown locale
- Returned an error instead of a 404 when archive or season data is unavailable upstream, and treated a malformed archive date as not found
- Bounded the remaining page prefetches, moved the remaining API proxies onto the shared helper so a stalled backend fails in 10 seconds, and typed the leaderboard page data
- Monitoring and ingestion: daily-picks gauges read shared state and seed at startup, the avatar job writes only the blurhash columns, the bulk details upsert is transactional and clears the cache once, and OpenID verification has a response timeout
- Kept Steam pick selection and lock waiters outside the database transaction, with a single-flight guard so a rollover does not repeat the selection
- Closed two rate-limit gaps: percent-encoded paths can no longer bypass the limiters, and the three per-path filters are one rule list

### Changed

- Centralized weak-ETag generation in Etags and let Spring MVC answer conditional 304s from the cached 200
- Collapsed leaderboard materialized-view refresh into one type-driven method, made DomainCacheEvictor the only review-game cache writer, and removed dead helpers and routes
- Removed the server-side guess prefill from the home round page and the stale cookie read from the root layout, restoring ISR for pages that declare revalidate

### Security

- Screenshot lightbox captions render Steam-provided text as text, not HTML
- Both server actions and every bearer-token route handler gate on the trusted backend origin
- Log handlers no longer echo client-controlled values, preventing forged log lines

## [1.20.3] - 2026-10-19

### Fixed

- Fixed the achievement average time being converted twice — leaderboard times are now formatted in UTC only
- Fixed the frontend production build failing in environments that set `NODE_ENV=production` (the test suite no longer inherits deployment environment variables)

## [1.20.2] - 2026-10-18

### Fixed

- Fixed share/social cards failing on every request — the card is now rendered by a route handler, with correct guess-bucket ordering and play links built from the site's own origin
- Fixed trailer playback by preferring the most compatible stream and resetting the player whenever a game slide is detached
- Fixed low-contrast button, chip and tier-label fills so every action stays readable in both themes and after a link has been visited
- Fixed modal cards: clicking their padding no longer closes the dialog or drops a pending guess, and arrow-key navigation is only paused by true modal dialogs
- Fixed the sitemap: it now follows the live archive, warns when archive data is unavailable, and never advertises noindex routes
- Fixed season back-fill numbering order, refused non-covering and future-dated back-fills with a clear 400, and added the seasons date-window uniqueness constraint
- Fixed presence reconnecting from hidden tabs, stopped pruning sessions that are still open, and serialized presence sends
- Fixed the archive page reading local storage during render and the offline archive failing to notify stored-day listeners
- Fixed the stats and leaderboard tables to share one refreshed-JSON fetcher, keyed rows by Steam ID, kept the score cache free of client-supplied input, and bulk-loaded always-pick review counts
- Fixed guess grading to use one bucket-membership rule and to pair a guess's label with its own response, and closed a duplicate-guess race that could poison the handler's transaction
- Fixed guess responses leaking into the next round — a submission is now scoped to the round that started it — and the app-detail cache is evicted only after the ingestion transaction commits
- Fixed @-mention insertion in comments to insert at the live caret, and picker pop-ups now return focus to their trigger on Escape without ever stealing it from elsewhere
- Fixed all backend JSON API routes to share one proxy helper with bounded timeouts and cache-key rules, and malformed reaction bodies now answer 400 instead of 502
- Fixed the hit-rate card showing a fabricated 0% — an empty measurement window now shows "No data"
- Fixed the avatar blurhash pipeline (persisted screenshot cursor, missing results treated as skips, a reachable batch-limit log) and the perfect-day name join/split
- Fixed the next-challenge line rendering with an unparseable timestamp, the welcome-back spotlight's skipped-day count, and the error boundary's missing props
- Fixed Spring MVC client errors being reported as 500s, admin path matching, server timezone header validation, and the client IP relay on the layout's auth check
- Fixed monitoring: ports bind to loopback, the Prometheus lifecycle endpoint is off, and the documented image/data-path environment variables are wired
- Fixed Docker build hygiene (`.dockerignore` patterns matching at any depth, the image building with the pinned Gradle wrapper and shipping a JRE runtime, exposed port declared in the stage that uses it) and the local DB setup script's commented-out SUPERUSER grant

### Changed

- Provisioned the nine Grafana dashboards from the compose stack and kept a single copy of the Prometheus entrypoint and template
- Reintroduced Flyway with a baseline captured from production and schema validation in production
- Unified the duplicated plumbing: one fixed-window counter for request limiters, one CORS origin parser, one current-user resolver, one season factory, one trusted-origin gate, and one weak-ETag helper for the API controllers
- Switched rounded UI to squircle corners site-wide
- Replaced the duplicated /season route with a redirect, replaced the fake mention listbox with a labelled button group, and surfaced archive failures in the comment UI
- Deleted dead code across the backend and frontend: unused configuration, collection joins from a hot entity graph, an unreachable security matcher, a redundant stored-day event, unused share/result component props, the unreachable metadata on the review-guesser entry route, skeleton/sticky-header/duplicate-selector CSS, an unused chart gradient, Suspense wrappers, six unused API proxy routes, and more
- Updated dependencies (Spring Boot minor group, Caffeine, frontend packages)

### Security

- Hardened the outbound-fetch guard against IPv4-translated, reserved, and IPv4-compatible IPv6 literals, shared the IPv6-loopback check, removed a tautological TLS hostname verifier, and stopped leaking the pinned socket when TLS setup fails
- Kept Steam-provided movie names out of Fancybox's HTML caption path
- Gated WebSocket tickets and logout behind one trusted-backend-origin check, rejected cross-site logouts before clearing the session, recorded the logout token cutoff even when the user row is missing, and routed every Steam sign-in CTA through one helper so all include the CSRF state check
- Moved CORS handling into the security chains, keyed the metrics guard on its credentials with a fail-closed app chain, and capped the Steam API response body instead of buffering it unbounded
- Required the datasource password to be provided instead of falling back to a committed default, and gave the admin HTTP fixtures the token their endpoints require

## [1.20.1] - 2026-08-27

### Fixed

- Fixed API routes serving backend error payloads as if they were successful responses; upstream errors now pass through with their original status and body
- Fixed server actions being callable without a session by gating them on the server-side Steam session before any privileged work
- Fixed cached guess results potentially carrying over between accounts by including the signed-in Steam ID in the client cache key and clearing stale entries when the identity changes
- Fixed WebSocket ticket issuance happening on a GET request; it now uses POST so page loads can't accidentally mint tickets
- Fixed embedded JSON-LD data being injectable into page scripts; it is now HTML-escaped before serialization
- Fixed a midnight timer in the streak card that could fire after leaving the page, and video player setup the React Compiler couldn't optimize
- Fixed unsafe parsing of locally stored round snapshots (now throw-safe with shape validation)

### Changed

- Renamed the "not signed in" warning preference from a cookie to local storage, so it no longer involves client-side cookie writes
- Converted the sign-in warning, confirmation, and round-result popups to native HTML dialogs, restoring proper focus handling, Escape support, and screen-reader semantics
- Optimized all images through Next.js image handling, including game description artwork from any Steam CDN host
- Split the round and game info screens into smaller components and simplified state handling across guessing, comments, and reactions for fewer redundant re-renders
- Removed unnecessary manual memoization now that the React Compiler handles caching automatically
- Deleted unused leaderboard components

### Security

- Enabled pnpm supply-chain protections: new package versions must be published for at least 7 days before installation, provenance trust can't weaken between releases, and transitive dependencies can't come from git/tarball sources

## [1.20.0] - 2026-08-03

### Added

- Added a tooltip that shows who reacted when hovering over a comment's reaction emoji, with an overflow note when there are more reactors than fit

## [1.19.0] - 2026-08-03

### Added

- Added day comments with emoji reactions, letting signed-in players discuss and react to each day's games once they've finished all rounds
- Added @mention autocomplete in the comment composer to search for and tag other players
- Added day-game chips in the comment composer to quickly insert links to that day's games
- Added a "yesterday's top comment" spotlight alongside the player spotlight

### Fixed

- Unified avatars across the header, leaderboards, "playing now", and comments into one consistent style, and fixed leaderboard rows not being vertically centered
- Fixed a hydration error on the leaderboard caused by a timezone/locale mismatch between server and client
- Fixed comment composer alignment, reaction popover stacking order, and the archive reset row layout
- Fixed avatars below 40x40 showing a Next.js blur-placeholder warning

### Changed

- Added intraday refresh triggers for the Perfect Days, Hardest Games, and Season leaderboards so they update more frequently throughout the day
- Stopped preloading archive pages from the Perfect Days and Hardest Games leaderboard tabs to reduce unnecessary requests

## [1.18.1] - 2026-07-24

### Fixed

- Fixed the perfect-days test to mock BACKEND_ORIGIN so it doesn't depend on a live backend API
- Swapped the order of "Hardest Games" and "Perfect Days" tabs in the leaderboard navigation for consistency

## [1.18.0] - 2026-07-24

### Added

- Added the "Perfect Days" leaderboard showing players who scored 25/25 in a single day, with date, games list, and avatar support

## [1.16.0] - 2026-07-14

### Added

- Folded the "Hardest Games" page into the leaderboard as a new sortable tab, ranking Steam games by lowest average score with deception metrics
- Added shorter redirect URLs (`/rg`, `/rg/lb`) for the review guesser and leaderboard pages

### Fixed

- Fixed the leaderboard toggle button not spanning both columns correctly on mobile

## [1.15.2] - 2026-07-14

### Fixed

- Fixed the Docker healthcheck pointing at the wrong port and using invalid syntax, which was causing production deployments to be rolled back as "unhealthy"

## [1.15.1] - 2026-07-14

### Fixed

- Fixed the season summary's "busiest day" highlight sometimes coming back blank when the busiest day had no average score — it now falls back to the day with the next-highest player count

### Changed

- Strengthened the "other players now" round presence feature against abuse with connection rate limiting and stricter WebSocket authentication

## [1.15.0] - 2026-07-13

### Added

- New "Hardest Games" page ranking Steam games by lowest average score, with deception metrics showing whether players tend to over- or under-guess review counts, and which review bucket is most frequently missed

### Fixed

- Fixed the "other players now" avatar row overlapping or misaligning on narrow phone screens with 5+ concurrent players
- Fixed the guess-header column layout breaking on slightly wider phone screens (around 420px)

## [1.14.0] - 2026-07-12

### Added

- A live "playing now" indicator now appears on the guess card and round result, showing how many other players are viewing the same round in real time, along with the avatars of other online players — visible to everyone, whether or not you're signed in

## [1.13.1] - 2026-07-10

### Changed

- Renamed the "Open in Steam" button to "View on Steam" for clarity

### Fixed

- Player Spotlight highlights now rotate more reliably in smaller player pools, so the same highlight type shows up less often

## [1.13.0] - 2026-07-09

### Added

- After submitting the last round of the day (or the last round of any archived day), a "Random archived round" link now appears so you can keep playing instead of hitting a dead end — it jumps straight to the guess card of a random past day

## [1.12.3] - 2026-07-08

### Fixed

- Player Spotlight no longer lets the same type of highlight (e.g. "on a hot streak") repeat several days in a row — recently-featured highlight types now sit out for a few days so a wider variety of stories gets shown

## [1.12.2] - 2026-07-04

### Fixed

- Player Spotlight no longer picks players who played only a handful of rounds recently but were otherwise inactive — it now requires genuinely active play (at least 35 rounds in the last 2 weeks), not just having played on one day

## [1.12.1] - 2026-07-03

### Fixed

- On the "How to Play" page, achievement icons now lead each entry, matching the Player Spotlight list, instead of trailing inside the description text

## [1.12.0] - 2026-07-03

### Added

- A new "How to Play" page explains the full game: the review-bucket guessing loop, scoring, streaks, leaderboards and seasons, all achievements, and every Player Spotlight highlight — linked from the footer and from a "How to play?" link next to the guess buttons on the round page

## [1.11.0] - 2026-07-02

### Added

- A "Player Spotlight" box now appears on round 1 of each day, highlighting one active player with a good-vibes story — an active streak, a personal-best day, nailing the day's toughest round, a comeback after a break, steady improvement over the month, or a milestone
- Player profiles now show a history of the Spotlight appearances that player has had

## [1.10.0] - 2026-07-01

### Added

- The leaderboard period switcher (Today / Weekly / Season / All-time) now has a highlight that smoothly slides to the selected period instead of the highlight jumping instantly — the animation is disabled automatically if you have "reduce motion" enabled

### Changed

- Raised the minimum number of rounds a player must have played to qualify for achievements, so achievement standings better reflect consistent participation

## [1.9.7] - 2026-06-17

### Changed

- Reverted the round page's rendering back to the stable v1.8.0 approach: the daily round is server-rendered on each request (with your already-submitted guesses preloaded), replacing the recent client-side fetch experiment that loaded the round less reliably

## [1.9.6] - 2026-06-17

### Fixed

- The daily round no longer sits on "Loading today's round…" for several seconds before the game appears — the round now loads its data directly in the browser and shows a brief skeleton instead
- Submitting a guess now always shows the full result (your pick vs. the actual bucket, the review count, and points earned) instead of a near-empty "Hit/Flop" panel

### Changed

- Round pages now fetch today's puzzle fresh in the browser on each visit rather than serving a server-cached copy, so you always see the current day's round — this removes the cached-round staleness and self-healing workarounds added in 1.9.1–1.9.5

## [1.9.5] - 2026-06-16

### Fixed

- Closed a narrow gap in the midnight rollover where an empty "today" round could briefly be cached before the day's puzzle finished generating — empty rounds are no longer cached, so only a fully-ready round is ever served
- Generating the day's picks now reliably clears the cached round (only after the new picks are committed), guaranteeing the fresh puzzle is served immediately instead of a previously cached one

## [1.9.4] - 2026-06-16

### Fixed

- The daily round and leaderboards no longer get stuck showing yesterday's puzzle after the midnight (UTC) rollover — "today" is now resolved consistently in UTC and cached per day, so a stale round can no longer be served once a new day begins

## [1.9.3] - 2026-06-16

### Changed

- Removed two unused backend dependencies (`spring-boot-starter-data-rest` and `spring-boot-starter-security-oauth2-client`), reducing classpath size and eliminating unnecessary autoconfiguration

### Fixed

- Backend unit tests for `AuthController` now compile and pass after the controller gained a `UserRepository` constructor parameter

## [1.9.2] - 2026-06-16

### Fixed

- An already-answered round no longer briefly flashes the guess form before swapping to your result — the round now shows a placeholder until it knows whether you've answered, then settles directly on the result or the guess form
- For signed-in players, the result shown for a round now reflects what was actually saved to your account, so a guess made while logged out no longer hides the guess form after you sign in

## [1.9.1] - 2026-06-16

### Fixed

- The daily game no longer shows the first visitors after midnight yesterday's round — a stale round now refreshes itself to today's puzzle automatically, and guessing is paused until it does, so submissions no longer fail with an error

## [1.9.0] - 2026-06-15

### Added

- The site header now shows your Steam avatar next to "Profile" once you're signed in

## [1.8.3] - 2026-06-14

### Fixed

- Revisiting an already-answered round no longer causes the page to jump as the result replaces the guess card — the area now reserves a consistent height across mobile, tablet, and desktop

## [1.8.2] - 2026-06-14

### Added

- Automated weekly Dependabot dependency-update PRs for the backend (Gradle/Spring Boot)

## [1.8.1] - 2026-06-14

### Changed

- Round-to-round navigation is now instant — each round is served as a cached, prefetchable page and the next round preloads when you hover a guess button, so switching rounds no longer flashes a loading skeleton
- Shared game/round data is cached for faster loads, while per-user data (your sign-in state and guesses) is never cached

## [1.8.0] - 2026-06-14

### Added

- The sign-in reminder now appears before every round (previously only the first), with an "Ignore this warning" option that permanently dismisses it

### Fixed

- Players whose session ended mid-game (for example after a deployment dropped their login) were silently switched to anonymous play while the header still showed them as signed in, so their guesses stopped counting toward the leaderboard without any indication — the game now detects this, updates the header, and shows a clear notice that you've been signed out and the result was not saved

### Changed

- Sign-in status is now re-checked when you return to the tab or move between rounds, so the header reflects your real session instead of a stale logged-in state
- Added a frontend unit-test suite (Vitest) covering scoring, formatting, storage, and authentication logic

## [1.7.13] - 2026-06-12

### Changed

- Upgraded Spring Boot from 4.0.5 to 4.1.0

## [1.7.12] - 2026-06-12

### Fixed

- Fixed dark mode being lost on leaderboard page refresh — theme preference is now stored in a cookie so the server renders the correct `data-theme` on the initial HTML, preventing a flash of light mode on fully SSR'd pages

## [1.7.11] - 2026-06-08

### Changed

- Visual polish pass: frosted-glass backdrop blur on the fixed header, animated shimmer on skeleton loaders, satisfying press/hover states on guess buttons, layered card shadows, leaderboard row hover highlight, subtle gradient depth on genre pills, and improved hover lift on footer icon buttons

### Fixed

- Removed the persistent right-side gutter that `scrollbar-gutter: stable` added to all pages
- Fixed horizontal layout shift (wiggle) on leaderboard pages when the scrollbar appears or disappears as data loads
- Fixed horizontal layout shift when opening the screenshot lightbox — the fixed header now correctly compensates for the scrollbar disappearing via FancyBox's `--f-scrollbar-compensate` variable
- Fixed missing top gap between the game hero section and the navigation bar

## [1.7.10] - 2026-06-07

### Fixed

- Footer version display simplified to a single `vX.Y.Z` — the separate "Frontend / Backend" labels were redundant since both are always the same version

## [1.7.9] - 2026-06-07

### Changed

- The season countdown in the footer ("X days left in season") now links directly to the current season's detail page

## [1.7.8] - 2026-06-07

### Fixed

- Docker build no longer breaks when the backend version is bumped — the Dockerfile now copies the jar by wildcard and runs it as `app.jar`, so `Dockerfile.coolify` never needs touching on future releases

## [1.7.7] - 2026-06-07

### Changed

- Footer now shows the current frontend and backend version numbers
- Internal refactors with no behaviour change: backend origin constant centralised in one utility; `PerformanceSection` interface made honest (accepts pre-flattened rounds); `RoundShareSummary` pass-through removed; Steam OpenID helpers extracted to a testable utility class; effective-response fallback logic extracted to a pure function

## [1.7.6] - 2026-06-07

### Changed

- Internal refactors with no behaviour change: `RoundResult` / `StoredDay` types are now imported from their canonical location rather than redeclared in two components; award-metric formatting and placement-tier logic each consolidated to a single shared utility; `ordinal` moved to `lib/format`; UTC "today" anchor centralised in `GameDate`; `SeasonController` view-building extracted into a dedicated `SeasonResponseMapper`

## [1.7.5] - 2026-06-07

### Changed

- Achievements table now uses the same visual style as the regular leaderboard — consistent row layout, avatar size, name link treatment, and horizontal scroll behaviour

## [1.7.4] - 2026-06-07

### Changed

- Internal refactors with no behaviour change: bucket-label parsing, guess-stat aggregation, and streak calculation each centralised in one domain class; achievement-awarding loop in `StatisticsService` collapsed from seven duplicated blocks to a single driven pattern; `LeaderboardTable` achievements section extracted into a standalone `AchievementsTable` component backed by a shared `lib/achievements.ts` utility

## [1.7.3] - 2026-06-07

### Fixed

- Guesses from a previous set of daily rounds no longer appear on the new games when the day's picks are regenerated — submitted results are now matched to the current pick both in the browser and at the `/my/today` API, instead of being keyed only by round number

### Changed

- Internal refactors for maintainability, with no change to behaviour: authentication-token extraction is now handled by a single resolver (`@CurrentUser`), cache eviction is centralised in one module, daily-pick generation is split into focused steps, the round scoring formula is shared rather than duplicated, and arrow-key round navigation moved into a reusable hook

## [1.7.2] - 2026-06-07

### Fixed

- Leaderboard pages now render fully server-side with data baked into the HTML — the loading skeleton no longer appears on initial page load
- Frontend SWR poll intervals and Next.js API route cache TTLs are now aligned with backend Caffeine cache TTLs (60 s for today, 10 min for weekly/season/all-time), eliminating redundant backend requests
- All-time and monthly leaderboard API routes were incorrectly bypassing the Next.js cache (`force-dynamic`); they now use a 10-minute ISR TTL matching the backend
- Profile page was missing a top gap between the fixed header and the page content

## [1.7.1] - 2026-06-02

### Fixed

- Stale daily rounds are no longer served from caches — live round endpoints now use shorter, revalidating cache lifetimes, and logging in or out explicitly refreshes the cached round data
- Per-user responses (your guesses and token validation) can no longer be stored by shared/CDN caches, so one player's data is never served to another
- Conditional `304 Not Modified` responses are no longer cached and replayed to requests that did not send a matching ETag

### Changed

- Upgraded Next.js
- Hardened npm against supply-chain attacks via `.npmrc` settings

## [1.7.0] - 2026-05-16

### Added

- Host metrics via a `node-exporter` sidecar in the monitoring stack — CPU, memory, load, disk usage/IO, network, file descriptors
- Container metrics via a `cAdvisor` sidecar — per-container CPU/memory/network/filesystem IO, restarts, OOM events
- PostgreSQL metrics via a `postgres-exporter` sidecar — connections vs `max_connections`, transactions, deadlocks, cache hit ratio, rows fetched/inserted/updated/deleted, database size, longest-running query
- Domain instrumentation in the backend — Steam API request rate and latency by endpoint/outcome, dedicated 429 rate-limit counter, rate-limiter wait time, ingestion coverage and freshness gauges, daily-pick generation success/size, authenticated-guess counter by correct/incorrect
- Four new Grafana dashboards: `Steam5 — Infra (host)`, `Steam5 — Infra (containers)`, `Steam5 — PostgreSQL`, `Steam5 — Domain`
- Prometheus alert rules in `monitoring/prometheus/alert_rules.yml` covering backend down, 5xx rate, Quartz job failures, daily-picks missing, HikariCP saturation, Steam API rate-limiting, host disk/memory, Postgres connections and deadlocks (visible in Prometheus UI; no Alertmanager wired up yet)

### Changed

- JVM dashboard now shows process CPU usage, process uptime, and open vs max file descriptors
- HTTP-server dashboard now shows scrape-target up status, 5xx rate, 5xx ratio, and a 5xx-by-URI table
- HikariCP dashboard now shows average connection creation time and max acquire/usage/creation times
- Prometheus config template now declares `rule_files` and additional scrape jobs (`node`, `cadvisor`, `postgres`)
- Monitoring README documents the new exporters, alert rules table, env vars, and a Postgres exporter setup section with the `pg_monitor` SQL snippet

## [1.6.0] - 2026-04-20

### Added
- Enabled Umami session replay by default via `recorder.js` with `data-sample-rate`, `data-mask-level`, and `data-max-duration` attributes
- Support overriding the Umami base URL via `NEXT_PUBLIC_UMAMI_URL`; session replay tunables via `NEXT_PUBLIC_UMAMI_SAMPLE_RATE`, `NEXT_PUBLIC_UMAMI_MASK_LEVEL`, and `NEXT_PUBLIC_UMAMI_MAX_DURATION`

## [1.5.1] - 2026-04-14

### Added

- Flops column in the season leaderboard table, showing zero-point rounds per player

## [1.4.1] - 2026-04-13

### Fixed

- Average points per round position chart on the profile page no longer starts at R2; fixed off-by-one error where the
  already 1-based `roundIndex` was incorrectly incremented again in the frontend
- Best & worst bucket callout and accuracy-by-bucket bar chart on the profile page are now fully responsive; replaced
  fixed-size SVG layouts with native HTML/CSS flexbox that reflows correctly on narrow viewports
- Improvement trend chart now shows concrete context: subtitle with round counts ("First 10 vs last 10 of 30 rounds"),
  specific "First N" / "Last N" dot labels, and date ranges beneath each data point

### Improved

- Play activity heatmap legend now reads "Avg pts/round: 0 … 5" instead of the vague "Less / More"; added a subtitle
  explaining color intensity and native hover tooltips showing the exact date and average on each cell

### Removed

- Perfect days card removed from the profile performance section (leaderboard achievement is unaffected)

## [1.4.0] - 2026-04-13

### Added

- `/llms.txt` route following the [llmstxt.org](https://llmstxt.org/) proposal, helping LLMs understand the site

## [1.3.4] - 2026-04-13

### Fixed

- Profile page no longer overflows horizontally on mobile; added proper overflow containment to CSS grid containers, performance chart cards, and award grid

## [1.3.3] - 2026-04-12

### Fixed

- Removed dead profile link from the "Profile Stats Expanded" news post

## [1.3.2] - 2026-04-12

### Fixed

- Best & worst bucket callout now requires at least 20 rounds per bucket, filtering out price ranges from the original
  bucket setup that lack sufficient data for a meaningful comparison

## [1.3.1] - 2026-04-12

### Fixed

- "Points by round" chart now correctly shows individual dots for each round within a day; previously R1/R2/R3 on the
  same date were drawn on top of each other and appeared as a single point
- "Recent performance" heading now sits outside the card grid, matching the visual style of the "Season awards" section

### Added

- News post announcing the seven new profile performance charts

## [1.3.0] - 2026-04-12

### Added

- Calendar heatmap showing 365 days of play activity with color intensity by average points earned
- Round position chart showing average points scored per round position (R1, R2, R3)
- Day-of-week chart showing average points by day of the week (Mon–Sun)
- Improvement trend card comparing early vs recent round averages with a directional indicator
- Perfect days counter showing how many days all rounds scored maximum points, with a circular progress ring
- Guess bias badge summarising whether the player tends to overshoot or undershoot the actual price range, with a
  stacked breakdown bar
- Best and worst bucket callout highlighting the price ranges with the highest and lowest hit rates

## [1.2.5] - 2026-04-12

### Fixed

- Outcome mix chart (Too High / Too Low) now compares bucket labels numerically instead of lexicographically, fixing
  misclassification for high-count buckets like "2001–10000" vs "10001–50000"
- Current daily streak now correctly resets to 0 when the player's last play date is more than one day ago; previously
  it showed the last trailing run regardless of how long ago it ended

### Changed

- Points-by-round chart x-axis now uses proportional calendar positioning so gaps in play days are visible as gaps in
  the chart; date labels show real dates (e.g. "Apr 1 → Apr 15 → Apr 30") instead of "older / mid / newer"
- Hit-rate comparison card label updated to "All players (all‑time)" to accurately reflect that the global baseline uses
  all-time data while the user's bar shows only the last 30 days

## [1.2.4] - 2026-04-12

### Fixed

- Fixed invalid heading hierarchy in the game-info section: "Technical Info" was incorrectly marked as `<h2>` (same
  level as the section title); changed to `<h3>`

## [1.2.3] - 2026-04-12

### Fixed

- `POST /api/admin/seasons/{id}/finalize` now returns HTTP 409 Conflict if the season is already finalized, preventing
  accidental re-finalization that would delete and recreate all awards
- `AdminTokenFilter` now logs a startup warning when `ADMIN_API_TOKEN` is not configured (mirrors the JWT secret
  validation pattern)
- Steam login callback now validates that the backend response contains both `steamId` and `token` before setting the
  session cookie; a malformed response now redirects to an error page instead of silently setting the cookie to
  `"undefined"`
- Public profile endpoint (`/api/profile/{steamId}`) now caps the `days` history at the most recent 365 days, preventing
  unbounded responses for long-tenured players

## [1.2.2] - 2026-04-12

### Fixed

- `GET /api/review-game/my/history` no longer loads the entire guesses table into memory; now queries only the
  requesting user's rows via a dedicated indexed query
- `GET /api/review-game/my/history` returns HTTP 400 instead of 500 when `from`/`to` query parameters contain an invalid
  date format
- All-time leaderboard streak now shows the correct active streak for users who have not yet played today (one-day
  grace: yesterday counts as today for streak continuity)
- Removed unreachable code path in `SeasonFinalizerJob` that could never fire because `ensureSeasonForDate` guarantees
  the current season covers today

## [1.2.1] - 2026-04-12

### Changed

- Logout response now includes `Clear-Site-Data: "cookies"` header for a broad, spec-compliant cookie sweep on Chrome
  and Firefox; the explicit `Set-Cookie: s5_token=; maxAge=0` is kept as a fallback for Safari

## [1.2.0] - 2026-04-12

### Security

- Fixed SSRF vulnerability: OpenID assertion verification now always uses the hardcoded Steam endpoint, ignoring any
  attacker-supplied `openid.op_endpoint` parameter
- Fixed open redirect: the `redirect` parameter on the login endpoint is validated against the trusted frontend origin
  before use
- Added login-CSRF protection via a random state nonce (`s5_state` cookie) generated by the login button and verified in
  the callback
- JWT tokens are now passed via `Authorization: Bearer` header instead of URL query parameters, preventing token
  exposure in server access logs and browser history
- Admin token comparison is now constant-time (`MessageDigest.isEqual`) to prevent timing-oracle attacks
- Added per-IP rate limiting (60 req/min) on all `/api/auth/**` endpoints via `AuthRateLimitFilter`
- JWT secret is validated at startup: the application refuses to start if the secret is shorter than 32 characters, and
  logs a warning if the well-known default value is detected

### Changed

- User profile enrichment (Steam `GetPlayerSummaries` API call) now runs asynchronously, removing it from the login
  response critical path
- `SteamUserService` now uses the Spring-managed `ObjectMapper` bean instead of a bare `new ObjectMapper()` instance
- `HttpClient` for OpenID verification is now a reused static field instead of being constructed on every login callback
  request
- `AUTH_JWT_SECRET` environment variable documented in `.env.example` and wired into `application.yml`

### Fixed

- Pinned explicit versions for `caffeine`, `jjwt`, and `springboot4-dotenv` dependencies in `build.gradle.kts`
- Removed unreachable `createdAt` null-check in `SteamUserService` and redundant field initializer in `User` entity

### Documentation

- Added comprehensive `AUTHENTICATION_FLOW.md` covering the full Steam OpenID 2.0 flow, JWT internals, cookie mechanics,
  CSRF protection, rate limiting, and verification examples with Mermaid sequence diagrams

## [1.1.1] - 2026-04-11

### Changed

- Updated Spring Boot to 4.0.5
- Removed hardcoded dependency versions in favor of Spring Boot BOM management

## [1.1.0] - 2026-04-11

### Added

- Monthly archive endpoint and frontend integration for game picks
- Leaderboard layout with dynamic headers and toggle navigation
- Keyboard navigation for round switching (arrow keys)
- Scroll to top on round change
- View transitions for page navigation
- Enhanced scoring display with round points and result dialogs
- Improved guess submission UI with helper text
- DataSourcePoolLoggingConfig for HikariCP connection pool logging
- Database query performance improvements and repository indexing

### Fixed

- Auth login modal no longer fires on every round for unauthenticated users (only round 1)
- Backend and frontend stability fixes
- Dotenv dependency in Gradle build
- Previous round link condition in result actions
- Privacy Policy content updated for clarity and compliance

### Changed

- Upgraded to Gradle 9
- Improved leaderboard and round result component layouts and responsiveness
- Streamlined and simplified scoring logic
- Updated database connection pool settings
