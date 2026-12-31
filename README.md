# teramera

**Money between friends, split fairly and settled simply.**

teramera is an expense-splitting app for friends — create groups, add expenses any way you like (equal, exact, percent, shares), pay from multiple people, include only who's involved, and settle up with fewer payments thanks to debt simplification.

- **Android app**: Kotlin + Jetpack Compose (Material 3), offline-first with Room
- **Backend**: Cloudflare Worker (TypeScript/Hono) + Cloudflare D1 database
- **Auth**: Google Sign-In or email + password (better-auth on the Worker)

## Privacy

- **Privacy policy:** <https://teramera-api.devbulchandani876.workers.dev/privacy>
  (also `/privacy.html`). Public, no sign-in, inline styles only, served under the
  strict page CSP. The text lives in `worker/src/privacy.ts` — update it in the same
  PR as any change to what the app stores.
- **Account deletion:** in-app, profile menu → *Delete account* (calls `DELETE /me`);
  the Worker anonymises the profile, revokes every session and device token, and
  removes groups where the caller was the only member. Shared ledgers keep their
  amounts under a neutral "Deleted account" placeholder so other balances stay right.
- **Distribution:** direct signed APK from the Worker —
  <https://teramera-api.devbulchandani876.workers.dev/teramera.apk>. `/app/version`
  reports the deployed `APP_VERSION_*` and `apkUrl`; the app's update prompt opens
  that download in the browser and Android's own installer handles the update.
  There is no app-store review wait. `storeUrl` is still returned as an alias for
  v0.6.20/v0.6.21 clients.
- **Permissions:** `INTERNET` and `POST_NOTIFICATIONS` only (plus what Firebase adds).
  `REQUEST_INSTALL_PACKAGES` is kept out with `tools:node="remove"` — teramera never
  downloads or installs an APK itself; the browser and Android's installer handle it.
- `docs/privacy.html` only forwards to the Worker's privacy page so the old GitHub
  Pages link does not rot.

## Repository layout

```
app/       Android app (Kotlin, Compose, Hilt, Room, Retrofit)
worker/    Cloudflare Worker API (TypeScript, Hono, D1)
backend/   Legacy Spring Boot API — kept as reference, superseded by worker/
docs/      GitHub Pages site (landing page; the privacy policy is served by the Worker)
opendesign/ Design system + hi-fi mockups (opendesign plugin)
```

## Features

- Sign in with Google or email + password — both work; email/password needs no Google account or Play Services
- Groups with invite links (deep link joins after sign-in; landing page offers the direct APK)
- Add members by email (email invites via SMTP — Gmail app password works, no domain needed)
- Expenses split **equal / exact / percent / shares**
- **Multiple payers** per expense, each with their own amount
- **Per-expense participants** — exclude anyone from a specific expense
- Debt simplification: settle up with fewer payments
- Activity feed, multi-currency amounts (paise-accurate), offline-first with sync
- Update check: the app asks the server whether a newer build exists and opens the **Worker's direct APK download** (it never downloads or installs an APK itself — no `REQUEST_INSTALL_PACKAGES`)

## Getting started

### Android app

The Google OAuth **web client ID** is needed for the "Continue with Google" button (email/password works without it). It is read in this priority order:

1. **User-level** `~/.gradle/gradle.properties` (recommended — survives Android Studio regenerating `local.properties`):
   ```bash
   mkdir -p ~/.gradle
   echo 'google.webClientId=<WEB_CLIENT_ID>' >> ~/.gradle/gradle.properties
   ```
