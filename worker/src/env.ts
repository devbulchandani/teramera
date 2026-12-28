/** Bindings and secrets available to the teramera Worker. */
export interface Env {
    DB: D1Database;
    BETTER_AUTH_SECRET: string;
    BETTER_AUTH_URL?: string;
    GOOGLE_WEB_CLIENT_ID?: string;
    GOOGLE_ANDROID_CLIENT_ID?: string;
    GOOGLE_CLIENT_SECRET: string;
    RESEND_API_KEY?: string;
    INVITE_FROM_EMAIL?: string;
    APP_BASE_URL?: string;
    SMTP_HOST?: string;
    SMTP_PORT?: string;
    SMTP_USER?: string;
    SMTP_PASS?: string;
    APP_VERSION_CODE?: string;
    APP_VERSION_NAME?: string;
    /** Version actually live on the PhonePe Appstore; `/app/version` advertises only this. */
    STORE_VERSION_CODE?: string;
    STORE_VERSION_NAME?: string;
    FCM_PROJECT_ID?: string;
    FCM_CLIENT_EMAIL?: string;
    FCM_PRIVATE_KEY?: string;
}
