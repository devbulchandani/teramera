#!/usr/bin/env python3
"""End-to-end check of the teramera worker API against a throwaway local D1.

    cd worker && python3 smoke.py           # wipe local DB, start server, run, stop
    cd worker && python3 smoke.py --reuse   # keep a running server + its data

Every test user is a real better-auth account created through
`POST /api/auth/sign-up/email` (or signed in for --reuse), and every API call
uses the bearer token better-auth issued. Google's real ID tokens cannot be
minted here; smoke checks that a garbage one is rejected cleanly, while manual
device E2E remains documented in the PR. Every assertion prints "ok -".
"""

import argparse
from datetime import datetime, timezone
import json
import os
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

WORKER = Path(__file__).resolve().parent
PORT = 8787
BASE = f"http://127.0.0.1:{PORT}"
AUTH_SECRET = "local-dev-better-auth-secret-0123456789abcdef0123456789abcdef"
GOOGLE_SECRET = "local-dev-google-client-secret"
DB = "teramera"
PASSWORD = "password123"

# Real better-auth users created in init_auth_users() after the server is up.
A = B = C = None
UA = UB = UC = ""


# ---------- server lifecycle ----------


def env():
    return {
        **os.environ,
        "BETTER_AUTH_SECRET": AUTH_SECRET,
        "GOOGLE_CLIENT_SECRET": GOOGLE_SECRET,
        "WRANGLER_SEND_METRICS": "false",
    }


def wrangler(*args, check=True):
    return subprocess.run(
        ["npx", "wrangler", *args],
        cwd=WORKER,
        env=env(),
        capture_output=True,
        text=True,
        check=check,
    )


def d1(sql):
    result = wrangler("d1", "execute", DB, "--local", "--command", sql, check=False)
    if result.returncode != 0:
        raise RuntimeError(f"D1 command failed:\n{result.stdout}\n{result.stderr}")
    return result.stdout


def free_port():
    try:
        out = subprocess.run(
            ["lsof", "-ti", f":{PORT}"], capture_output=True, text=True
        ).stdout
    except FileNotFoundError:
        return
    for pid in out.split():
        try:
            os.kill(int(pid), signal.SIGTERM)
        except (ProcessLookupError, ValueError):
            pass
    time.sleep(1)


def reachable(timeout=1.5):
    try:
        urllib.request.urlopen(BASE + "/", timeout=timeout)
        return True
    except urllib.error.HTTPError:
        return True  # any HTTP answer means the worker is listening
    except Exception:
        return False


def reset_db():
    shutil.rmtree(WORKER / ".wrangler" / "state", ignore_errors=True)


def ensure_dev_vars():
    """CI has no local secrets file; wrangler reads local auth secrets from .dev.vars."""
    path = WORKER / ".dev.vars"
    existing = path.read_text() if path.exists() else ""
    lines = existing.splitlines()
    keys = {line.split("=", 1)[0] for line in lines if "=" in line}
    defaults = {
        "BETTER_AUTH_SECRET": AUTH_SECRET,
        "GOOGLE_CLIENT_SECRET": GOOGLE_SECRET,
    }
    changed = False
    for key, value in defaults.items():
        if key not in keys:
            lines.append(f"{key}={value}")
            changed = True
    if changed or not path.exists():
        path.write_text("\n".join(lines) + "\n")


def apply_schema():
    result = wrangler("d1", "execute", DB, "--local", "--file", "schema.sql", check=False)
    if result.returncode != 0:
        raise RuntimeError(f"schema.sql failed:\n{result.stdout}\n{result.stderr}")


def ensure_apk_fixture():
    """The Worker needs an asset at /teramera.apk; CI has no built APK, so use a tiny PK fixture."""
    path = WORKER / "public" / "teramera.apk"
    if path.exists():
        return False
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"PK\x03\x04teramera-smoke-fixture\n")
    return True


def start_server():
    log_path = Path(tempfile.gettempdir()) / "teramera-smoke-wrangler.log"
    log = open(log_path, "w")
    proc = subprocess.Popen(
        ["npx", "wrangler", "dev", "--port", str(PORT), "--local"],
        cwd=WORKER,
        env=env(),
        stdout=log,
        stderr=subprocess.STDOUT,
        start_new_session=True,
    )
    deadline = time.time() + 90
    while time.time() < deadline:
        if proc.poll() is not None:
            print(log_path.read_text()[-2000:])
            raise RuntimeError("wrangler dev exited before it was ready")
        if reachable():
            return proc
        time.sleep(0.5)
    print(log_path.read_text()[-2000:])
    raise RuntimeError(f"wrangler dev did not answer on {BASE} within 90s")


def stop_server(proc):
    if proc is None or proc.poll() is not None:
        return
    try:
        os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
    except ProcessLookupError:
        return
    try:
        proc.wait(timeout=15)
    except subprocess.TimeoutExpired:
        os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
    time.sleep(1)


# ---------- API helpers ----------


def auth_post(path, body=None, headers=None):
    """Call a better-auth endpoint and return (status, parsed_json, headers)."""
    data = json.dumps(body).encode() if body is not None else None
    req_headers = {"Content-Type": "application/json"} if body is not None else {}
    req_headers.update(headers or {})
    req = urllib.request.Request(BASE + path, data=data, method="POST", headers=req_headers)
    try:
        with urllib.request.urlopen(req) as r:
            status, raw, response_headers = r.status, r.read(), r.headers
    except urllib.error.HTTPError as e:
        status, raw, response_headers = e.code, e.read(), e.headers
    parsed = json.loads(raw) if raw else None
    return status, parsed, response_headers


def issued_token(parsed, headers):
    """Prefer the signed set-auth-token header; fall back to JSON token."""
    return (headers.get("set-auth-token") or (parsed or {}).get("token") or "").strip()


def sign_in(email, password=PASSWORD, expect=200):
    status, parsed, headers = auth_post(
        "/api/auth/sign-in/email",
        {"email": email, "password": password},
    )
    assert status == expect, f"sign-in {email} -> {status} {parsed} (expected {expect})"
    if expect != 200:
        return parsed
    token = issued_token(parsed, headers)
    user_id = (parsed or {}).get("user", {}).get("id", "")
    assert token and user_id, f"sign-in {email} did not return a session token/user: {parsed}"
    return user_id, token


def sign_up(email, name=None, password=PASSWORD):
    """Create a real better-auth user, or sign in when --reuse hits an existing one."""
    name = name or email.split("@")[0].replace("-", " ").title()
    status, parsed, headers = auth_post(
        "/api/auth/sign-up/email",
        {"name": name, "email": email, "password": password},
    )
    if status == 422 and str((parsed or {}).get("code", "")).startswith("USER_ALREADY_EXISTS"):
        return sign_in(email, password)
    assert status == 200, f"sign-up {email} -> {status} {parsed}"
    token = issued_token(parsed, headers)
    user_id = (parsed or {}).get("user", {}).get("id", "")
    assert token and user_id, f"sign-up {email} did not return a session token/user: {parsed}"
    return user_id, token


def init_auth_users():
    global A, B, C, UA, UB, UC
    UA, A = sign_up("user-a@example.com", "Alice")
    UB, B = sign_up("user-b@example.com", "Bob")
    UC, C = sign_up("user-c@example.com", "Cara")


def call(method, path, body=None, tok=None, expect=200):
    if tok is None:
        tok = A
    data = json.dumps(body).encode() if body is not None else None
    headers = {}
    if body is not None:
        headers["Content-Type"] = "application/json"
    if tok:
        headers["Authorization"] = f"Bearer {tok}"
    req = urllib.request.Request(
        BASE + path,
        data=data,
        method=method,
        headers=headers,
    )
    try:
        with urllib.request.urlopen(req) as r:
            status, raw = r.status, r.read()
    except urllib.error.HTTPError as e:
        status, raw = e.code, e.read()
    parsed = json.loads(raw) if raw else None
    assert status == expect, f"{method} {path} -> {status} {parsed} (expected {expect})"
    return parsed


def page_full(path):
    """GET a non-JSON (HTML) route and return (status, body, headers)."""
    try:
        with urllib.request.urlopen(BASE + path) as r:
            return r.status, r.read().decode(), r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(), e.headers


def page(path):
    """GET a non-JSON (HTML) route and return (status, body)."""
    status, body, _ = page_full(path)
    return status, body


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def raw_get(path):
    """GET a path without following redirects -> (status, headers)."""
    opener = urllib.request.build_opener(_NoRedirect)
    try:
        with opener.open(BASE + path, timeout=15) as r:
            return r.status, r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.headers


def raw_get_bytes(path, limit=64):
    """GET a path without following redirects -> (status, headers, body prefix)."""
    opener = urllib.request.build_opener(_NoRedirect)
    try:
        with opener.open(BASE + path, timeout=15) as r:
            return r.status, r.headers, r.read(limit)
    except urllib.error.HTTPError as e:
        return e.code, e.headers, e.read(limit)


def check(label, cond, detail=""):
    if not cond:
        raise AssertionError(f"{label} failed {detail}")
    print("ok -", label)


# ---------- the checks ----------


