-- 2026-12-28: better-auth 1.7.x core tables + continuity for Google-era accounts.
--
-- Run once against remote D1 before deploying the Worker that reads these tables:
--   cd worker
--   npx wrangler d1 execute teramera --remote --file=migrations/20261228_better_auth.sql
--
-- The app's existing plural `users` table is NOT replaced: it stays the FK target
-- for groups, expenses, settlements, device tokens and the profile API. better-auth
-- gets its own singular `user` table.

CREATE TABLE IF NOT EXISTS "user" (
    "id" TEXT NOT NULL PRIMARY KEY,
    "name" TEXT NOT NULL,
    "email" TEXT NOT NULL UNIQUE,
    "emailVerified" INTEGER NOT NULL,
    "image" TEXT,
    "createdAt" DATE NOT NULL,
    "updatedAt" DATE NOT NULL
);

CREATE TABLE IF NOT EXISTS "session" (
    "id" TEXT NOT NULL PRIMARY KEY,
    "expiresAt" DATE NOT NULL,
    "token" TEXT NOT NULL UNIQUE,
    "createdAt" DATE NOT NULL,
    "updatedAt" DATE NOT NULL,
    "ipAddress" TEXT,
    "userAgent" TEXT,
    "userId" TEXT NOT NULL REFERENCES "user" ("id") ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS "account" (
    "id" TEXT NOT NULL PRIMARY KEY,
    "accountId" TEXT NOT NULL,
    "providerId" TEXT NOT NULL,
    "userId" TEXT NOT NULL REFERENCES "user" ("id") ON DELETE CASCADE,
    "accessToken" TEXT,
    "refreshToken" TEXT,
    "idToken" TEXT,
    "accessTokenExpiresAt" DATE,
    "refreshTokenExpiresAt" DATE,
    "scope" TEXT,
    "password" TEXT,
    "createdAt" DATE NOT NULL,
    "updatedAt" DATE NOT NULL
);

CREATE TABLE IF NOT EXISTS "verification" (
    "id" TEXT NOT NULL PRIMARY KEY,
    "identifier" TEXT NOT NULL,
    "value" TEXT NOT NULL,
    "expiresAt" DATE NOT NULL,
    "createdAt" DATE NOT NULL,
    "updatedAt" DATE NOT NULL
);

CREATE INDEX IF NOT EXISTS "session_userId_idx" ON "session" ("userId");
CREATE INDEX IF NOT EXISTS "account_userId_idx" ON "account" ("userId");
CREATE INDEX IF NOT EXISTS "verification_identifier_idx" ON "verification" ("identifier");

-- Keep existing Google-era accounts reachable. Better-auth identifiers are created
-- with the SAME id as the legacy profile row, so all existing FKs and ledgers stay
-- attached. Old Google sign-ins had verified addresses and no stored credential,
-- so the first Google sign-in links the provider account to this preserved row by
-- email via better-auth's default implicit account linking.
--
-- Times are stored by the SQLite Kysely adapter as JavaScript ISO strings; legacy
-- users.created_at is epoch milliseconds, hence the conversion. Emails are
-- lower-cased to match better-auth's normalisation. Rows without an email cannot
-- be matched by an email-based login and are left untouched rather than guessed at.
INSERT OR IGNORE INTO "user" (
    "id", "name", "email", "emailVerified", "image", "createdAt", "updatedAt"
)
SELECT
    id,
    COALESCE(NULLIF(trim(name), ''), 'teramera user'),
    lower(trim(email)),
    1,
    NULLIF(trim(avatar_url), ''),
    strftime('%Y-%m-%dT%H:%M:%fZ', created_at / 1000.0, 'unixepoch'),
    strftime('%Y-%m-%dT%H:%M:%fZ', created_at / 1000.0, 'unixepoch')
FROM users
WHERE email IS NOT NULL AND trim(email) <> '';
