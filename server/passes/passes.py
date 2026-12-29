"""Checks who someone is with Google, then gives them a pass to a class on this server's LiveKit.

A class is opened by a teacher. After that anyone who is signed in and has the class link can join it,
two people at a time. This program never gets the key that unlocks a class: it's in the link, after the #,
and stays on the phones.

It keeps teachers' addresses, because the owner has to see who may teach. Of students it keeps only marks
that can't be turned back into an address.
"""
import hashlib
import hmac
import json
import logging
import os
import pathlib
import re
import secrets
import sqlite3
import time

import aiohttp
import jwt
from aiohttp import web

ROOM = re.compile(r"[a-z0-9-]{6,40}")
ADDRESS = re.compile(r"[^@\s]{1,64}@[^@\s]+\.[^@\s]+")
ISSUERS = ["https://accounts.google.com", "accounts.google.com"]
DAY = 24 * 60 * 60
KEEP_SIGNED_IN = 180 * DAY
JOIN = pathlib.Path(__file__).with_name("join.html").read_text()
# Lets Android open class links in the app without a detour through the browser. An app only counts as Shruti Call if
# it's signed with this key. "keytool -list -v -keystore ..." shows it as the SHA256 of the key.
APP_LINKS = [{
    "relation": ["delegate_permission/common.handle_all_urls"],
    "target": {
        "namespace": "android_app",
        "package_name": "app.shruticall",
        "sha256_cert_fingerprints": ["71:63:52:65:97:BF:71:A1:84:FB:23:40:55:06:4E:6A:E4:99:77:AC:E4:BE:A5:EE:A3:51:9D:09:22:6D:E9:4B"],
    },
}]
TABLES = """
CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, account TEXT NOT NULL, address TEXT NOT NULL, seen INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS teachers (address TEXT PRIMARY KEY, email TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS classes (room TEXT PRIMARY KEY, teacher TEXT NOT NULL);
"""


def refusal(status, why):
    """An answer the app can turn into a sentence."""
    kinds = (web.HTTPBadRequest, web.HTTPUnauthorized, web.HTTPForbidden, web.HTTPNotFound, web.HTTPConflict, web.HTTPServiceUnavailable)
    kind = next(k for k in kinds if k.status_code == status)
    return kind(text=json.dumps({"error": why}), content_type="application/json")


def one_spelling(email):
    """Gmail ignores capitals, dots and anything after a plus sign, so the same mailbox can be written many ways."""
    name, _, domain = email.strip().lower().rpartition("@")
    if domain in ("gmail.com", "googlemail.com"):
        name, domain = name.split("+")[0].replace(".", ""), "gmail.com"
    return f"{name}@{domain}"


async def asked(request, *names):
    """The text fields of a request."""
    try:
        body = await request.json()
        fields = [body[name] for name in names]
    except (ValueError, KeyError, TypeError):
        raise refusal(400, "bad_request")
    if not all(isinstance(field, str) and 0 < len(field) <= 8192 for field in fields):
        raise refusal(400, "bad_request")
    return fields if len(fields) > 1 else fields[0]


class Google:
    """Checks that a sign-in comes from Google, is meant for this app and was made for this server."""

    def __init__(self, client_id, host, address):
        self.client_id, self.host, self.address = client_id, host, address
        self.keys, self.fetched = {}, 0

    async def key(self, name):
        """Google changes its keys every few days. A made-up name must not make this server ask again each time."""
        age = time.time() - self.fetched
        if age > 3600 or name not in self.keys and age > 60:
            try:
                async with self.http.get(self.address) as answer:
                    found = jwt.PyJWKSet.from_dict(await answer.json()).keys
                self.keys, self.fetched = {key.key_id: key for key in found}, time.time()
            except (aiohttp.ClientError, TimeoutError, ValueError, jwt.PyJWTError) as problem:
                logging.warning("Could not get Google's keys: %r", problem)
                if name not in self.keys:
                    raise refusal(503, "google_unreachable")
        if name not in self.keys:
            raise jwt.InvalidKeyError("Not one of Google's keys")
        return self.keys[name]

    async def check(self, id_token, salt):
        """Gives back what Google says about the person."""
        try:
            key = await self.key(jwt.get_unverified_header(id_token).get("kid"))
            person = jwt.decode(
                id_token, key, algorithms=["RS256"], audience=self.client_id, issuer=ISSUERS, leeway=60,
                options={"require": ["aud", "email", "exp", "iss", "nonce", "sub"]},
            )
        except jwt.PyJWTError as problem:
            logging.warning("Refused a sign-in: %s", type(problem).__name__)
            raise refusal(401, "not_google")
        # Another server could ask someone to sign in and then use their sign-in here. The app ties each
        # sign-in to the server it is for, so that it's worth nothing anywhere else.
        expected = hashlib.sha256(f"{self.host} {salt}".encode()).hexdigest()
        if not hmac.compare_digest(str(person["nonce"]).encode(), expected.encode()):
            logging.warning("Refused a sign-in made for another server")
            raise refusal(401, "not_google")
        return person