def run_auth_checks():
    """Real better-auth sessions: signup, signin, errors, sign-out, TTL, Google rejection."""
    # init_auth_users() created these through /api/auth/sign-up/email with real ids.
    check("sign-up issued server-generated user ids", UA and UB and UC and len({UA, UB, UC}) == 3)
    me = call("GET", "/me", tok=A)
    check("sign-up bearer reaches /me", me["id"] == UA, me)
    check("profile row is lazily created with the sign-up name", me["name"] == "Alice", me)

    # ---- sign in again with email + password; same user, new bearer session ----
    signed_id, signed_tok = sign_in("user-a@example.com")
    check("password sign-in resolves to the same user id", signed_id == UA, signed_id)
    check("password sign-in bearer reaches /me", call("GET", "/me", tok=signed_tok)["id"] == UA)
    _, signin_body, _ = auth_post(
        "/api/auth/sign-in/email",
        {"email": "user-a@example.com", "password": PASSWORD},
    )
    check(
        "password sign-in works without email verification",
        signin_body["user"]["emailVerified"] is False and bool(signin_body["token"]),
        signin_body,
    )

    # ---- password is stored hashed, never as plaintext ----
    pw_row = d1(f"SELECT password FROM account WHERE userId = '{UA}' AND providerId = 'credential';")
    check("credential account stores a hash, not the plaintext password", PASSWORD not in pw_row and '"password": "' in pw_row, pw_row[:120])

    # ---- session lifetime is the configured 30-day sliding window ----
    session_body = call("GET", "/api/auth/get-session", tok=signed_tok)
    created = datetime.fromisoformat(session_body["session"]["createdAt"].replace("Z", "+00:00"))
    expires = datetime.fromisoformat(session_body["session"]["expiresAt"].replace("Z", "+00:00"))
    lifetime_days = (expires - created).total_seconds() / 86400
    check("mobile session lifetime is 30 days", 29.9 <= lifetime_days <= 30.1, lifetime_days)

    # ---- duplicate email ----
    dup_status, dup_body, _ = auth_post(
        "/api/auth/sign-up/email",
        {"name": "Alice Clone", "email": "user-a@example.com", "password": PASSWORD},
    )
    check(
        "duplicate email is rejected cleanly",
        dup_status == 422 and dup_body.get("code") == "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL",
        (dup_status, dup_body),
    )

    # ---- wrong password ----
    bad_status, bad_body, _ = auth_post(
        "/api/auth/sign-in/email",
        {"email": "user-a@example.com", "password": "definitely-wrong"},
    )
    check(
        "wrong password is rejected cleanly",
        bad_status == 401 and bad_body.get("code") == "INVALID_EMAIL_OR_PASSWORD",
        (bad_status, bad_body),
    )

    # ---- invalid / missing bearer ----
    call("GET", "/me", tok="not-a-real-session-token", expect=401)
    call("GET", "/me", tok="", expect=401)
    check("invalid or missing bearer is rejected with 401", True)

    # ---- sign-out revokes that session and only that session ----
    out_id, out_tok = sign_up("signout@example.com", "Sign Out")
    check("throwaway sign-out user can call /me", call("GET", "/me", tok=out_tok)["id"] == out_id)
    signout_status, signout_body, signout_headers = auth_post(
        "/api/auth/sign-out",
        headers={"Authorization": f"Bearer {out_tok}"},
    )
    check(
        "sign-out succeeds without a request body",
        signout_status == 200 and signout_body.get("success") is True,
        (signout_status, signout_body),
    )
    call("GET", "/me", tok=out_tok, expect=401)
    check("signed-out bearer is rejected", True)
    _, fresh_tok = sign_in("signout@example.com")
    check("a fresh sign-in after sign-out works", call("GET", "/me", tok=fresh_tok)["id"] == out_id)

    # ---- native Google ID-token path rejects garbage, never 500 ----
    google_status, google_body, google_headers = auth_post(
        "/api/auth/sign-in/social",
        {"provider": "google", "idToken": {"token": "not-a-real-google-id-token"}},
    )
    check(
        "garbage Google ID token is rejected cleanly",
        google_status == 401 and google_body.get("code") == "INVALID_TOKEN",
        (google_status, google_body),
    )
    check(
        "rejected Google token issues no session",
        not google_headers.get("set-auth-token") and not google_body.get("token"),
        google_body,
    )


def run_debt_balance_checks():
    """Group-simplified debts must match what /balances shows on Home/Settle."""
    debt_owner, owner = sign_up("debt-owner@example.com", "Gautam")
    debt_dhiraj, dhiraj = sign_up("debt-dhiraj@example.com", "Dhiraj")
    debt_dev, _ = sign_up("debt-dev@example.com", "Dev")

    group = call("POST", "/groups", {"name": "Debt balance"}, tok=owner)["id"]
    call("POST", f"/groups/{group}/members", {"userId": debt_dhiraj}, tok=owner)
    call("POST", f"/groups/{group}/members", {"userId": debt_dev}, tok=owner)

    # ₹407 paid by the owner for Dhiraj alone.
    debt = call(
        "POST",
        "/expenses",
        {
            "groupId": group,
            "title": "Debt transfer",
            "amountMinor": 40700,
            "splitType": "EQUAL",
            "participantIds": [debt_dhiraj],
            "paidByUserId": debt_owner,
        },
        tok=owner,
    )
    # ₹68 paid by Dhiraj, split three ways: the owner ends up owing Dhiraj a
    # little, so the group nets to 384.33 rather than the full 407.
    call(
        "POST",
        "/expenses",
        {
            "groupId": group,
            "title": "Snacks",
            "amountMinor": 6800,
            "splitType": "EQUAL",
            "participantIds": [debt_owner, debt_dhiraj, debt_dev],
            "paidByUserId": debt_dhiraj,
        },
        tok=dhiraj,
    )

    detail = call("GET", f"/groups/{group}/detail", tok=owner)
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check(
        "group nets match the reported case",
        nets == {debt_owner: 38433, debt_dhiraj: -36167, debt_dev: -2266},
        nets,
    )
    balances = {b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=owner)}
    check(
        "home balances include both debtors",
        balances.get(debt_dhiraj) == 36167 and balances.get(debt_dev) == 2266,
        balances,
    )

    # Editing who is included re-splits equally across the new list.
    call(
        "PATCH",
        f"/expenses/{debt['id']}",
        {"participantIds": [debt_dhiraj, debt_dev], "splitType": "EQUAL"},
        tok=owner,
    )
    detail = call("GET", f"/groups/{group}/detail", tok=owner)
    edited = [e for e in detail["expenses"] if e["id"] == debt["id"]][0]
    check("edited expense includes both debtors", edited["participantCount"] == 2, edited)
    check(
        "edited expense exposes its participant ids",
        set(edited["participantIds"]) == {debt_dhiraj, debt_dev},
        edited,
    )
    balances = {b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=owner)}
    check(
        "balances follow the edited participants",
        balances.get(debt_dhiraj) == 15817 and balances.get(debt_dev) == 22616,
        balances,
    )

    # Removing a person again puts the whole debt back on Dhiraj.
    call(
        "PATCH",
        f"/expenses/{debt['id']}",
        {"participantIds": [debt_dhiraj], "splitType": "EQUAL"},
        tok=owner,
    )
    balances = {b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=owner)}
    check(
        "removing a participant restores the single debt",
        balances.get(debt_dhiraj) == 36167 and balances.get(debt_dev) == 2266,
        balances,
    )

    call("DELETE", f"/groups/{group}", tok=owner)
    check("debt balance test group cleaned up", True)


