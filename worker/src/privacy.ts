/**
 * Public privacy policy — required by app stores (Indus Appstore / Google Play)
 * and by India's DPDP Act 2023 for a reachable, plain-language notice.
 *
 * Kept as a self-contained string with inline styles and **no scripts**, so the
 * strict CSP in `applyPublicPageHeaders` can serve it, and so the text reads the
 * same in the app, in a browser and in a store reviewer's preview.
 *
 * The content must stay true to the code. When a data flow changes (a new field,
 * a new processor, a new rejection path), update this file in the same PR.
 */

/** Shown at the top of the page; bump whenever the text changes materially. */
export const PRIVACY_LAST_UPDATED = "31 December 2026";

const CONTACT_EMAIL = "devbulchandani876@gmail.com";

export function privacyPageHtml(origin: string): string {
    return `<!DOCTYPE html>
<html lang="en"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Privacy Policy — teramera</title>
<meta name="description" content="What teramera collects, why, who can see it, and how to access, correct or delete it.">
<meta name="robots" content="index,follow">
<style>
 :root{--ink:#251C15;--muted:#5B5046;--faint:#877F75;--paper:#FBF9F4;--card:#F5F1E8;--teal:#00848B;--violet:#825EA9;--line:#E6DFD2}
 *{box-sizing:border-box}
 body{font-family:-apple-system,system-ui,'Segoe UI',sans-serif;background:var(--paper);color:var(--ink);margin:0;padding:40px 20px 72px;line-height:1.65;-webkit-text-size-adjust:100%}
 .wrap{max-width:760px;margin:0 auto}
 .logo{font-size:30px;font-weight:800;letter-spacing:-1.2px;margin:0 0 20px}
 .tere{color:var(--violet)}.mera{color:var(--teal)}
 h1{font-size:30px;line-height:1.25;margin:0 0 6px;letter-spacing:-.6px}
 .meta{color:var(--faint);font-size:13.5px;margin:0 0 28px}
 .short{background:var(--card);border-radius:20px;padding:22px 24px;margin:0 0 32px}
 .short h2{margin:0 0 12px;font-size:15px;text-transform:uppercase;letter-spacing:.6px;color:var(--teal)}
 .short ul{margin:0;padding-left:20px}
 .short li{margin:0 0 8px;font-size:15px}
 h2{font-size:19px;line-height:1.35;margin:38px 0 10px;letter-spacing:-.2px}
 h3{font-size:15.5px;margin:22px 0 6px}
 p,li{font-size:15.5px;color:var(--ink)}
 p{margin:0 0 12px}
 ul{padding-left:22px;margin:0 0 12px}
 li{margin:0 0 7px}
 .muted{color:var(--muted)}
 a{color:var(--teal)}
 table{width:100%;border-collapse:collapse;margin:6px 0 16px;font-size:15px}
 th,td{text-align:left;vertical-align:top;padding:10px 12px;border-bottom:1px solid var(--line)}
 th{font-size:13px;text-transform:uppercase;letter-spacing:.5px;color:var(--faint);font-weight:700}
 td:first-child{width:38%;font-weight:600}
 .bar{height:3px;border-radius:3px;background:linear-gradient(90deg,var(--violet),var(--teal));margin:0 0 26px;max-width:120px}
 footer{margin-top:44px;padding-top:20px;border-top:1px solid var(--line);font-size:14px;color:var(--muted)}
 footer a{color:var(--muted)}
 @media (max-width:520px){
   body{padding:28px 16px 56px}
   h1{font-size:26px}
   th,td{display:block;width:100%}
   td:first-child{width:100%;padding-bottom:0;border-bottom:0}
   td{padding:0 12px 10px}
   tr{padding-top:10px;border-bottom:1px solid var(--line);display:block}
   th{display:none}
 }
</style>
</head><body><div class="wrap">
 <div class="logo"><span class="tere">tere</span><span class="mera">mera</span></div>
 <h1>Privacy Policy</h1>
 <p class="meta">Last updated ${PRIVACY_LAST_UPDATED} · Applies to the teramera Android app and the teramera service at this address</p>
 <div class="bar"></div>

 <div class="short">
  <h2>The short version</h2>
  <ul>
   <li>You can sign in with Google or with an email address and password. For Google we receive your name, verified email and profile picture; for email/password we store your name, email and a hashed password. We also store the expense data you and your groups enter and a device token so we can send you notifications.</li>
   <li>Your groups can see the expenses, shares and balances you share with them. Nobody can see your data unless you are in a group together.</li>
   <li>We do not sell your data, we run no advertising or analytics trackers, and we never touch your money — teramera only records who owes whom.</li>
   <li>You can delete your account in the app (profile menu → Delete account) or ask us to access, correct or delete your data at any time by emailing <a href="mailto:${CONTACT_EMAIL}">${CONTACT_EMAIL}</a>.</li>
  </ul>
 </div>

 <h2>1. Who we are</h2>
 <p>teramera is operated by <b>Dev Bulchandani</b>, an individual developer based in Jaipur, Rajasthan, India ("we", "us"). We are the controller of the personal data described here. Questions, requests and complaints: <a href="mailto:${CONTACT_EMAIL}">${CONTACT_EMAIL}</a>.</p>

 <h2>2. What we collect</h2>

 <h3>2.1 Your account, from Google Sign-In or email + password</h3>
 <p>You can create an account and sign in in either of two ways:</p>
 <ul>
  <li><b>Google Sign-In.</b> When you choose Continue with Google, we receive your Google account identifier, your name, your email address (which Google has verified) and your profile picture URL. We never receive or store your Google password.</li>
  <li><b>Email and password.</b> If you create an email/password account, we store your name, email address and a password hash. Your password is hashed with scrypt before storage; we never store the plaintext password. We do not require email verification for this sign-in method.</li>
 </ul>
 <p>Authentication is handled by better-auth, an open-source library running inside our Cloudflare Worker. When you sign in, the app receives a session token, stores it in its private app storage, and sends it as a Bearer token on requests. We keep a server-side session record so you can sign out or delete your account, which revokes the session.</p>

 <h3>2.2 Your profile</h3>
 <ul>
  <li><b>Display name</b> — shown to people in your groups.</li>
  <li><b>UPI ID</b> (optional) — only if you add one so a friend can send you a payment request. It is shown to that friend in the request. We do not store your UPI PIN, bank account or card details, and we never ask for them.</li>
 </ul>

 <h3>2.3 The expense data you and your groups enter</h3>
 <ul>
  <li><b>Groups:</b> the group name, its currency, who created it, and who is a member.</li>
  <li><b>Expenses:</b> the title you type, the amount, the split type, each person's share, who paid (and how much each payer fronted), who was included, and when it was added and by whom.</li>
  <li><b>Settlements:</b> who paid whom, the amount, the method you selected and the date.</li>
  <li><b>Activity:</b> the events generated from the above, so the app can show a feed.</li>
 </ul>

 <h3>2.4 People you add</h3>
 <p>If you search for someone by email or invite them to a group, we store that email address and use it to look up their teramera account or to send the invite. You can also add a placeholder member by name for someone who has not signed up yet.</p>

 <h3>2.5 Notifications</h3>
 <p>If you allow notifications, the app registers a device token with Google Firebase Cloud Messaging so we can tell you when someone adds an expense or records a settlement. You can turn notifications off in Android settings at any time, and the token is deleted when your account is deleted (section 10).</p>

 <h3>2.6 Technical data</h3>
 <p>Our hosting provider processes standard technical data needed to deliver and protect the service: your IP address, your device and app version, and request timestamps. Security logs are kept for a short period and then discarded.</p>

 <h3>2.7 Messages you send us</h3>
 <p>If you email us, we keep that correspondence so we can help you and meet our legal obligations.</p>

 <h2>3. What we do not collect</h2>
 <ul>
  <li>No location data, contacts, SMS or call logs.</li>
  <li>No camera, microphone, photos or files.</li>
  <li>No advertising identifier and no third-party advertising, analytics or crash-reporting SDKs.</li>
  <li>No bank account, card or UPI PIN details. teramera does not move money; it only records who owes whom and, at most, opens your own UPI app with the amount pre-filled.</li>
 </ul>
 <p class="muted">The app itself asks Android for two things: internet access and permission to show notifications. It never installs apps itself: when a new version is available it opens teramera's direct APK download in your browser, and Android's own installer handles the install. Google's Firebase messaging library, which delivers notifications, adds its standard background-messaging permissions (network state, wake lock, and receiving Firebase messages). None of these can read your location, contacts, files, camera or microphone.</p>

 <h2>4. How we use your information</h2>
 <ul>
  <li>To create and secure your account and keep you signed in.</li>
  <li>To work out and show balances, per-person shares and simplified settlements to the members of your groups.</li>
  <li>To send notifications about activity in your groups, and invite emails when you ask us to invite someone.</li>
  <li>To keep the service reliable, prevent abuse and fraud, and fix problems.</li>
  <li>To comply with the law and enforce our rights.</li>
 </ul>
 <p>We do not profile you, make automated decisions that affect you, or use your data to train machine-learning models.</p>

 <h2>5. Our legal basis</h2>
 <p>We process your data on the basis of your <b>consent</b> (which you give by signing in and using the app), to <b>perform the service</b> you have asked for, to meet <b>legal obligations</b>, and for our <b>legitimate security interests</b>, as permitted by the Digital Personal Data Protection Act, 2023. You can withdraw consent at any time by deleting your account (see section 10); this does not affect processing already carried out.</p>

 <h2>6. Who can see your information</h2>
 <table>
  <tr><th>Who</th><th>What they can see</th></tr>
  <tr><td>Members of your groups</td><td>Your name and picture, the expenses you added or share in, each person's share, the group balances, and settlements recorded in that group.</td></tr>
  <tr><td>Someone who searches your exact email</td><td>Your teramera display name, so they can add you to a group. We never show your phone number, and we do not reveal whether an email exists to anyone who has not signed in.</td></tr>
  <tr><td>Someone you invite by email</td><td>The invite message, which includes the group name, your name and a join link.</td></tr>
  <tr><td>Nobody else</td><td>There are no public profiles and no search-engine indexing of your expense data. We do not sell, rent or share your data for advertising.</td></tr>
 </table>
 <p>We may disclose data if the law requires it, if it is necessary to protect someone's safety, or to investigate abuse — and we will tell you unless we are legally barred from doing so.</p>

 <h2>7. Service providers</h2>
 <p>We use a small number of providers who process data on our behalf and are bound to use it only for that purpose:</p>
 <ul>
  <li><b>Google</b> — optional Google Sign-In (to authenticate you if you choose it) and Firebase Cloud Messaging (to deliver notifications). Your use of Google Sign-In is also governed by Google's privacy policy.</li>
  <li><b>Cloudflare</b> — hosting for the API, database and landing page. better-auth, the authentication library, runs inside this Worker; it is not a separate processor.</li>
  <li><b>Resend</b> — delivery of invitation and payment-request emails, when email delivery is enabled.</li>
 </ul>
 <p>These providers may process data outside India. Where they do, we rely on their contractual data-protection terms. We do not use them for advertising.</p>

 <h2>8. How we protect your data</h2>
 <ul>
  <li>All traffic between the app and our service is encrypted with HTTPS.</li>
  <li>Access to a group's data is checked on the server for every request — being a signed-in user is not enough; you must be a member of that group.</li>
  <li>Sign-in tokens are kept in the app's private storage and sent only over HTTPS; sessions can be revoked by signing out or deleting your account.</li>
  <li>Passwords are stored only as scrypt hashes, never as plaintext. Google ID tokens are verified against Google's signing keys and are not used as the app's session token.</li>
  <li>Access to production systems is limited to the operator.</li>
 </ul>
 <p>No system can be perfectly secure. If we ever become aware of a breach affecting your data, we will notify you and the authorities as required by law.</p>

 <h2>9. How long we keep it</h2>
 <p>We keep your data for as long as your account exists, because the expense history is what makes the balances correct. When you ask us to delete your account, we delete your personal data (section 10). Security logs are kept briefly. Backups are overwritten on a rolling basis and are not used for any other purpose.</p>

 <h2>10. Your rights, and deleting your account</h2>
 <p>Under the DPDP Act 2023 you can ask us to:</p>
 <ul>
  <li>confirm what personal data we hold about you and give you a copy;</li>
  <li>correct or complete anything that is wrong;</li>
  <li>erase your personal data;</li>
  <li>withdraw consent you gave earlier; and</li>
  <li>nominate someone to exercise these rights for you if you die or become incapacitated.</li>
 </ul>
 <p>To use any of these rights, email <a href="mailto:${CONTACT_EMAIL}">${CONTACT_EMAIL}</a> from the address you signed up with. We will respond within 30 days. There is no fee.</p>

 <h3>Deleting your account</h3>
 <p>You can delete your account in the app: open the profile menu (your avatar, top right) and choose <b>Delete account</b>. It takes effect immediately. We erase your name, email address, profile picture and UPI ID; delete your better-auth user row and linked sign-in records (including any password hash and Google account link); end every sign-in session; remove your notification registration; and delete any group in which you were the only member, together with its expenses and settlements.</p>
 <p>One honest caveat: expenses you shared with other people belong to that group's ledger. If they vanished, everyone else's balances would silently change. So in shared groups your entries stay, shown as a neutral <b>"Deleted account"</b> placeholder — the amounts and who owes whom survive, but nothing identifies you and nobody can contact you through them. If you would rather have those records removed too, email us and we will do it and tell your group members that the ledger changed. You can also email us from your registered address and we will delete the account for you within 30 days.</p>

 <h2>11. Children</h2>
 <p>teramera is not intended for anyone under 18. We do not knowingly collect data from children. If you believe a child has created an account, email us and we will delete it.</p>

 <h2>12. Changes to this policy</h2>
 <p>When we change how teramera handles data, we update this page and the date at the top. If a change materially affects your rights, we will tell you in the app or by email before it takes effect.</p>

 <h2>13. Contact and grievances</h2>
 <p>Grievance officer: <b>Dev Bulchandani</b>, Jaipur, Rajasthan, India.<br>
 Email: <a href="mailto:${CONTACT_EMAIL}">${CONTACT_EMAIL}</a> — we acknowledge within 7 days and resolve within 30 days.<br>
 If you are not satisfied with our response, you may complain to the <b>Data Protection Board of India</b>.</p>

 <footer>
  <a href="${origin}/">← Back to teramera</a> ·
  <a href="mailto:${CONTACT_EMAIL}">Contact</a> ·
  <span class="muted">teramera is made in Jaipur, India.</span>
 </footer>
</div></body></html>`;
}