2. **Repo** `local.properties` (only useful if you've stopped Android Studio from regenerating it):
   ```bash
   echo "google.webClientId=<WEB_CLIENT_ID>" >> local.properties
   ```
3. The `GOOGLE_WEB_CLIENT_ID` environment variable (the release CI workflow passes this from a repo variable).

```bash
# 2. Build & install
./gradlew installDebug
```

The app talks to the deployed Worker at
`https://teramera-api.devbulchandani876.workers.dev` (set in
`app/src/main/java/com/example/teramera/core/network/NetworkModule.kt`).
For local backend dev, change `DEFAULT_BASE_URL` to `http://10.0.2.2:8080/`.

### Worker API

```bash
cd worker
npm install
npx wrangler login

# create the D1 database once, then paste its id into wrangler.jsonc
npx wrangler d1 create teramera
npx wrangler d1 execute teramera --remote --file schema.sql

# existing/remote database: add the better-auth tables + migrate legacy Google-era users
npx wrangler d1 execute teramera --remote --file=migrations/20261228_better_auth.sql

# secrets
npx wrangler secret put BETTER_AUTH_SECRET   # 32+ random chars, e.g. openssl rand -base64 32
npx wrangler secret put GOOGLE_CLIENT_SECRET # OAuth *web* client secret (same project as the web client ID)
npx wrangler secret put SMTP_USER           # gmail address
npx wrangler secret put SMTP_PASS           # gmail app password

# deploy
npx wrangler deploy
```

`BETTER_AUTH_URL` and `GOOGLE_WEB_CLIENT_ID` are non-secret Worker vars in
`worker/wrangler.jsonc` (the web client ID is also compiled into the APK). The
Worker runs with `nodejs_compat` and keeps its better-auth tables separate from
the app's `users` profile table.

API runs at `https://teramera-api.<your-subdomain>.workers.dev`.

### Tests

```bash
./gradlew :app:testDebugUnitTest     # Android: split engine, balances, simplifier, auth
cd backend && mvn test               # Spring Boot reference tests
cd worker && python3 smoke.py        # API end-to-end on a throwaway local D1
```

`smoke.py` wipes `worker/.wrangler/state`, applies `schema.sql`, creates real
better-auth users through `/api/auth/sign-up/email` and `/api/auth/sign-in/email`,
starts `wrangler dev` on :8787, exercises auth and every ledger endpoint
(multi-payer, all four split types, edits, settlements, activity, validation) and
stops the server again. Pass `--reuse` to point it at a server you already have running.

## API overview

| Endpoint | Description |
|---|---|
| `POST /api/auth/sign-up/email` | Create an email/password account (auto-signs in) |
| `POST /api/auth/sign-in/email` | Sign in with email + password |
| `POST /api/auth/sign-in/social` | Sign in with a Google ID token (`idToken.token`) |
| `POST /api/auth/sign-out` | Revoke the current bearer session |
| `/api/auth/*` | Other better-auth endpoints (handled by `auth.handler`) |
| `GET /me` · `PATCH /me` | Profile |
| `GET/POST /groups` · `GET /groups/:id/detail` | Groups with balances & simplified debts |
| `POST /expenses` | Create expense — `payments[]` for multi-payer, `participantIds[]` for per-expense members |
| `POST /settlements` | Record a payment (either direction). A payment made from the friend/Settle ledger is applied to the groups that created the debt (oldest first); only a genuinely group-less remainder stays peer-to-peer — notifies the counterparty via FCM |
| `GET /balances` | Friend-level nets for the home screen |
| `GET /users/find?email=` | Find a user to add by email |
| `POST /groups/:id/members` · `/join` · `/invite-email` | Membership & invites |
| `POST/DELETE /devices` | FCM device-token registration |
| `GET /` | Public landing page (direct APK download button) |
| `GET /health` | Unauthenticated JSON health probe |
| `GET /app/version` | Update check → version + `apkUrl` (and `storeUrl` alias for older clients) |
| `GET /teramera.apk` | Signed release APK served from Worker assets (no-store, Android MIME type) |
| `GET /privacy` · `/privacy.html` | Public privacy policy (no auth) |
| `DELETE /me` | Delete the signed-in account (anonymise, revoke sessions) |
| `GET /invite/:groupId` | Invite landing page (deep link → direct APK fallback) |

All expense amounts are integers in **paise** (1 ₹ = 100).

All app endpoints except the public pages require `Authorization: Bearer <session-token>`.
The mobile app obtains that token from better-auth's `set-auth-token` response header
(falling back to the JSON `token` field) — the same shape for Google and email/password.

## Design

The teramera design system (warm cream surfaces, teal `#00848B` + violet `#825EA9`
"tere|mera" two-tone identity, Bricolage Grotesque + Instrument Sans) lives in
`opendesign/design-systems/teramera-product/` with hi-fi mockups under
`opendesign/mockups/`. Preview: `python3 -m http.server 8289` from the repo root,
then open `http://localhost:8289/opendesign/`.

## Status & notes

- v0.6.22 — direct APK updates are back: Worker serves `/teramera.apk`; `/app/version` advertises the deployed build and returns the direct URL to old and new clients (no PhonePe review wait); app update dialogs open the APK download in the browser
- v0.6.21 — authentication moved to better-auth on the Worker: Google ID-token sign-in plus email + password (any Android device, no verification needed); legacy Google-era accounts migrated with their existing ids/ledgers
- v0.6.20 — store-only updates: the app's Add/update prompts open the PhonePe Appstore listing; the Worker stops serving an APK (`/teramera.apk` 302s to the listing, `/app/version` returns `storeUrl`)
- v0.6.19 — fix: on a "No group" Add expense the "Split between" chips ignored every tap — the draft normaliser treated the valid null group as missing and wiped the selection
- v0.6.18 — `REQUEST_INSTALL_PACKAGES` removed (store review): updates now open in the browser; in-app account deletion (`DELETE /me` + profile menu) and an in-app privacy-policy link; v2+v3 APK signing
- v0.6.17 — editing an expense uses the same three-step panel as adding one: several payers, all four split types with per-person values and delete; the prefill is lossless, so an untouched save sends no request; `PATCH /expenses/:id` takes `payments[]`
- v0.6.16 — edit-expense member chips wrap instead of hiding people (FlowRow, two-line labels), group members are returned caller-first then by name
- v0.6.15 — add-expense sheet can no longer be swiped away mid-form; responsive keypad/amount/rows for small phones and large font scales; the 1,064-line screen is now host + header + three steps + shared parts
- v0.3.4 — Google-only auth, FCM push on settlements, speed pass
- Legacy `backend/` still contains the phone-OTP flow, but `expose-dev-otp` now defaults to `false`
- Email invites still log to console when no SMTP/Resend key is configured; they reach mail when it is
- Offline-created expenses stay local until a future sync pass; they support multi-payer and all four split types

## Releases

Published builds are **signed release APKs**, not debug builds, so an update
installs cleanly over the previous one. The Worker serves the latest APK at
`/teramera.apk`; `/app/version` advertises the deployed `APP_VERSION_*`, and
the update prompt opens that direct download in the browser. The PhonePe
listing, if still present, is legacy and no longer part of the release path.

Signing material lives outside git:

- `keys/teramera-release.jks` — the release keystore (**back it up**; losing it
  means future builds can't update installed apps)
- `keystore.properties` — path, alias and passwords for local builds (both files
  are gitignored)

CI reads the same key from repo secrets: `ANDROID_KEYSTORE_BASE64` (base64 of the
`.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

Bump `versionCode`/`versionName` in `app/build.gradle.kts` and `worker/wrangler.jsonc`,
commit, then `git tag v0.X.Y && git push origin v0.X.Y`. The `.github/workflows/release.yml`
workflow builds and signs the APK, verifies the signature, copies it to
`worker/public/teramera.apk`, uploads it as a workflow artifact, creates a GitHub
release with `teramera.apk` + `teramera-release.apk` assets, and deploys the Worker.

Note: the last step of `release.yml` (`Deploy Worker`) is expected to fail because the
repo's `CLOUDFLARE_API_TOKEN` secret is rejected by Cloudflare (code 9109). Everything
before it — build, sign, verify, worker asset copy, artifact, GitHub release with APK
assets — has already run by then. To deploy the release manually on a machine logged
in to Wrangler, pull the CI-built APK from the GitHub release and deploy it:

```sh
gh release download vX.Y.Z --pattern teramera.apk --output worker/public/teramera.apk --clobber
cd worker && npx wrangler deploy
```

The Worker then serves that exact `worker/public/teramera.apk` and its `/app/version`
matches the APK's version. The APK is gitignored and never committed.

Local build: `./gradlew :app:assembleRelease` →
`app/build/outputs/apk/release/app-release.apk`.

Existing installs detect the new build via the Worker's `/app/version` endpoint
on the next launch and open the direct `/teramera.apk` download in the browser;
Android's own installer handles the update. Installs from v0.6.19 and v0.6.20
also receive the direct URL because `/app/version` returns both `apkUrl` and the
`storeUrl` compatibility field.

## License

All rights reserved. Private project.