def run_settle_attribution_checks():
    """A payment made from the friend ledger (Settle tab) must reach the groups.

    Regression for #38: POST /settlements without a groupId used to write a
    purely group-less row, so Home dropped while every group kept the old debt.
    """

    run_id = uuid.uuid4().hex[:8]

    def seed_users(prefix, names):
        created = [
            sign_up(f"{prefix}-{index}@example.com", name)
            for index, name in enumerate(names)
        ]
        return tuple(uid for uid, _ in created), [tok for _, tok in created]

    def nets_of(detail):
        return {b["userId"]: b["netMinor"] for b in detail["balances"]}

    # ---- settle a debt from the friend ledger: it pays the groups that owe ----
    (creditor, debtor), (tok_creditor, tok_debtor) = seed_users(f"attr-{run_id}", ["Asha", "Bhav"])
    older = call("POST", "/groups", {"name": "Older trip"}, tok=tok_creditor)["id"]
    call("POST", f"/groups/{older}/members", {"userId": debtor}, tok=tok_creditor)
    call("POST", "/expenses", {
        "groupId": older, "title": "Older dinner", "amountMinor": 50000,
        "splitType": "EQUAL", "participantIds": [creditor, debtor], "paidByUserId": creditor,
    }, tok=tok_creditor)
    time.sleep(0.01)  # group age decides which debt a friend-level payment clears first
    newer = call("POST", "/groups", {"name": "Newer trip"}, tok=tok_creditor)["id"]
    call("POST", f"/groups/{newer}/members", {"userId": debtor}, tok=tok_creditor)
    call("POST", "/expenses", {
        "groupId": newer, "title": "Newer dinner", "amountMinor": 30000,
        "splitType": "EQUAL", "participantIds": [creditor, debtor], "paidByUserId": creditor,
    }, tok=tok_creditor)
    # A group the debtor is not in must never absorb the payment.
    outsider = call("POST", "/groups", {"name": "Outsider group"}, tok=tok_creditor)["id"]
    call("POST", f"/groups/{outsider}/members", {"userId": UC}, tok=tok_creditor)
    call("POST", "/expenses", {
        "groupId": outsider, "title": "Outsider lunch", "amountMinor": 10000,
        "splitType": "EQUAL", "participantIds": [creditor, UC], "paidByUserId": UC,
    }, tok=tok_creditor)

    balances = {b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=tok_creditor)}
    check("friend balance spans both shared groups", balances.get(debtor) == 40000, balances)
    group_nets = {g["id"]: g["netForMeMinor"] for g in call("GET", "/groups", tok=tok_creditor)}
    check(
        "group list agrees with the friend balance before settling",
        group_nets[older] == 25000 and group_nets[newer] == 15000 and group_nets[outsider] == -5000,
        group_nets,
    )

    # The debtor settles the whole friend balance from the Settle tab: 25000 of
    # it is the older group's debt, which is exactly what the payment clears.
    call("POST", "/settlements", {
        "payerUserId": debtor, "paidToUserId": creditor, "amountMinor": 25000, "method": "UPI",
    }, tok=tok_debtor)
    older_detail = call("GET", f"/groups/{older}/detail", tok=tok_debtor)
    newer_detail = call("GET", f"/groups/{newer}/detail", tok=tok_debtor)
    outsider_detail = call("GET", f"/groups/{outsider}/detail", tok=tok_creditor)
    check(
        "oldest group cleared by the friend-level payment",
        nets_of(older_detail) == {creditor: 0, debtor: 0},
        older_detail["balances"],
    )
    check("oldest group has no transfers left", older_detail["simplifiedDebts"] == [], older_detail["simplifiedDebts"])
    check(
        "newer group keeps its own debt",
        nets_of(newer_detail) == {creditor: 15000, debtor: -15000},
        newer_detail["balances"],
    )
    check(
        "a group the debtor is not in is untouched",
        nets_of(outsider_detail) == {creditor: -5000, UC: 5000},
        outsider_detail["balances"],
    )
    older_settles = call("GET", f"/settlements/groups/{older}", tok=tok_debtor)
    check(
        "payment is recorded against the group it paid",
        len(older_settles) == 1 and older_settles[0]["amount_minor"] == 25000,
        older_settles,
    )
    group_nets = {g["id"]: g["netForMeMinor"] for g in call("GET", "/groups", tok=tok_creditor)}
    check(
        "group list follows the payment",
        group_nets[older] == 0 and group_nets[newer] == 15000,
        group_nets,
    )

    call(
        "POST",
        "/settlements",
        {"payerUserId": debtor, "paidToUserId": creditor, "amountMinor": 15001, "method": "UPI"},
        tok=tok_debtor,
        expect=400,
    )
    check("friend-level overpay is still rejected", True)
    # The creditor can record the rest, exactly like the "owes you" flow.
    call("POST", "/settlements", {
        "payerUserId": debtor, "paidToUserId": creditor, "amountMinor": 15000, "method": "CASH",
    }, tok=tok_creditor)
    check(
        "creditor can record the rest of a group debt",
        nets_of(call("GET", f"/groups/{newer}/detail", tok=tok_creditor)) == {creditor: 0, debtor: 0},
        newer,
    )
    balances = {b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=tok_creditor)}
    check("friend balance clears once the groups are paid", balances.get(debtor, 0) == 0, balances)

    # ---- one payment covering a group debt and a peer-to-peer debt ----
    (mix_a, mix_b), (tok_a, tok_b) = seed_users(f"mix-{run_id}", ["Chet", "Diya"])
    mixed = call("POST", "/groups", {"name": "Mixed group"}, tok=tok_a)["id"]
    call("POST", f"/groups/{mixed}/members", {"userId": mix_b}, tok=tok_a)
    call("POST", "/expenses", {
        "groupId": mixed, "title": "Mixed dinner", "amountMinor": 30000,
        "splitType": "EQUAL", "participantIds": [mix_a, mix_b], "paidByUserId": mix_a,
    }, tok=tok_a)
    call("POST", "/expenses", {
        "groupId": None, "title": "Mixed coffee", "amountMinor": 20000,
        "splitType": "EQUAL", "participantIds": [mix_a, mix_b], "paidByUserId": mix_a,
    }, tok=tok_a)

    # 20000 covers the whole 15000 group debt and 5000 of the 10000 coffee debt:
    # one call, two settlement rows, one payment as far as the user is concerned.
    call("POST", "/settlements", {
        "payerUserId": mix_b, "paidToUserId": mix_a, "amountMinor": 20000, "method": "UPI",
    }, tok=tok_b)
    check(
        "mixed payment clears the group part",
        nets_of(call("GET", f"/groups/{mixed}/detail", tok=tok_b)) == {mix_a: 0, mix_b: 0},
        mixed,
    )
    mixed_balance = {b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=tok_b)}
    check(
        "mixed payment leaves the peer-to-peer part to settle",
        mixed_balance.get(mix_a, 0) == -5000,
        mixed_balance,
    )
    events = [e for e in call("GET", "/activity", tok=tok_b) if e["type"] == "settlement"]
    check(
        "a payment split across ledgers is one activity event",
        len(events) == 1 and events[0]["amountMinor"] == 20000,
        events,
    )
    call("POST", "/settlements", {
        "payerUserId": mix_b, "paidToUserId": mix_a, "amountMinor": 5000, "method": "UPI",
    }, tok=tok_b)
    check(
        "the rest of the peer-to-peer debt settles group-free",
        all(b["netMinor"] == 0 for b in call("GET", "/balances", tok=tok_b)),
        call("GET", "/balances", tok=tok_b),
    )

    # ---- a payment must not be booked where the group routes it elsewhere ----
    # Nets P -3000, A +3000, Y +4000, Q -4000 simplify to P->A and Q->Y. P also
    # owes Y 3000 outside the group, so paying Y must stay peer-to-peer: booking
    # it against the raw overlap would clear P's debt to A instead.
    (routed_p, routed_a, routed_y, routed_q), (tok_rp, tok_ra, tok_ry, tok_rq) = seed_users(
        f"route-{run_id}", ["Pia", "Arun", "Yash", "Quinn"]
    )
    routed = call("POST", "/groups", {"name": "Routed group"}, tok=tok_ra)["id"]
    for member in (routed_p, routed_y, routed_q):
        call("POST", f"/groups/{routed}/members", {"userId": member}, tok=tok_ra)
    call("POST", "/expenses", {
        "groupId": routed, "title": "Arun covered Pia", "amountMinor": 3000,
        "splitType": "EQUAL", "participantIds": [routed_p], "paidByUserId": routed_a,
    }, tok=tok_ra)
    call("POST", "/expenses", {
        "groupId": routed, "title": "Yash covered Quinn", "amountMinor": 4000,
        "splitType": "EQUAL", "participantIds": [routed_q], "paidByUserId": routed_y,
    }, tok=tok_ry)
    call("POST", "/expenses", {
        "groupId": None, "title": "Yash covered Pia outside", "amountMinor": 3000,
        "splitType": "EQUAL", "participantIds": [routed_p], "paidByUserId": routed_y,
    }, tok=tok_ry)
    routed_detail = call("GET", f"/groups/{routed}/detail", tok=tok_rp)
    check(
        "group screen routes the payer's debt to a third person",
        nets_of(routed_detail) == {routed_a: 3000, routed_p: -3000, routed_y: 4000, routed_q: -4000}
        and {(d["fromUserId"], d["toUserId"], d["amountMinor"]) for d in routed_detail["simplifiedDebts"]}
        == {(routed_p, routed_a, 3000), (routed_q, routed_y, 4000)},
        routed_detail["simplifiedDebts"],
    )
    routed_balance = {
        b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=tok_rp)
        if b["netMinor"] != 0
    }
    check(
        "payer owes the group creditor and the peer-to-peer payee",
        routed_balance == {routed_a: -3000, routed_y: -3000},
        routed_balance,
    )
    call("POST", "/settlements", {
        "payerUserId": routed_p, "paidToUserId": routed_y, "amountMinor": 3000, "method": "UPI",
    }, tok=tok_rp)
    routed_after = call("GET", f"/groups/{routed}/detail", tok=tok_rp)
    check(
        "peer-to-peer payment is not booked into a group that routes it elsewhere",
        nets_of(routed_after) == nets_of(routed_detail)
        and call("GET", f"/settlements/groups/{routed}", tok=tok_rp) == [],
        routed_after["balances"],
    )
    routed_balance = {
        b["userId"]: b["netMinor"] for b in call("GET", "/balances", tok=tok_rp)
        if b["netMinor"] != 0
    }
    check(
        "peer-to-peer payment clears the pair that was actually paid",
        routed_balance == {routed_a: -3000},
        routed_balance,
    )
    # The transfer the group screen does show is still paid from the Settle tab.
    call("POST", "/settlements", {
        "payerUserId": routed_p, "paidToUserId": routed_a, "amountMinor": 3000, "method": "CASH",
    }, tok=tok_rp)
    routed_settled = call("GET", f"/groups/{routed}/detail", tok=tok_rp)
    check(
        "friend-level payment pays the transfer the group screen shows",
        nets_of(routed_settled) == {routed_a: 0, routed_p: 0, routed_y: 4000, routed_q: -4000}
        and {(d["fromUserId"], d["toUserId"], d["amountMinor"]) for d in routed_settled["simplifiedDebts"]}
        == {(routed_q, routed_y, 4000)},
        routed_settled["simplifiedDebts"],
    )
    check(
        "payer is square after both payments",
        all(b["netMinor"] == 0 for b in call("GET", "/balances", tok=tok_rp)),
        call("GET", "/balances", tok=tok_rp),
    )

    # ---- a settled group is never reused for an unrelated peer-to-peer debt ----
    call("POST", "/expenses", {
        "groupId": None, "title": "Tickets", "amountMinor": 40000,
        "splitType": "EQUAL", "participantIds": [mix_a, mix_b], "paidByUserId": mix_b,
    }, tok=tok_b)
    call("POST", "/settlements", {
        "payerUserId": mix_a, "paidToUserId": mix_b, "amountMinor": 20000, "method": "BANK",
    }, tok=tok_a)
    check(
        "a settled group is not reused for an unrelated debt",
        nets_of(call("GET", f"/groups/{mixed}/detail", tok=tok_a)) == {mix_a: 0, mix_b: 0},
        mixed,
    )
    check(
        "group-free debt clears the friend balance",
        all(b["netMinor"] == 0 for b in call("GET", "/balances", tok=tok_a)),
        call("GET", "/balances", tok=tok_a),
    )

    for gid, tok in ((older, tok_creditor), (newer, tok_creditor), (outsider, tok_creditor),
                     (mixed, tok_a), (routed, tok_ra)):
        call("DELETE", f"/groups/{gid}", tok=tok)
    check("settle attribution test groups cleaned up", True)


