import { env } from "cloudflare:workers";
import { betterAuth } from "better-auth";
import { bearer } from "better-auth/plugins";
import { Kysely } from "kysely";
import { D1Dialect } from "kysely-d1";
import type { Env } from "./env";

const authEnv = env as unknown as Env;

const db = new Kysely<Record<string, unknown>>({
    dialect: new D1Dialect({ database: authEnv.DB }),
});

// The app signs in on Android with the web client id as the Credential Manager
// serverClientId, so Google puts that id in the token's `aud`. The optional
// Android client id is accepted too for native clients that use it directly.
const googleClientIds = [
    authEnv.GOOGLE_WEB_CLIENT_ID,
    authEnv.GOOGLE_ANDROID_CLIENT_ID,
].filter((id): id is string => Boolean(id && id.trim()));

export const auth = betterAuth({
    // Pass the Kysely instance explicitly: SQLite + Kysely advises sequential
    // statements because D1's driver does not support interactive transactions.
    database: {
        db,
        type: "sqlite",
        transaction: false,
    },
    baseURL: authEnv.BETTER_AUTH_URL ?? "https://teramera-api.devbulchandani876.workers.dev",
    secret: authEnv.BETTER_AUTH_SECRET,
    emailAndPassword: {
        enabled: true,
        requireEmailVerification: false,
        autoSignIn: true,
    },
    socialProviders: {
        google: {
            clientId: googleClientIds.length === 1 ? googleClientIds[0] : googleClientIds,
            clientSecret: authEnv.GOOGLE_CLIENT_SECRET ?? "",
        },
    },
    account: {
        accountLinking: {
            // Google verifies the provider email. Password accounts created by
            // this app intentionally have emailVerified=false because reviewer
            // sign-up must not require email delivery, so require the provider
            // verification rather than a local verification email.
            enabled: true,
            requireLocalEmailVerified: false,
        },
    },
    session: {
        // Mobile clients keep a bearer session token; slide it for 30 days and
        // only extend once per day to avoid a D1 write on every request.
        expiresIn: 60 * 60 * 24 * 30,
        updateAge: 60 * 60 * 24,
    },
    databaseHooks: {
        user: {
            create: {
                // A newly signed-up user must be discoverable as a group member
                // before they make their first app request. The middleware also
                // lazily upserts this row as a safety net for migrated/edge users.
                after: async (user) => {
                    await authEnv.DB.prepare(
                        `INSERT OR IGNORE INTO users (id, phone, email, name, avatar_url, created_at)
                         VALUES (?, NULL, ?, ?, ?, ?)`,
                    )
                        .bind(
                            user.id,
                            user.email ?? null,
                            user.name ?? null,
                            user.image ?? null,
                            Date.now(),
                        )
                        .run();
                },
            },
        },
    },
    plugins: [bearer()],
    advanced: {
        ipAddress: {
            ipAddressHeaders: ["cf-connecting-ip"],
        },
    },
});