/**
 * Public "delete your account" page — the data-deletion request URL app stores
 * ask for, and a plain web mirror of the in-app flow (profile menu → Delete
 * account). Anyone can open it without signing in; the only actions it offers
 * are the in-app steps and a mailto link, so there is nothing to secure here.
 */
export function deleteAccountPageHtml(origin: string): string {
    return `<!DOCTYPE html>
<html lang="en"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Delete your account — teramera</title>
<meta name="description" content="How to delete your teramera account and data, inside the app or by email, and what is removed.">
<style>
 body{font-family:-apple-system,system-ui,'Segoe UI',sans-serif;background:#FBF9F4;color:#251C15;margin:0;padding:40px 20px 72px;line-height:1.65}
 .wrap{max-width:680px;margin:0 auto}
 .logo{font-size:28px;font-weight:800;letter-spacing:-1.2px;margin:0 0 18px}
 .tere{color:#825EA9}.mera{color:#00848B}
 h1{font-size:28px;line-height:1.25;margin:0 0 6px;letter-spacing:-.6px}
 .meta{color:#877F75;font-size:13.5px;margin:0 0 26px}
 h2{font-size:18px;margin:30px 0 8px}
 p,li{font-size:15.5px}
 p{margin:0 0 12px}
 ol,ul{padding-left:22px;margin:0 0 12px}
 li{margin:0 0 7px}
 a{color:#00848B}
 .steps{background:#F5F1E8;border-radius:18px;padding:18px 22px 18px 40px;margin:0 0 8px}
 .muted{color:#5B5046}
 footer{margin-top:40px;padding-top:18px;border-top:1px solid #E6DFD2;font-size:14px;color:#5B5046}
 footer a{color:#5B5046}
</style>
</head><body><div class="wrap">
 <div class="logo"><span class="tere">tere</span><span class="mera">mera</span></div>
 <h1>Delete your teramera account</h1>
 <p class="meta">Last updated ${PRIVACY_LAST_UPDATED} · Works for the teramera Android app and the teramera service</p>

 <p>You can delete your account and personal data at any time. It is free, and it takes effect immediately.</p>

 <h2>Option 1 — inside the app (fastest)</h2>
 <ol class="steps">
  <li>Open teramera and sign in.</li>
  <li>Tap your <b>profile picture</b> at the top right of the Home screen.</li>
  <li>Choose <b>Delete account</b>, then confirm with <b>Delete account</b> again.</li>
 </ol>
 <p class="muted">This signs you out and deletes the data described below straight away.</p>

 <h2>Option 2 — by email</h2>
 <p>If you cannot open the app, email <a href="mailto:${CONTACT_EMAIL}?subject=Delete%20my%20teramera%20account">${CONTACT_EMAIL}</a> from your registered email address and ask us to delete your account. We will do it and confirm within 30 days.</p>

 <h2>What gets deleted</h2>
 <ul>
  <li>Your profile: name, email address, phone number (if any), profile picture and UPI ID.</li>
  <li>Every sign-in session and linked sign-in method (Google account link and/or hashed password) — you are signed out everywhere.</li>
  <li>Your notification registration (device token).</li>
  <li>Any group where you were the only member, together with its expenses and settlements.</li>
 </ul>

 <h2>What stays</h2>
 <p>Expenses you shared with other people belong to that group's ledger. If they vanished, everyone else's balances would silently change. So those entries stay, shown under a neutral <b>"Deleted account"</b> placeholder: the amounts and who owes whom survive, but nothing identifies you and nobody can contact you through them. Ask us by email if you want those removed as well.</p>

 <h2>Questions</h2>
 <p>See the <a href="${origin}/privacy">privacy policy</a> for the full picture, or email <a href="mailto:${CONTACT_EMAIL}">${CONTACT_EMAIL}</a>.</p>

 <footer><a href="${origin}/">← Back to teramera</a> · <a href="${origin}/privacy">Privacy policy</a></footer>
</div></body></html>`;
}