def run_team_expense_checks():
    """Any current member of a group may edit or delete its expenses (#42)."""
    owner_id, owner = sign_up("team-owner@example.com", "Tara")
    member_id, member = sign_up("team-member@example.com", "Mihir")
    third_id, third = sign_up("team-third@example.com", "Nisha")
    ids = (owner_id, member_id, third_id)
    gid = call("POST", "/groups", {"name": "Team ledger"}, tok=owner)["id"]
    for uid in ids[1:]:
        call("POST", f"/groups/{gid}/members", {"userId": uid}, tok=owner)

    def detail(tok=owner):
        return call("GET", f"/groups/{gid}/detail", tok=tok)

    def nets(tok=owner):
        return {b["userId"]: b["netMinor"] for b in detail(tok)["balances"]}

    # ---- a non-creator member edits the amount, then who is included ----
    created = call("POST", "/expenses", {
        "groupId": gid, "title": "Team dinner", "amountMinor": 30000,
        "splitType": "EQUAL", "participantIds": list(ids), "paidByUserId": ids[0],
    }, tok=owner)

    members_seen = detail(owner)["members"]
    check(
        "team members are caller-first and then by name",
        members_seen[0]["isSelf"] is True
        and [m["name"] for m in members_seen] == ["Tara", "Mihir", "Nisha"],
        [m["name"] for m in members_seen],
    )

    exp = detail(member)["expenses"][0]
    check(
        "every member can edit and delete a shared expense",
        exp.get("canEdit") is True and exp.get("canDelete") is True,
        exp,
    )

    call("PATCH", f"/expenses/{created['id']}", {"amountMinor": 36000}, tok=member)
    after_edit = detail()
    check("member can change the amount", after_edit["expenses"][0]["amountMinor"] == 36000, after_edit["expenses"])
    check(
        "a member's amount change rebalances the group",
        {b["userId"]: b["netMinor"] for b in after_edit["balances"]}
        == {ids[0]: 24000, ids[1]: -12000, ids[2]: -12000},
        after_edit["balances"],
    )

    call(
        "PATCH",
        f"/expenses/{created['id']}",
        {"participantIds": [ids[0], ids[2]], "splitType": "EQUAL"},
        tok=member,
    )
    after_remove = nets()
    check(
        "member can remove someone from an expense",
        after_remove == {ids[0]: 18000, ids[2]: -18000},
        after_remove,
    )

    # The removed participant is still a group member and keeps edit rights.
    call("PATCH", f"/expenses/{created['id']}", {"title": "Team dinner (fixed)"}, tok=third)
    third_view = detail(third)["expenses"][0]
    check(
        "removed participant still edits as a group member",
        third_view["title"] == "Team dinner (fixed)",
        third_view,
    )

    # Outsiders are still refused.
    call("PATCH", f"/expenses/{created['id']}", {"title": "Hijacked"}, tok=A, expect=403)
    call("DELETE", f"/expenses/{created['id']}", tok=A, expect=403)
    check("outsiders cannot edit or delete a group expense", True)

    # Any member can delete it, and the balances go back to zero.
    call("DELETE", f"/expenses/{created['id']}", tok=member)
    detail_after_delete = detail()
    check(
        "member can delete the expense",
        detail_after_delete["expenses"] == []
        and all(b["netMinor"] == 0 for b in detail_after_delete["balances"]),
        detail_after_delete,
    )

    # ---- a member edits a multi-payer expense: payers and shares rescale ----
    two_payer = call("POST", "/expenses", {
        "groupId": gid, "title": "Team cab", "amountMinor": 5000,
        "splitType": "EQUAL", "participantIds": [ids[0], ids[1]],
        "payments": [
            {"userId": ids[0], "amountMinor": 3000},
            {"userId": ids[1], "amountMinor": 2000},
        ],
    }, tok=owner)
    call("PATCH", f"/expenses/{two_payer['id']}", {"amountMinor": 6000}, tok=member)
    cab = detail()
    check("member can edit a multi-payer expense", cab["expenses"][0]["amountMinor"] == 6000, cab["expenses"])
    paid = {m["id"]: m.get("paidMinor") for m in cab["members"]}
    check(
        "multi-payer amounts rescale proportionally",
        paid.get(ids[0]) == 3600 and paid.get(ids[1]) == 2400,
        paid,
    )
    check(
        "multi-payer shares and nets rescale",
        {b["userId"]: b["netMinor"] for b in cab["balances"]}
        == {ids[0]: 600, ids[1]: -600},
        cab["balances"],
    )

    # A member cannot smuggle an outsider into the split.
    call(
        "PATCH",
        f"/expenses/{two_payer['id']}",
        {"participantIds": [ids[0], ids[1], UA]},
        tok=member,
        expect=403,
    )
    unchanged = detail()["expenses"][0]
    check(
        "a member cannot add a non-member to an expense",
        unchanged["amountMinor"] == 6000 and unchanged["participantCount"] == 2,
        unchanged,
    )

    call("DELETE", f"/expenses/{two_payer['id']}", tok=member)

    # ---- deleting a settled expense keeps the recorded payment ----
    # The money moved, so removing the expense leaves the reverse debt rather
    # than silently dropping a real-world payment.
    settled = call("POST", "/expenses", {
        "groupId": gid, "title": "Settled dinner", "amountMinor": 10000,
        "splitType": "EQUAL", "participantIds": [ids[0], ids[1]], "paidByUserId": ids[0],
    }, tok=owner)
    call("POST", "/settlements", {
        "groupId": gid, "payerUserId": ids[1], "paidToUserId": ids[0],
        "amountMinor": 5000, "method": "UPI",
    }, tok=member)
    square = nets()
    check("settled expense leaves the group square", all(v == 0 for v in square.values()), square)
    call("DELETE", f"/expenses/{settled['id']}", tok=owner)
    reverse = nets()
    check(
        "deleting a settled expense keeps the payment, so the group owes it back",
        reverse == {ids[0]: -5000, ids[1]: 5000},
        reverse,
    )

    # ---- group-less expenses stay creator-only ----
    personal = call("POST", "/expenses", {
        "groupId": None, "title": "Personal loan", "amountMinor": 10000,
        "splitType": "EQUAL", "participantIds": [ids[0], ids[1]], "paidByUserId": ids[0],
    }, tok=owner)
    call("PATCH", f"/expenses/{personal['id']}", {"amountMinor": 20000}, tok=member, expect=403)
    call("DELETE", f"/expenses/{personal['id']}", tok=member, expect=403)
    check("group-less expenses stay creator-only", True)

    call("DELETE", f"/expenses/{personal['id']}", tok=owner)
    call("DELETE", f"/groups/{gid}", tok=owner)
    check("team expense test cleaned up", True)