class Passes:
    def __init__(self, host, google, owner, livekit_key, livekit_secret, livekit="http://127.0.0.1:7880", database=":memory:"):
        self.host, self.google, self.owner, self.livekit = host, google, one_spelling(owner), livekit
        self.livekit_key, self.livekit_secret = livekit_key, livekit_secret
        self.db = sqlite3.connect(database, isolation_level=None)
        self.db.executescript(TABLES)

    def app(self):
        app = web.Application(client_max_size=32 * 1024)
        app.cleanup_ctx.append(self.connect)
        app.add_routes([
            web.get("/", self.page),
            web.get("/join", self.join),
            web.get("/.well-known/assetlinks.json", self.app_links),
            web.get("/about", self.about),
            web.post("/signin", self.signin),
            web.post("/signout", self.signout),
            web.post("/forget", self.forget),
            web.post("/open", self.open),
            web.post("/pass", self.give_pass),
            web.post("/close", self.close),
            web.get("/teachers", self.teachers),
            web.post("/teachers", self.add_teacher),
            web.post("/teachers/remove", self.remove_teacher),
        ])
        return app

    async def connect(self, _):
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=10), trust_env=True) as http:
            self.http = self.google.http = http
            yield

    # ---- people ----

    def mark(self, *parts):
        """Always the same for the same person, but without this server's secret nobody can tell whose it is."""
        return hmac.new(self.livekit_secret.encode(), "\n".join(parts).encode(), hashlib.sha256).hexdigest()[:32]

    def address(self, email):
        return self.mark("address", one_spelling(email))

    def person(self, request):
        """The account and address behind a request, or a refusal if nobody is signed in."""
        token = request.headers.get("Authorization", "").removeprefix("Bearer ")
        token, now = hashlib.sha256(token.encode()).hexdigest(), int(time.time())
        found = self.db.execute("SELECT account, address, seen FROM sessions WHERE token = ?", (token,)).fetchone()
        if not found or found[2] < now - KEEP_SIGNED_IN:
            raise refusal(401, "signed_out")
        if found[2] < now - DAY:
            self.db.execute("UPDATE sessions SET seen = ? WHERE token = ?", (now, token))
        return found[:2]

    def is_owner(self, address):
        return address == self.address(self.owner)

    def is_teacher(self, address):
        listed = self.db.execute("SELECT 1 FROM teachers WHERE address = ?", (address,)).fetchone()
        return bool(listed) or self.is_owner(address)

    async def signin(self, request):
        person = await self.google.check(*await asked(request, "id_token", "salt"))
        email = str(person["email"])
        # Google only knows for certain who has an address when it runs the mailbox: Gmail, or a school or
        # company that uses Google. Anyone else can join classes, but an address like that can't make a teacher.
        sure = person.get("email_verified") is True and (one_spelling(email).endswith("@gmail.com") or "hd" in person)
        address = self.address(email) if sure else ""
        token, now = secrets.token_urlsafe(32), int(time.time())
        self.db.execute("DELETE FROM sessions WHERE seen < ?", (now - KEEP_SIGNED_IN,))
        self.db.execute(
            "INSERT INTO sessions VALUES (?, ?, ?, ?)",
            (hashlib.sha256(token.encode()).hexdigest(), self.mark("account", str(person["sub"])), address, now),
        )
        return web.json_response({
            "session": token,
            "email": email,
            "name": str(person.get("name", "")),
            "teacher": self.is_teacher(address),
            "owner": self.is_owner(address),
        })

    async def signout(self, request):
        self.person(request)
        token = request.headers["Authorization"].removeprefix("Bearer ")
        self.db.execute("DELETE FROM sessions WHERE token = ?", (hashlib.sha256(token.encode()).hexdigest(),))
        return web.json_response({})

    async def forget(self, request):
        """Deletes everything this server knows about someone."""
        account, address = self.person(request)
        if address:
            await self.stop_teaching(address)
        self.db.execute("DELETE FROM sessions WHERE account = ?", (account,))
        return web.json_response({})

    # ---- classes ----

    async def open(self, request):
        """Opens a teacher's classes, so that students can join from now on. The app asks this each time it starts."""
        _, address = self.person(request)
        try:
            rooms = (await request.json())["rooms"]
            right = isinstance(rooms, list) and all(ROOM.fullmatch(room) for room in rooms)
        except (ValueError, KeyError, TypeError):
            right = False
        if not right:
            raise refusal(400, "bad_request")
        if not self.is_teacher(address):
            raise refusal(403, "not_a_teacher")
        self.db.executemany("INSERT OR IGNORE INTO classes VALUES (?, ?)", [(room, address) for room in rooms])
        return web.json_response({})

    async def give_pass(self, request):
        account, address = self.person(request)
        room, phone = await asked(request, "room_name", "participant_identity")
        if not ROOM.fullmatch(room):
            raise refusal(400, "bad_request")
        if not self.db.execute("SELECT 1 FROM classes WHERE room = ?", (room,)).fetchone():
            if not self.is_teacher(address):
                raise refusal(404, "not_opened")
            self.db.execute("INSERT INTO classes VALUES (?, ?)", (room, address))
        # The account is part of it, so nobody can pose as the other person and push them out of the class.
        identity = self.mark("identity", account, room, phone)
        there = (await self.ask_livekit("ListParticipants", room)).get("participants", [])
        if len([p for p in there if p["identity"] != identity]) > 1:
            raise refusal(409, "full")
        return web.json_response({
            "server_url": f"wss://{self.host}",
            "participant_token": self.livekit_token(
                {"room": room, "roomJoin": True}, sub=identity, roomConfig={"maxParticipants": 2},
            ),
        })

    async def close(self, request):
        """Ends a class for good, so that its link stops working."""
        _, address = self.person(request)
        room = await asked(request, "room_name")
        if address and self.db.execute("DELETE FROM classes WHERE room = ? AND teacher = ?", (room, address)).rowcount:
            await self.ask_livekit("DeleteRoom", room)
        return web.json_response({})

    async def stop_teaching(self, address):
        for (room,) in self.db.execute("DELETE FROM classes WHERE teacher = ? RETURNING room", (address,)).fetchall():
            await self.ask_livekit("DeleteRoom", room)
        self.db.execute("DELETE FROM teachers WHERE address = ?", (address,))

    def livekit_token(self, grants, **more):
        now = int(time.time())
        claims = {"iss": self.livekit_key, "nbf": now - 60, "exp": now + 600, "video": grants, **more}
        return jwt.encode(claims, self.livekit_secret, algorithm="HS256")

    async def ask_livekit(self, what, room):
        token = self.livekit_token({"room": room, "roomAdmin": True, "roomCreate": True})
        address = f"{self.livekit}/twirp/livekit.RoomService/{what}"
        try:
            async with self.http.post(address, json={"room": room}, headers={"Authorization": f"Bearer {token}"}) as answer:
                return await answer.json() if answer.ok else {}  # not OK means that nobody has joined yet
        except (aiohttp.ClientError, TimeoutError) as problem:
            logging.warning("LiveKit does not answer: %r", problem)
            raise refusal(503, "livekit_down")

    # ---- what only the owner can do ----

    def owner_only(self, request):
        if not self.is_owner(self.person(request)[1]):
            raise refusal(403, "not_the_owner")

    async def teachers(self, request):
        self.owner_only(request)
        return web.json_response({"teachers": [email for (email,) in self.db.execute("SELECT email FROM teachers ORDER BY email")]})

    async def add_teacher(self, request):
        self.owner_only(request)
        email = (await asked(request, "email")).strip().lower()
        if not ADDRESS.fullmatch(email):
            raise refusal(400, "not_an_address")
        if one_spelling(email) != self.owner:
            self.db.execute("INSERT OR REPLACE INTO teachers VALUES (?, ?)", (self.address(email), email))
        return await self.teachers(request)

    async def remove_teacher(self, request):
        self.owner_only(request)
        await self.stop_teaching(self.address(await asked(request, "email")))
        return await self.teachers(request)

    # ---- for anyone ----

    async def about(self, _):
        """What the app has to know before someone can sign in."""
        return web.json_response({"google_client_id": self.google.client_id})

    async def join(self, _):
        """What a class link opens. The class itself is after the #, which browsers keep to themselves."""
        return web.Response(content_type="text/html", text=JOIN)

    async def app_links(self, _):
        return web.json_response(APP_LINKS)

    async def page(self, _):
        return web.Response(content_type="text/html", text=PAGE.replace("HOST", self.host))


PAGE = """<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Shruti Call class server</title>
<style>
  :root { color-scheme: light dark; }
  body { font: 1rem/1.5 system-ui, sans-serif; max-width: 34rem; margin: 15vh auto; padding: 0 1.5rem; }
  h1 { font-size: 1.5rem; font-weight: 500; }
  code { font-size: 1.1em; user-select: all; overflow-wrap: anywhere; }
</style>
<h1>Your class server is running</h1>
<p>In Shruti Call, use this address as your class server:</p>
<p><code>HOST</code></p>
</html>
"""


def main():
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    env = os.environ
    google = Google(env["GOOGLE_CLIENT_ID"], env["HOST"], env.get("GOOGLE_KEYS") or "https://www.googleapis.com/oauth2/v3/certs")
    passes = Passes(
        env["HOST"], google, env["OWNER"], env["LIVEKIT_API_KEY"], env["LIVEKIT_API_SECRET"],
        database=env.get("DATABASE", "passes.db"),
    )
    web.run_app(passes.app(), host="127.0.0.1", port=7890, access_log=None, print=None)


if __name__ == "__main__":
    main()