def run_expense_edit_payments_checks():
    """Editing payers (#47): PATCH payments[] rewrites the logical expense in one batch."""
    edit_a, tok_a = sign_up("edit-a@example.com", "Ana")
    edit_b, tok_b = sign_up("edit-b@example.com", "Ben")
    edit_c, _ = sign_up("edit-c@example.com", "Cleo")
    edit_out, tok_out = sign_up("edit-outsider@example.com", "Otto")  # never a group member
    gid = call("POST", "/groups", {"name": "Edit payers"}, tok=tok_a)["id"]
    for uid in (edit_b, edit_c):
        call("POST", f"/groups/{gid}/members", {"userId": uid}, tok=tok_a)

    def detail(tok=tok_a):
        return call("GET", f"/groups/{gid}/detail", tok=tok)

    def nets(tok=tok_a):
        return {b["userId"]: b["netMinor"] for b in detail(tok)["balances"]}

    def expense(expense_id, tok=tok_a):
        found = [e for e in detail(tok)["expenses"] if e["id"] == expense_id]
        assert len(found) == 1, f"expected one logical expense {expense_id}, got {detail(tok)['expenses']}"
        return found[0]

    def shares_of(entry):
        return {s["userId"]: s["amountMinor"] for s in entry["shares"]}

    def payments_of(entry):
        # User ids are server-generated now; order by amount (then id) so the
        # assertions do not depend on which random id sorts first in D1.
        return sorted(
            ((p["userId"], p["amountMinor"]) for p in entry["payments"]),
            key=lambda item: (-item[1], item[0]),
        )

    # ---- a single-payer EQUAL expense, edited into two payers ----
    created = call("POST", "/expenses", {
        "groupId": gid, "title": "Edit dinner", "amountMinor": 30000,
        "splitType": "EQUAL", "participantIds": [edit_a, edit_b], "paidByUserId": edit_a,
    }, tok=tok_a)
    first_id = created["id"]
    before = expense(first_id)
    check(
        "a new expense reports one payer and both stored shares",
        before["payerCount"] == 1
        and payments_of(before) == [(edit_a, 30000)]
        and shares_of(before) == {edit_a: 15000, edit_b: 15000}
        and before["amountMinor"] == 30000,
        before,
    )
    created_at = before["createdAt"]

    # A different member (not the creator) changes who fronted the money.
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [
            {"userId": edit_a, "amountMinor": 20000},
            {"userId": edit_b, "amountMinor": 10000},
        ],
    }, tok=tok_b)
    multi = expense(first_id)
    check(
        "single payer -> two payers",
        multi["payerCount"] == 2
        and payments_of(multi) == [(edit_a, 20000), (edit_b, 10000)],
        multi,
    )
    check(
        "detail shares still sum to the total after a payer edit",
        sum(s["amountMinor"] for s in multi["shares"]) == multi["amountMinor"] == 30000,
        multi["shares"],
    )
    check(
        "detail payments sum to the total after a payer edit",
        sum(p["amountMinor"] for p in multi["payments"]) == multi["amountMinor"],
        multi["payments"],
    )
    check(
        "the rewritten split is the requested EQUAL split exactly",
        shares_of(multi) == {edit_a: 15000, edit_b: 15000},
        multi["shares"],
    )
    check(
        "balances follow the new payer split",
        nets() == {edit_a: 5000, edit_b: -5000},
        nets(),
    )
    check(
        "a payer edit keeps the logical id and creation date",
        multi["id"] == first_id and multi["createdAt"] == created_at,
        multi,
    )
    check(
        "a non-creator member can change payers",
        multi["canEdit"] is True and multi["canDelete"] is True,
        multi,
    )
    stored = d1(f"SELECT created_by, created_at FROM expenses WHERE id = '{first_id}';")
    check(
        "the payer rewrite preserves the creator and the date",
        f'"created_by": "{edit_a}"' in stored and f'"created_at": {created_at}' in stored,
        stored,
    )

    # Splitting one logical expense into two sibling rows must not double-count it.
    group_totals = {g["id"]: g for g in call("GET", "/groups", tok=tok_a)}
    check(
        "a payer rewrite keeps the group total on the detail feed",
        detail()["totalSpentMinor"] == 30000
        and detail(tok_b)["totalSpentMinor"] == 30000,
        detail()["totalSpentMinor"],
    )
    check(
        "a payer rewrite keeps the /groups total and net",
        group_totals[gid]["totalSpentMinor"] == 30000
        and group_totals[gid]["netForMeMinor"] == 5000,
        group_totals.get(gid),
    )
    events = [e for e in call("GET", "/activity", tok=tok_a) if e["type"] == "expense"]
    check(
        "activity still shows one event for the rewritten logical expense",
        len(events) == 1
        and events[0]["id"] == first_id
        and events[0]["title"] == "Edit dinner"
        and events[0]["amountMinor"] == 30000,
        events,
    )

    # ---- a second PATCH by the same id (multi -> single) ----
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": edit_a, "amountMinor": 30000}],
    }, tok=tok_b)
    single = expense(first_id)
    check(
        "two payers -> one payer",
        single["payerCount"] == 1
        and payments_of(single) == [(edit_a, 30000)]
        and {s["userId"]: s["amountMinor"] for s in single["shares"]}
        == {edit_a: 15000, edit_b: 15000},
        single,
    )
    check(
        "balances return to the single-payer values",
        nets() == {edit_a: 15000, edit_b: -15000},
        nets(),
    )
    check(
        "a second edit by the same id keeps id and creation date",
        single["id"] == first_id and single["createdAt"] == created_at,
        single,
    )

    # ---- a payer does not have to be a participant (someone fronts for others) ----
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": edit_c, "amountMinor": 30000}],
    }, tok=tok_b)
    fronted = expense(first_id)
    check(
        "a non-participant group member may be the payer",
        payments_of(fronted) == [(edit_c, 30000)]
        and shares_of(fronted) == {edit_a: 15000, edit_b: 15000}
        and nets() == {edit_a: -15000, edit_b: -15000, edit_c: 30000},
        {"payments": fronted["payments"], "nets": nets()},
    )
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": edit_a, "amountMinor": 30000}],
    }, tok=tok_b)

    # ---- invalid payer edits are refused and change nothing ----
    guarded = (expense(first_id), nets())
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [
            {"userId": edit_a, "amountMinor": 20000},
            {"userId": edit_b, "amountMinor": 5000},
        ],
    }, tok=tok_b, expect=400)
    check("payer amounts that miss the total are rejected", True)
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": edit_a, "amountMinor": 0}],
    }, tok=tok_b, expect=400)
    check("a zero payer amount is rejected", True)
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": "", "amountMinor": 30000}],
    }, tok=tok_b, expect=400)
    check("a payer without a userId is rejected", True)
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": "edit-ghost", "amountMinor": 30000}],
    }, tok=tok_b, expect=400)
    check("an unknown payer is rejected", True)
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": edit_out, "amountMinor": 30000}],
    }, tok=tok_b, expect=403)
    check("a non-member payer is rejected", True)
    after_refusals = expense(first_id)
    check(
        "refused payer edits leave the expense and balances untouched",
        after_refusals["payments"] == guarded[0]["payments"]
        and after_refusals["shares"] == guarded[0]["shares"]
        and after_refusals["amountMinor"] == guarded[0]["amountMinor"]
        and nets() == guarded[1],
        {"expense": after_refusals, "nets": nets()},
    )

    # ---- an unchanged full-body PATCH must not move a single paisa ----
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [
            {"userId": edit_a, "amountMinor": 20000},
            {"userId": edit_b, "amountMinor": 10000},
        ],
    }, tok=tok_b)
    unchanged = expense(first_id)
    check(
        "a third edit by the same id lands on two payers",
        unchanged["payerCount"] == 2 and unchanged["id"] == first_id,
        unchanged,
    )
    round_trip = {
        "title": unchanged["title"],
        "amountMinor": unchanged["amountMinor"],
        "participantIds": unchanged["participantIds"],
        "splitType": unchanged["splitType"],
        "participants": shares_of(unchanged),
        "payments": unchanged["payments"],
    }
    nets_before = nets()
    call("PATCH", f"/expenses/{first_id}", round_trip, tok=tok_b)
    noop = expense(first_id)
    check(
        "saving an unchanged expense keeps every share identical",
        noop["shares"] == unchanged["shares"] and noop["payments"] == unchanged["payments"],
        {"before": unchanged["shares"], "after": noop["shares"]},
    )
    check(
        "saving an unchanged expense keeps every balance identical",
        nets() == nets_before,
        {"before": nets_before, "after": nets()},
    )

    # ---- title-only and amount-only edits keep working (payments untouched) ----
    call("PATCH", f"/expenses/{first_id}", {"title": "Edit dinner (fixed)"}, tok=tok_b)
    renamed = expense(first_id)
    check(
        "a title-only edit leaves the shares alone",
        renamed["title"] == "Edit dinner (fixed)"
        and renamed["shares"] == noop["shares"]
        and nets() == nets_before,
        renamed,
    )
    call("PATCH", f"/expenses/{first_id}", {"amountMinor": 40000}, tok=tok_b)
    doubled = expense(first_id)
    check(
        "an amount-only edit rescales payers and shares to the new total",
        doubled["amountMinor"] == 40000
        and sum(p["amountMinor"] for p in doubled["payments"]) == 40000
        and sum(s["amountMinor"] for s in doubled["shares"]) == 40000
        and doubled["id"] == first_id
        and doubled["createdAt"] == created_at,
        doubled,
    )
    # A real multi-payer re-split allocates each payer row independently, so a
    # person's total can land a paisa off their logical target (here 20001/19999
    # against 20000/20000). The sum invariant still has to hold exactly.
    check(
        "an amount-only edit keeps every share within a paisa of its target",
        all(abs(shares_of(doubled)[uid] - 20000) <= 1 for uid in (edit_a, edit_b))
        and shares_of(doubled)[edit_a] + shares_of(doubled)[edit_b] == 40000,
        shares_of(doubled),
    )
    check(
        "the amount edit keeps the group total on the detail feed",
        detail()["totalSpentMinor"] == 40000,
        detail()["totalSpentMinor"],
    )
    check(
        "the amount edit keeps both payers and rebalances",
        doubled["payerCount"] == 2
        and payments_of(doubled) == [(edit_a, 26667), (edit_b, 13333)]
        and sum(nets().values()) == 0
        and nets()[edit_a] > 0 and nets()[edit_b] < 0,
        {"payments": doubled["payments"], "nets": nets()},
    )

    # ---- a split-type change is persisted, not merely applied to the shares ----
    typed = call("POST", "/expenses", {
        "groupId": gid, "title": "Typed split", "amountMinor": 20000,
        "splitType": "EQUAL", "participantIds": [edit_a, edit_b], "paidByUserId": edit_a,
    }, tok=tok_a)
    call("PATCH", f"/expenses/{typed['id']}", {
        "title": "Typed split", "amountMinor": 20000, "splitType": "EXACT",
        "participants": {edit_a: 5000, edit_b: 15000},
        "payments": [{"userId": edit_a, "amountMinor": 20000}],
    }, tok=tok_a)
    typed_after = expense(typed["id"])
    check(
        "a split-type change is stored, not just applied to the shares",
        typed_after["splitType"] == "EXACT"
        and shares_of(typed_after) == {edit_a: 5000, edit_b: 15000},
        typed_after,
    )

    # ---- a no-op save is exact even when a participant's slice is zero ----
    zero = call("POST", "/expenses", {
        "groupId": gid, "title": "Zero slice", "amountMinor": 30000,
        "splitType": "EXACT", "participants": {edit_a: 30000, edit_b: 0},
        "payments": [{"userId": edit_a, "amountMinor": 15000},
                     {"userId": edit_b, "amountMinor": 15000}],
    }, tok=tok_a)
    zero_before = expense(zero["id"])
    call("PATCH", f"/expenses/{zero['id']}", {
        "title": "Zero slice", "amountMinor": 30000, "splitType": "EXACT",
        "participantIds": [edit_a, edit_b],
        "participants": {edit_a: 30000, edit_b: 0},
        "payments": [{"userId": edit_a, "amountMinor": 15000},
                     {"userId": edit_b, "amountMinor": 15000}],
    }, tok=tok_a)
    zero_after = expense(zero["id"])
    check(
        "a no-op edit with a zero-slice participant keeps every share",
        shares_of(zero_after) == shares_of(zero_before)
        and payments_of(zero_after) == payments_of(zero_before),
        {"before": zero_before["shares"], "after": zero_after["shares"]},
    )

    call("DELETE", f"/expenses/{typed['id']}", tok=tok_a)
    call("DELETE", f"/expenses/{zero['id']}", tok=tok_a)

    # ---- an outsider still cannot edit the expense ----
    call("PATCH", f"/expenses/{first_id}", {
        "payments": [{"userId": edit_out, "amountMinor": 40000}],
    }, tok=tok_out, expect=403)
    check("a non-member cannot edit payers at all", True)

    # ---- the stable id still deletes the whole logical expense ----
    call("DELETE", f"/expenses/{first_id}", tok=tok_b)
    final = detail()
    check(
        "delete by the stable id removes every payer row",
        final["expenses"] == [] and all(b["netMinor"] == 0 for b in final["balances"]),
        final,
    )

    call("DELETE", f"/groups/{gid}", tok=tok_a)
    check("edit-payers test cleaned up", True)


def run_account_deletion_checks():
    """In-app account deletion (#17): erases identity, revokes sessions, keeps shared ledgers correct."""
    del_owner, tok_owner = sign_up("del-owner@example.com", "Dana")
    del_friend, tok_friend = sign_up("del-friend@example.com", "Femi")

    shared_gid = call("POST", "/groups", {"name": "Shared ledger"}, tok=tok_owner)["id"]
    call("POST", f"/groups/{shared_gid}/members", {"userId": del_friend}, tok=tok_owner)
    call("POST", "/expenses", {
        "groupId": shared_gid, "title": "Shared dinner", "amountMinor": 30000,
        "splitType": "EQUAL", "participantIds": [del_owner, del_friend], "paidByUserId": del_owner,
    }, tok=tok_owner)
    solo_gid = call("POST", "/groups", {"name": "Solo ledger"}, tok=tok_owner)["id"]
    call("POST", "/expenses", {
        "groupId": solo_gid, "title": "Solo lunch", "amountMinor": 5000,
        "splitType": "EQUAL", "participantIds": [del_owner], "paidByUserId": del_owner,
    }, tok=tok_owner)
    call("POST", "/devices", {"token": "del-device-token"}, tok=tok_owner)

    before = call("GET", f"/groups/{shared_gid}/detail", tok=tok_friend)
    check("shared ledger exists before deletion", before["totalSpentMinor"] == 30000, before["totalSpentMinor"])

    deleted = call("DELETE", "/me", tok=tok_owner)
    check("delete account answers deleted", deleted.get("status") == "deleted", deleted)

    # ---- identity is gone ----
    rows_txt = d1(f"SELECT email, phone, name, avatar_url, upi_id FROM users WHERE id = '{del_owner}';")
    check(
        "deleted account keeps no personal identifiers",
        '"email": null' in rows_txt
        and '"phone": null' in rows_txt
        and '"avatar_url": null' in rows_txt
        and '"upi_id": null' in rows_txt
        and "Deleted account" in rows_txt,
        rows_txt,
    )
    call("GET", f"/users/find?email={del_owner}@example.com", tok=tok_friend, expect=404)
    check("deleted email is no longer discoverable", True)

    # ---- every credential is dead ----
    call("GET", "/me", tok=tok_owner, expect=401)
    check("a deleted account's bearer session is rejected", True)
    auth_rows = d1(
        f'SELECT '
        f'(SELECT COUNT(*) FROM "user" WHERE id = \'{del_owner}\') AS users, '
        f'(SELECT COUNT(*) FROM "session" WHERE userId = \'{del_owner}\') AS sessions, '
        f'(SELECT COUNT(*) FROM "account" WHERE userId = \'{del_owner}\') AS accounts;'
    )
    check(
        "better-auth user, sessions and linked accounts are deleted",
        auth_rows.count('"users": 0') == 1
        and auth_rows.count('"sessions": 0') == 1
        and auth_rows.count('"accounts": 0') == 1,
        auth_rows,
    )
    dead_status, dead_body, _ = auth_post(
        "/api/auth/sign-in/email",
        {"email": "del-owner@example.com", "password": PASSWORD},
    )
    check(
        "a deleted account cannot sign in again",
        dead_status == 401 and dead_body.get("code") == "INVALID_EMAIL_OR_PASSWORD",
        (dead_status, dead_body),
    )
    devices_txt = d1(f"SELECT COUNT(*) AS n FROM device_tokens WHERE user_id = '{del_owner}';")
    check("the device token is removed", '"n": 0' in devices_txt, devices_txt)

    # ---- a ledger with nobody else in it goes completely ----
    solo_txt = d1(f"SELECT COUNT(*) AS n FROM groups WHERE id = '{solo_gid}';")
    solo_expenses = d1(f"SELECT COUNT(*) AS n FROM expenses WHERE group_id = '{solo_gid}';")
    check(
        "a group where the caller was the only member is deleted",
        '"n": 0' in solo_txt and '"n": 0' in solo_expenses,
        {"groups": solo_txt, "expenses": solo_expenses},
    )

    # ---- a shared ledger stays, under a neutral placeholder ----
    after = call("GET", f"/groups/{shared_gid}/detail", tok=tok_friend)
    names = [m["name"] for m in after["members"]]
    nets = {b["userId"]: b["netMinor"] for b in after["balances"]}
    exp = after["expenses"][0]
    share_ids = sorted(s["userId"] for s in exp["shares"])
    check(
        "shared ledger survives with a neutral placeholder member",
        after["totalSpentMinor"] == 30000
        and names == ["Femi", "Deleted account"]
        and share_ids == sorted([del_owner, del_friend]),
        {"members": names, "total": after["totalSpentMinor"], "shares": exp["shares"]},
    )
    check(
        "everyone else's balances are unchanged by the deletion",
        nets.get(del_friend) == -15000 and nets.get(del_owner) == 15000,
        nets,
    )
    call("DELETE", "/me", tok=tok_owner, expect=401)
    check("a deleted account's session cannot call /me again", True)
    me = call("GET", "/me", tok=tok_friend)
    check("the other member's account is untouched", me["id"] == del_friend, me)

    # The creator's auth identity is gone, so clean the remaining test ledger
    # directly from D1 (no live account can own a group for a deleted user).
    for sql in (
        f"DELETE FROM expense_shares WHERE expense_id IN (SELECT id FROM expenses WHERE group_id = '{shared_gid}');",
        f"DELETE FROM settlements WHERE group_id = '{shared_gid}';",
        f"DELETE FROM expenses WHERE group_id = '{shared_gid}';",
        f"DELETE FROM memberships WHERE group_id = '{shared_gid}';",
        f"DELETE FROM groups WHERE id = '{shared_gid}';",
    ):
        d1(sql)
    check("account-deletion test cleaned up", True)


def run_checks():
    run_auth_checks()
    # ---- group + multi-payer expense ----
    group = call("POST", "/groups", {"name": "Goa Trip"})
    gid = group["id"]
    call("POST", f"/groups/{gid}/members", {"userId": UB})

    created = call(
        "POST",
        "/expenses",
        {
            "groupId": gid,
            "title": "Dinner",
            "amountMinor": 10000,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "payments": [
                {"userId": UA, "amountMinor": 6000},
                {"userId": UB, "amountMinor": 4000},
            ],
        },
    )
    detail = call("GET", f"/groups/{gid}/detail")
    check("multi-payer expense appears once", len(detail["expenses"]) == 1, detail["expenses"])
    exp = detail["expenses"][0]
    check("logical total is 10000", exp["amountMinor"] == 10000, exp)
    check("payer count is 2", exp["payerCount"] == 2, exp)
    check("share is half", exp["myShareMinor"] == 5000, exp)
    check("participants are 2", exp["participantCount"] == 2, exp)
    check("worst case count present", detail["worstCasePayments"] == 1, detail["worstCasePayments"])
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check("nets are balanced", nets == {UA: 1000, UB: -1000}, detail["balances"])
    check("one simplified transfer", len(detail["simplifiedDebts"]) == 1, detail["simplifiedDebts"])
    check(
        "the caller comes first in the member list",
        detail["members"][0]["isSelf"] is True,
        detail["members"],
    )
    check(
        "members are ordered by name after the caller",
        [m["name"] for m in detail["members"]] == ["Alice", "Bob"],
        [m["name"] for m in detail["members"]],
    )

    member_paid = {m["id"]: m.get("paidMinor") for m in detail["members"]}
    check("member spend is broken down", member_paid == {UA: 6000, UB: 4000}, member_paid)
    check("creator can delete own expense", exp.get("canDelete") is True, exp)
    detail_b = call("GET", f"/groups/{gid}/detail", tok=B)
    check(
        "each member sees themselves first",
        detail_b["members"][0]["isSelf"] is True
        and [m["name"] for m in detail_b["members"]] == ["Bob", "Alice"],
        [m["name"] for m in detail_b["members"]],
    )
    check(
        "every member can edit and delete a shared expense",
        detail_b["expenses"][0].get("canEdit") is True and detail_b["expenses"][0].get("canDelete") is True,
        detail_b["expenses"][0],
    )
    call("PATCH", f"/expenses/{created['id']}", {"title": "Dinner (by Bob)"}, tok=B)
    check(
        "a non-creator member can rename the expense",
        call("GET", f"/groups/{gid}/detail", tok=B)["expenses"][0]["title"] == "Dinner (by Bob)",
        call("GET", f"/groups/{gid}/detail", tok=B)["expenses"][0],
    )
    me = call("GET", "/me")
    check("me reports total spent", me.get("totalSpentMinor") == 6000, me)
    check("me reports expense count", me.get("expenseCount") == 1, me)

    spend = call("GET", "/spend")
    check("spend total matches paid amount", spend.get("totalSpentMinor") == 6000, spend)
    check("spend this month matches", spend.get("thisMonthSpentMinor") == 6000, spend)
    check("spend reports one expense", spend.get("totalExpenseCount") == 1, spend)
    check(
        "spend month breakdown present",
        any(m.get("spentMinor") == 6000 for m in spend.get("months", [])),
        spend.get("months"),
    )

    groups = call("GET", "/groups")
    check("group summary total", groups[0]["totalSpentMinor"] == 10000, groups)
    check("group summary net", groups[0]["netForMeMinor"] == 1000, groups)

    balances = call("GET", "/balances")
    check(
        "friend balance 1000",
        {b["userId"]: b["netMinor"] for b in balances} == {UB: 1000},
        balances,
    )

    # ---- edit total: payer amounts + shares must both rescale ----
    call("PATCH", f"/expenses/{created['id']}", {"title": "Dinner (bigger)", "amountMinor": 20000})
    detail = call("GET", f"/groups/{gid}/detail")
    exp = detail["expenses"][0]
    check("edited total", exp["amountMinor"] == 20000, exp)
    check("edited myShare", exp["myShareMinor"] == 10000, exp)
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check("edited nets", nets == {UA: 2000, UB: -2000}, nets)
    check("edited title", exp["title"] == "Dinner (bigger)", exp)

    # ---- exact split ----
    exact = call(
        "POST",
        "/expenses",
        {
            "groupId": gid,
            "title": "Cab",
            "amountMinor": 10000,
            "splitType": "EXACT",
            "participants": {UA: 7000, UB: 3000},
            "paidByUserId": UA,
        },
    )
    detail = call("GET", f"/groups/{gid}/detail")
    check("two logical expenses", len(detail["expenses"]) == 2, detail["expenses"])
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check("exact split nets", nets == {UA: 5000, UB: -5000}, nets)
    check(
        "one transfer covers both",
        len(detail["simplifiedDebts"]) == 1 and detail["simplifiedDebts"][0]["amountMinor"] == 5000,
        detail["simplifiedDebts"],
    )

    # ---- editing only the title of an EXACT expense must not change shares ----
    call("PATCH", f"/expenses/{exact['id']}", {"title": "Cab ride"})
    detail = call("GET", f"/groups/{gid}/detail")
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check("exact split preserved on title edit", nets == {UA: 5000, UB: -5000}, nets)

    # ---- editing the total of an EXACT expense keeps the 70/30 proportion ----
    call("PATCH", f"/expenses/{exact['id']}", {"amountMinor": 20000})
    detail = call("GET", f"/groups/{gid}/detail")
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check("exact proportions scale with total", nets == {UA: 8000, UB: -8000}, nets)
    check(
        "double-size exact expense",
        [e for e in detail["expenses"] if e["id"] == exact["id"]][0]["amountMinor"] == 20000,
        detail["expenses"],
    )

    # ---- activity: no duplicate rows, correct myShare ----
    activity = call("GET", "/activity")
    exp_events = [e for e in activity if e["type"] == "expense"]
    check("two expense events", len(exp_events) == 2, exp_events)
    big = [e for e in exp_events if e["title"] == "Dinner (bigger)"][0]
    check("activity myShare across payers", big["myShareMinor"] == 10000, big)
    check("activity group name", big["groupName"] == "Goa Trip", big)
    check("activity participants", big["participantCount"] == 2, big)
    check("no settlements yet", [e for e in activity if e["type"] == "settlement"] == [], activity)

    # ---- settle the whole group debt, but never more than is outstanding ----
    call(
        "POST",
        "/settlements",
        {
            "groupId": gid,
            "payerUserId": UB,
            "paidToUserId": UA,
            "amountMinor": 8001,
            "method": "UPI",
        },
        expect=400,
    )
    check("group settlement over the outstanding balance is rejected", True)
    call(
        "POST",
        "/settlements",
        {
            "groupId": gid,
            "payerUserId": UB,
            "paidToUserId": UA,
            "amountMinor": 8000,
            "method": "UPI",
        },
    )
    check("group settlement of the exact outstanding balance is accepted", True)
    detail = call("GET", f"/groups/{gid}/detail")
    nets = {b["userId"]: b["netMinor"] for b in detail["balances"]}
    check("group settled to zero", all(v == 0 for v in nets.values()), nets)
    check("no transfers after settle", detail["simplifiedDebts"] == [], detail["simplifiedDebts"])
    check("worst case present after settle", detail["worstCasePayments"] == 0, detail["worstCasePayments"])

    activity = call("GET", "/activity")
    check("settlement in activity", len([e for e in activity if e["type"] == "settlement"]) == 1, activity)

    # ---- group-less expense ----
    call(
        "POST",
        "/expenses",
        {
            "groupId": None,
            "title": "Coffee",
            "amountMinor": 3000,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "paidByUserId": UA,
        },
    )
    balances = call("GET", "/balances")
    check(
        "group-less expense hits friend balance",
        {b["userId"]: b["netMinor"] for b in balances} == {UB: 1500},
        balances,
    )
    # user-b owes user-a 1500 from Coffee: overpaying is refused, exact is fine.
    call(
        "POST",
        "/settlements",
        {"payerUserId": UB, "paidToUserId": UA, "amountMinor": 1600, "method": "CASH"},
        expect=400,
    )
    check("group-less settlement over the outstanding balance is rejected", True)
    call(
        "POST",
        "/settlements",
        {"payerUserId": UB, "paidToUserId": UA, "amountMinor": 1500, "method": "CASH"},
    )
    check("group-less settlement of the exact outstanding balance is accepted", True)

    # ---- group-less authorization: caller must be involved ----
    call(
        "POST",
        "/expenses",
        {
            "groupId": None,
            "title": "Forged debt",
            "amountMinor": 1000,
            "splitType": "EQUAL",
            "participantIds": [UB, UC],
            "payments": [{"userId": UB, "amountMinor": 1000}],
        },
        expect=403,
    )
    check("outsider cannot fabricate a personal debt", True)
    call(
        "POST",
        "/expenses",
        {
            "groupId": None,
            "title": "Accepted debt",
            "amountMinor": 1000,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "payments": [{"userId": UB, "amountMinor": 1000}],
        },
    )
    check("participant can accept a debt paid by someone else", True)
    call(
        "POST",
        "/expenses",
        {
            "groupId": None,
            "title": "Shared lunch",
            "amountMinor": 700,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "paidByUserId": UA,
        },
    )
    check("payer may split a personal expense with another member", True)

    # ---- friend lookup by email (what the add-expense picker calls) ----
    found = call("GET", "/users/find?email=user-c@example.com")
    check("find user by email", found["id"] == UC, found)
    # An email lookup must not disclose anything beyond the name (privacy policy, section 6).
    check("find user by email never discloses a phone number", not found.get("phone"), found)
    # someone you're square with is still a valid split partner
    call(
        "POST",
        "/expenses",
        {
            "groupId": None,
            "title": "Museum",
            "amountMinor": 2000,
            "splitType": "EQUAL",
            "participantIds": [UA, UC],
            "paidByUserId": UA,
        },
    )
    balances = {b["userId"]: b["netMinor"] for b in call("GET", "/balances")}
    check("split with a zero-balance friend works", balances.get(UC) == 1000, balances)
    call("GET", "/users/find?email=nobody@example.com", expect=404)
    call("GET", "/users/find?email=not-an-email", expect=400)

    # ---- invite page: group id validation, escaping and headers ----
    status, _, _ = page_full("/invite/not-a-uuid")
    check("non-uuid invite is rejected", status == 404, status)
    status, _, _ = page_full("/invite/00000000-0000-4000-8000-000000000000")
    check("unknown group invite is rejected", status == 404, status)
    invite_group = call("POST", "/groups", {"name": "Invite Test"})
    igid = invite_group["id"]
    status, invite, headers = page_full(f"/invite/{igid}")
    check("valid invite serves the page", status == 200 and f'href="intent://invite/{igid}#' in invite, invite[:120])
    check(
        "invite page sets nosniff",
        headers.get("X-Content-Type-Options") == "nosniff",
        headers.get("X-Content-Type-Options"),
    )

    # ---- validation ----
    call(
        "POST",
        "/expenses",
        {
            "groupId": gid,
            "title": "Bad",
            "amountMinor": 100.5,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "paidByUserId": UA,
        },
        expect=400,
    )
    call(
        "POST",
        "/expenses",
        {
            "groupId": gid,
            "title": "Outsider",
            "amountMinor": 1000,
            "splitType": "EQUAL",
            "participantIds": [UA, UC],
            "paidByUserId": UA,
        },
        expect=403,
    )
    call(
        "POST",
        "/expenses",
        {
            "groupId": gid,
            "title": "Unbalanced payers",
            "amountMinor": 1000,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "payments": [{"userId": UA, "amountMinor": 400}],
        },
        expect=400,
    )
    call("POST", "/settlements", {"paidToUserId": "nobody", "amountMinor": 100, "method": "UPI"}, expect=400)
    call("POST", "/settlements", {"paidToUserId": UA, "amountMinor": 100, "method": "UPI"}, expect=400)

    # ---- percent + shares splits in a second group ----
    g2 = call("POST", "/groups", {"name": "Splits"})["id"]
    call("POST", f"/groups/{g2}/members", {"userId": UB})
    call(
        "POST",
        "/expenses",
        {
            "groupId": g2,
            "title": "Percent",
            "amountMinor": 4000,
            "splitType": "PERCENT",
            "participants": {UA: 25, UB: 75},
            "paidByUserId": UA,
        },
    )
    call(
        "POST",
        "/expenses",
        {
            "groupId": g2,
            "title": "Shares",
            "amountMinor": 3000,
            "splitType": "SHARES",
            "participants": {UA: 1, UB: 2},
            "paidByUserId": UA,
        },
    )
    detail2 = call("GET", f"/groups/{g2}/detail")
    nets = {b["userId"]: b["netMinor"] for b in detail2["balances"]}
    check("percent + shares nets", nets == {UA: 5000, UB: -5000}, nets)
    check("percent and shares both stored", len(detail2["expenses"]) == 2, detail2["expenses"])
    exact_event = [e for e in call("GET", "/activity") if e.get("title") == "Cab ride"][0]
    check("activity shows edited exact total", exact_event["amountMinor"] == 20000, exact_event)

    # ---- delete removes the whole logical expense ----
    call("DELETE", f"/expenses/{exact['id']}")
    detail = call("GET", f"/groups/{gid}/detail")
    check("delete removed both sibling rows", len(detail["expenses"]) == 1, detail["expenses"])

    # ---- legacy expenses with parent_id NULL stay editable and deletable ----
    legacy_id = str(uuid.uuid4())
    legacy_now = int(time.time() * 1000)
    d1(
        "INSERT INTO expenses (id, group_id, paid_by_user_id, title, amount_minor, "
        "split_type, currency, fx_rate_to_group, created_at, parent_id, created_by) "
        f"VALUES ('{legacy_id}', NULL, '{UA}', 'Legacy coffee', 1200, 'EQUAL', "
        f"'INR', 1.0, {legacy_now}, NULL, '{UA}');"
    )
    d1(
        "INSERT INTO expense_shares (expense_id, user_id, share_amount_minor) "
        f"VALUES ('{legacy_id}', '{UA}', 1200);"
    )
    call("PATCH", f"/expenses/{legacy_id}", {"title": "Legacy coffee fixed"})
    call("DELETE", f"/expenses/{legacy_id}")
    check("legacy NULL-parent expense can be edited and deleted", True)

    # ---- placeholder members can be added and claimed on join ----
    g3 = call("POST", "/groups", {"name": "Placeholder test"})["id"]
    call("POST", f"/groups/{g3}/members", {"userId": UB})
    dummy = call("POST", f"/groups/{g3}/dummies", {"name": "Cara placeholder"})
    check("dummy member created", dummy.get("isDummy") is True, dummy)
    detail3 = call("GET", f"/groups/{g3}/detail")
    dummy_row = [m for m in detail3["members"] if m["id"] == dummy["id"]]
    check("dummy appears as a group member", len(dummy_row) == 1 and dummy_row[0].get("isDummy") is True, detail3["members"])
    # ---- settle request emails (UPI intent) ----
    call("POST", "/settlements/request", {"toUserId": UB, "amountMinor": 5000}, expect=400)
    check("settle request requires requester UPI", True)
    call("PATCH", "/me", {"upiId": "alice@okhdfcbank"})
    settle_req = call("POST", "/settlements/request", {"toUserId": UB, "amountMinor": 5000})
    check("settle request email queued", settle_req.get("status") in ("sent", "logged"), settle_req)
    call("POST", "/settlements/request", {"toUserId": dummy["id"], "amountMinor": 5000}, expect=409)
    check("placeholder cannot receive a settle request", True)

    call("POST", "/expenses", {
        "groupId": g3,
        "title": "Placeholder dinner",
        "amountMinor": 9000,
        "splitType": "EQUAL",
        "participantIds": [UA, UB, dummy["id"]],
        "paidByUserId": UA,
    })
    call("POST", f"/groups/{g3}/join", {}, tok=C)
    claim = call("POST", f"/groups/{g3}/claim-dummy", {"dummyUserId": dummy["id"]}, tok=C)
    check("placeholder claimed on join", claim["status"] == "claimed", claim)
    detail3 = call("GET", f"/groups/{g3}/detail", tok=C)
    member_ids = [m["id"] for m in detail3["members"]]
    check("claimed placeholder removed", dummy["id"] not in member_ids, member_ids)
    check("claiming user is now a member", UC in member_ids, member_ids)
    nets3 = {b["userId"]: b["netMinor"] for b in detail3["balances"]}
    check("placeholder history moves to claimer", nets3.get(UC) == -3000, nets3)
    check("owner balance survives claim", nets3.get(UA) == 6000, nets3)
    call("POST", f"/groups/{g3}/claim-dummy", {"dummyUserId": dummy["id"]}, tok=C, expect=404)
    check("claimed placeholder cannot be claimed twice", True)
    call("DELETE", f"/groups/{g3}")
    check("placeholder test group cleaned up", True)

    # ---- group creation validates every member before writing anything ----
    call(
        "POST",
        "/groups",
        {"name": "Ghost group", "memberUserIds": [UB, "ghost-user"]},
        expect=400,
    )
    groups_now = call("GET", "/groups")
    check(
        "unknown member aborts group creation",
        all(g["name"] != "Ghost group" for g in groups_now),
        groups_now,
    )

    # ---- group name bounds + invite email ----
    call("POST", "/groups", {"name": "a" * 81}, expect=400)
    check("group name longer than 80 is rejected", True)
    bounded = call("POST", "/groups", {"name": "a" * 80})
    check("group name of exactly 80 is accepted", len(bounded["name"]) == 80, bounded)
    invite = call("POST", f"/groups/{bounded['id']}/invite-email", {"email": "friend@example.com"})
    check("invite email accepted", invite.get("status") in {"sent", "logged"}, invite)

    # ---- personal expense (single participant, no group) ----
    spend_before = call("GET", "/spend")["totalSpentMinor"]
    personal = call("POST", "/expenses", {
        "title": "Coffee",
        "amountMinor": 5000,
        "splitType": "EQUAL",
        "participantIds": [UA],
        "paidByUserId": UA,
    })
    check("personal expense accepted", personal.get("shareCount") == 1, personal)
    activity = call("GET", "/activity")
    personal_event = [e for e in activity if e.get("title") == "Coffee"][0]
    check("personal expense appears in activity", personal_event.get("participantCount") == 1, personal_event)
    spend_after = call("GET", "/spend")
    check(
        "personal expense counts toward spend",
        spend_after.get("totalSpentMinor") == spend_before + 5000,
        spend_after,
    )
    call("PATCH", f"/expenses/{personal['id']}", {"title": "Coffee (personal)"})
    check("personal expense can be edited", True)

    # ---- manage group: rename + delete (creator only) ----
    renamed = call("PATCH", f"/groups/{g2}", {"name": "Splits renamed"})
    check("group rename returns new name", renamed["name"] == "Splits renamed", renamed)
    renamed_detail = call("GET", f"/groups/{g2}/detail")
    check("renamed group reflected in detail", renamed_detail["name"] == "Splits renamed", renamed_detail["name"])
    call("PATCH", f"/groups/{g2}", {"name": "Not allowed"}, tok=B, expect=403)
    check("non-owner cannot rename group", True)
    call("DELETE", f"/groups/{g2}", tok=B, expect=403)
    check("non-owner cannot delete group", True)
    call("DELETE", f"/groups/{g2}")
    call("GET", f"/groups/{g2}/detail", expect=404)
    remaining = call("GET", "/groups")
    check("deleted group disappears from group list", all(g["id"] != g2 for g in remaining), remaining)

    # ---- single-participant group expense = one-to-one debt ----
    g4 = call("POST", "/groups", {"name": "Debt test"})["id"]
    call("POST", f"/groups/{g4}/members", {"userId": UB})
    debt = call(
        "POST",
        "/expenses",
        {
            "groupId": g4,
            "title": "Covered Bob's ticket",
            "amountMinor": 7500,
            "splitType": "EQUAL",
            "participantIds": [UB],
            "paidByUserId": UA,
        },
    )
    check("single-participant debt accepted", debt.get("shareCount") == 1, debt)
    debt_detail = call("GET", f"/groups/{g4}/detail")
    debt_nets = {b["userId"]: b["netMinor"] for b in debt_detail["balances"]}
    check(
        "debt nets to the full amount",
        debt_nets == {UA: 7500, UB: -7500},
        debt_nets,
    )
    # editing a single-participant debt must also be allowed
    call("PATCH", f"/expenses/{debt['id']}", {"amountMinor": 8000})
    debt_detail = call("GET", f"/groups/{g4}/detail")
    debt_nets = {b["userId"]: b["netMinor"] for b in debt_detail["balances"]}
    check(
        "edited debt nets to the new amount",
        debt_nets == {UA: 8000, UB: -8000},
        debt_nets,
    )
    call("DELETE", f"/groups/{g4}")
    check("debt test group cleaned up", True)

    run_debt_balance_checks()

    # ---- direct APK distribution through the Worker ----
    APK_URL = f"{BASE}/teramera.apk"
    version = call("GET", "/app/version")
    check("version endpoint reachable without auth", version["versionCode"] >= 1, version)
    check(
        "version endpoint returns the direct Worker APK URL",
        version.get("apkUrl") == APK_URL and version.get("storeUrl") == APK_URL,
        version,
    )
    _, ver_headers = raw_get("/app/version")
    check(
        "version endpoint is not cacheable",
        (ver_headers.get("cache-control") or "") == "no-store",
        ver_headers.get("cache-control"),
    )

    # ---- APK is served directly, anonymously, with no-store + Android MIME ----
    status, apk_headers, apk_body = raw_get_bytes("/teramera.apk")
    check(
        "direct APK download is public and returns an APK/zip body",
        status == 200 and apk_body.startswith(b"PK"),
        (status, apk_body[:16]),
    )
    check(
        "APK response uses the Android package MIME type",
        (apk_headers.get("content-type") or "") == "application/vnd.android.package-archive",
        apk_headers.get("content-type"),
    )
    check(
        "APK response is an attachment named teramera.apk",
        'filename="teramera.apk"' in (apk_headers.get("content-disposition") or ""),
        apk_headers.get("content-disposition"),
    )
    check(
        "APK response is not cacheable",
        (apk_headers.get("cache-control") or "") == "no-store",
        apk_headers.get("cache-control"),
    )

    # ---- public landing page ----
    status, landing = page("/")
    check("root serves the download page", status == 200 and "<title>teramera" in landing, landing[:120])
    check(
        "landing page offers the direct APK download",
        f'href="{APK_URL}"' in landing
        and "Download teramera APK" in landing
        and "/teramera.apk" in landing,
    )
    check("landing page shows the shipped version", version["versionName"] in landing)
    check("landing page links the privacy policy", 'href="/privacy"' in landing)
    check("landing page no longer claims offline writing", "Works offline" not in landing)
    check(
        "landing page no longer sends users to the PhonePe Appstore",
        "phonepeappstore.com" not in landing and "PhonePe Appstore" not in landing,
    )

    # ---- privacy policy: public, anonymous, safe to publish ----
    status, privacy, headers = page_full("/privacy")
    check("privacy policy is reachable without auth", status == 200, status)
    check(
        "privacy policy renders the real notice",
        "<title>Privacy Policy" in privacy
        and "Last updated" in privacy
        and "devbulchandani876@gmail.com" in privacy
        and "Deleting your account" in privacy,
        privacy[:120],
    )
    check(
        "privacy policy is served under the strict page CSP",
        "default-src 'none'" in (headers.get("content-security-policy") or "")
        and (headers.get("x-content-type-options") or "") == "nosniff",
        dict(headers),
    )
    status, _, _ = page_full("/privacy.html")
    check("privacy policy is also reachable as .html", status == 200, status)

    # ---- public data-deletion page (the store asks for a URL) ----
    status, dele, _ = page_full("/delete-account")
    check(
        "delete-account page is public and explains both routes",
        status == 200 and "Delete your teramera account" in dele
        and "Delete account" in dele and "Option 2" in dele,
        status,
    )

    health = call("GET", "/health", tok="")
    check("health probe stays public json", health["status"] == "ok", health)

    # ---- activity pages by logical expense and validates limit ----
    activity_pair = call("POST", "/expenses", {
        "title": "Activity pair",
        "amountMinor": 4000,
        "splitType": "EQUAL",
        "participantIds": [UA, UB],
        "payments": [
            {"userId": UA, "amountMinor": 2500},
            {"userId": UB, "amountMinor": 1500},
        ],
    })
    recent = call("GET", "/activity?limit=1")
    check("activity limit returns one logical event", len(recent) == 1, recent)
    check(
        "activity limit keeps the full multi-payer amount",
        recent[0].get("id") == activity_pair["id"] and recent[0].get("amountMinor") == 4000,
        recent,
    )
    call("GET", "/activity?limit=abc")
    call("GET", "/activity?limit=-1")
    check("invalid activity limits fall back to the default", True)

    # ---- large group: IN(...) lookups must be chunked under D1's param cap ----
    large = call("POST", "/groups", {"name": "Large"})["id"]
    call("POST", f"/groups/{large}/members", {"userId": UB})
    for i in range(120):
        call("POST", "/expenses", {
            "groupId": large,
            "title": f"Large expense {i}",
            "amountMinor": 100,
            "splitType": "EQUAL",
            "participantIds": [UA, UB],
            "paidByUserId": UA,
        })
    large_detail = call("GET", f"/groups/{large}/detail")
    check("large group detail returns every expense", len(large_detail["expenses"]) == 120, len(large_detail["expenses"]))
    large_expenses = call("GET", f"/groups/{large}/expenses")
    check("large group expense feed returns every expense", len(large_expenses) == 120, len(large_expenses))
    large_list = call("GET", "/groups")
    check("large group appears in group summary", any(g["id"] == large for g in large_list), large)

    # ---- many groups: the groupIds IN(...) clauses must also be chunked ----
    for i in range(100):
        call("POST", "/groups", {"name": f"Bulk group {i}"})
    all_groups = call("GET", "/groups")
    check("group summary paginates past the param cap", len(all_groups) >= 100, len(all_groups))

    run_settle_attribution_checks()
    run_team_expense_checks()
    run_expense_edit_payments_checks()
    run_account_deletion_checks()


def main():
    parser = argparse.ArgumentParser(description="Run the worker API smoke test.")
    parser.add_argument(
        "--reuse",
        action="store_true",
        help="use an already-running server and keep its data (checks may fail on dirty state)",
    )
    args = parser.parse_args()

    proc = None
    created_apk = ensure_apk_fixture()
    try:
        if args.reuse:
            if not reachable():
                sys.exit(f"No server on {BASE} — start `npx wrangler dev` or drop --reuse.")
            print(f"using the server already on {BASE}")
        else:
            print("resetting local D1 …")
            ensure_dev_vars()
            free_port()
            reset_db()
            apply_schema()
            print("starting wrangler dev …")
            proc = start_server()

        init_auth_users()
        print("running checks\n")
        run_checks()
        print("\nALL BACKEND CHECKS PASSED")
    finally:
        stop_server(proc)
        if created_apk:
            (WORKER / "public" / "teramera.apk").unlink(missing_ok=True)


if __name__ == "__main__":
    main()
