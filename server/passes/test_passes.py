"""Run with: python -m unittest -v"""
import hashlib
import hmac
import json
import logging
import time
import unittest

import jwt
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa

from passes import DAY, Google, Passes

HOST = "class.example.org"
CLIENT = "123-abc.apps.googleusercontent.com"
OWNER = "Asha.Rao@gmail.com"
ROOM = "abc-defg-hij"
KEYS = {name: rsa.generate_private_key(public_exponent=65537, key_size=2048) for name in ("one", "two", "stranger")}


def sign_in(email=OWNER, sub=None, salt="salt", host=HOST, key="one", kid=None, algorithm="RS256", drop=None, **changes):
    now = int(time.time())
    person = {
        "iss": "https://accounts.google.com", "aud": CLIENT, "sub": sub or email, "email": email, "email_verified": True,
        "name": "Some One", "iat": now, "exp": now + 3600, "nonce": hashlib.sha256(f"{host} {salt}".encode()).hexdigest(), **changes,
    }
    person.pop(drop, None)
    return {"id_token": jwt.encode(person, KEYS[key] if algorithm == "RS256" else None, algorithm, headers={"kid": kid or key}), "salt": salt}


def forge(ask):
    """Signs it again the way anyone could: with Google's public key as if it were a shared secret."""
    public = KEYS["one"].public_key().public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo)
    head = jwt.utils.base64url_encode(json.dumps({"alg": "HS256", "kid": "one"}).encode()).decode()
    signed = f"{head}.{ask['id_token'].split('.')[1]}"
    mark = jwt.utils.base64url_encode(hmac.digest(public, signed.encode(), "sha256")).decode()
    return {**ask, "id_token": f"{signed}.{mark}"}


class Case(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        logging.disable()
        self.public, self.fetches, self.down = ["one"], 0, False
        self.there, self.livekit_calls = [], []
        others = web.Application()
        others.add_routes([web.get("/keys", self.google), web.post("/twirp/livekit.RoomService/{what}", self.livekit)])
        self.others = TestServer(others)
        await self.others.start_server()
        address = str(self.others.make_url("")).rstrip("/")
        self.passes = Passes(HOST, Google(CLIENT, HOST, address + "/keys"), OWNER, "key", "s" * 32, livekit=address)
        self.client = TestClient(TestServer(self.passes.app()))
        await self.client.start_server()

    async def asyncTearDown(self):
        await self.client.close()
        await self.others.close()
        self.passes.db.close()
        logging.disable(logging.NOTSET)

    async def google(self, _):
        self.fetches += 1
        if self.down:
            raise web.HTTPServiceUnavailable()
        return web.json_response({"keys": [
            {**json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(KEYS[name].public_key())), "kid": name, "alg": "RS256", "use": "sig"}
            for name in self.public
        ]})

    async def livekit(self, request):
        what, room = request.match_info["what"], (await request.json())["room"]
        grants = jwt.decode(request.headers["Authorization"][7:], "s" * 32, ["HS256"], issuer="key")["video"]
        self.assertTrue(grants["roomAdmin"] and grants["room"] == room)
        self.livekit_calls.append((what, room))
        return web.json_response({"participants": [{"identity": who} for who in self.there]} if what == "ListParticipants" else {})

    async def ask(self, method, path, session=None, **body):
        headers = {"Authorization": f"Bearer {session}"} if session else {}
        async with self.client.request(method, path, json=body or None, headers=headers) as answer:
            return answer.status, await answer.json()

    async def session(self, email=OWNER, **more):
        status, answer = await self.ask("POST", "/signin", **sign_in(email, **more))
        self.assertEqual(status, 200, answer)
        return answer["session"]

    async def join(self, session, room=ROOM, phone="phone"):
        return await self.ask("POST", "/pass", session, room_name=room, participant_identity=phone)

    async def refused(self, status, why, asking):
        self.assertEqual(await asking, (status, {"error": why}))


class SigningIn(Case):
    async def test_the_app_learns_what_to_ask_google_for(self):
        self.assertEqual(await self.ask("GET", "/about"), (200, {"google_client_id": CLIENT}))

    async def test_the_page_shows_the_address(self):
        async with self.client.get("/") as answer:
            self.assertIn(f"<code>{HOST}</code>", await answer.text())

    async def test_a_class_link_opens_a_page_that_opens_the_app(self):
        async with self.client.get("/join") as answer:
            self.assertEqual((answer.status, answer.content_type), (200, "text/html"))
            self.assertIn("scheme=shruticall;package=app.shruticall", await answer.text())

    async def test_android_may_open_class_links_in_the_app(self):
        status, (link,) = await self.ask("GET", "/.well-known/assetlinks.json")
        self.assertEqual((status, link["relation"]), (200, ["delegate_permission/common.handle_all_urls"]))
        self.assertEqual((link["target"]["namespace"], link["target"]["package_name"]), ("android_app", "app.shruticall"))
        self.assertRegex(link["target"]["sha256_cert_fingerprints"][0], "^([0-9A-F]{2}:){31}[0-9A-F]{2}$")

    async def test_someone_signs_in(self):
        status, answer = await self.ask("POST", "/signin", **sign_in("meera@gmail.com"))
        self.assertEqual((status, answer["email"], answer["name"]), (200, "meera@gmail.com", "Some One"))
        self.assertEqual((answer["teacher"], answer["owner"]), (False, False))

    async def test_the_owner_is_recognised_however_the_address_is_written(self):
        for email in (OWNER, "asharao@gmail.com", "ASHA.rao+music@googlemail.com"):
            _, answer = await self.ask("POST", "/signin", **sign_in(email))
            self.assertEqual((answer["teacher"], answer["owner"]), (True, True), email)

    async def test_only_googles_own_sign_ins_count(self):
        for wrong in (
            sign_in(key="stranger", kid="one"),
            sign_in(key="stranger"),
            sign_in(iss="https://accounts.example.com"),
            sign_in(algorithm="none", kid="one"),
            forge(sign_in()),
        ):
            await self.refused(401, "not_google", self.ask("POST", "/signin", **wrong))

    async def test_only_current_ones_for_this_app(self):
        for wrong in ({"aud": "someone-else"}, {"exp": int(time.time()) - 120}, *({"drop": name} for name in ("exp", "aud", "sub", "email", "nonce"))):
            with self.subTest(wrong):
                await self.refused(401, "not_google", self.ask("POST", "/signin", **sign_in(**wrong)))

    async def test_a_sign_in_for_another_server_is_worth_nothing_here(self):
        await self.refused(401, "not_google", self.ask("POST", "/signin", **sign_in(host="evil.example.org")))
        await self.refused(401, "not_google", self.ask("POST", "/signin", **{**sign_in(), "salt": "other"}))

    async def test_nonsense(self):
        await self.refused(401, "not_google", self.ask("POST", "/signin", id_token="nonsense", salt="salt"))
        await self.refused(400, "bad_request", self.ask("POST", "/signin", id_token="only this"))
        await self.refused(400, "bad_request", self.ask("POST", "/signin", id_token=["a"], salt="salt"))
        async with self.client.post("/signin", data="not json") as answer:
            self.assertEqual(answer.status, 400)
        async with self.client.post("/signin", data=b"x" * 40_000) as answer:
            self.assertEqual(answer.status, 413)

    async def test_googles_keys_are_fetched_rarely_but_new_ones_are_found(self):
        await self.session()
        await self.session()
        for _ in range(5):
            await self.ask("POST", "/signin", **sign_in(key="two"))
        self.assertEqual(self.fetches, 1)
        self.public = ["two"]
        self.passes.google.fetched -= 61
        await self.session(key="two")
        self.assertEqual(self.fetches, 2)

    async def test_when_google_cannot_be_reached(self):
        self.down = True
        await self.refused(503, "google_unreachable", self.ask("POST", "/signin", **sign_in()))
        self.down = False
        await self.session()
        self.down = True
        self.passes.google.fetched -= 3601
        await self.session()

    async def test_signing_out(self):
        here, elsewhere = await self.session(), await self.session()
        self.assertEqual(await self.ask("POST", "/signout", here), (200, {}))
        await self.refused(401, "signed_out", self.join(here))
        self.assertEqual((await self.join(elsewhere))[0], 200)

    async def test_half_a_year_unused_signs_out(self):
        used, unused = await self.session(), await self.session()
        for days, still_in in ((100, used), (100, used)):
            self.passes.db.execute("UPDATE sessions SET seen = seen - ?", (days * DAY,))
            self.assertEqual((await self.join(still_in))[0], 200)
        await self.refused(401, "signed_out", self.join(unused))

    async def test_nobody_gets_in_without_signing_in(self):
        for method, path in (("POST", "/pass"), ("POST", "/open"), ("POST", "/close"), ("GET", "/teachers"), ("POST", "/forget"), ("POST", "/signout")):
            for session in (None, "made-up"):
                await self.refused(401, "signed_out", self.ask(method, path, session, rooms=[]))


class Classes(Case):
    async def asyncSetUp(self):
        await super().asyncSetUp()
        self.teacher, self.student = await self.session(), await self.session("meera@gmail.com")

    async def test_a_class_starts_with_its_teacher(self):
        await self.refused(404, "not_opened", self.join(self.student))
        self.assertEqual((await self.join(self.teacher))[0], 200)
        self.assertEqual((await self.join(self.student))[0], 200)

    async def test_a_teacher_opens_several_classes_at_once(self):
        self.assertEqual(await self.ask("POST", "/open", self.teacher, rooms=["first-room", "second-room"]), (200, {}))
        self.assertEqual((await self.join(self.student, "first-room"))[0], 200)
        self.assertEqual((await self.join(self.student, "second-room"))[0], 200)
        self.assertEqual(await self.ask("POST", "/open", self.teacher, rooms=["second-room", "third-room"]), (200, {}))
        self.assertEqual((await self.join(self.student, "third-room"))[0], 200)

    async def test_only_teachers_can_open_classes(self):
        await self.refused(403, "not_a_teacher", self.ask("POST", "/open", self.student, rooms=[ROOM]))
        await self.refused(403, "not_a_teacher", self.ask("POST", "/open", self.student, rooms=[]))
        self.assertEqual(await self.ask("POST", "/open", self.teacher, rooms=[]), (200, {}))
        await self.refused(404, "not_opened", self.join(self.student))

    async def test_opening_a_class_does_not_take_it_from_its_teacher(self):
        await self.ask("POST", "/teachers", self.teacher, email="lakshmi@gmail.com")
        lakshmi = await self.session("lakshmi@gmail.com")
        await self.ask("POST", "/open", self.teacher, rooms=[ROOM])
        await self.ask("POST", "/open", lakshmi, rooms=[ROOM])
        await self.ask("POST", "/close", lakshmi, room_name=ROOM)
        self.assertEqual((await self.join(self.student))[0], 200)

    async def test_opening_nonsense(self):
        for rooms in ("a-room-name", None, {"a-room-name": 1}, ["fine-name", "NOT FINE"], ["fine-name", 7]):
            await self.refused(400, "bad_request", self.ask("POST", "/open", self.teacher, rooms=rooms))
        await self.refused(404, "not_opened", self.join(self.student, "fine-name"))

    async def test_what_a_pass_allows(self):
        _, answer = await self.join(self.teacher)
        self.assertEqual(answer["server_url"], f"wss://{HOST}")
        allowed = jwt.decode(answer["participant_token"], "s" * 32, ["HS256"], issuer="key", options={"require": ["exp", "sub"]})
        self.assertEqual(allowed["video"], {"room": ROOM, "roomJoin": True})
        self.assertEqual(allowed["roomConfig"], {"maxParticipants": 2})
        self.assertLessEqual(allowed["exp"] - time.time(), 600)
        self.assertNotIn("asha", json.dumps(allowed).lower())

    async def test_nobody_can_pose_as_someone_else(self):
        async def identity(*args, **more):
            return jwt.decode((await self.join(*args, **more))[1]["participant_token"], options={"verify_signature": False})["sub"]

        mine = await identity(self.teacher)
        self.assertEqual(mine, await identity(self.teacher))
        others = [await identity(self.student), await identity(self.teacher, phone="tablet"), await identity(self.teacher, room="another-room")]
        self.assertEqual(len({mine, *others}), 4)

    async def test_two_people_fill_a_class(self):
        _, answer = await self.join(self.teacher)
        me = jwt.decode(answer["participant_token"], options={"verify_signature": False})["sub"]
        self.there = ["someone"]
        self.assertEqual((await self.join(self.student))[0], 200)
        self.there = [me, "someone"]
        self.assertEqual((await self.join(self.teacher))[0], 200, "coming back to your own place")
        await self.refused(409, "full", self.join(self.student))

    async def test_a_strange_room_name(self):
        for room in ("short", "UPPER-CASE", "a" * 41, "../secrets", "abc-defg-hij\n"):
            await self.refused(400, "bad_request", self.join(self.teacher, room))

    async def test_when_livekit_is_down(self):
        self.passes.livekit = "http://127.0.0.1:9"
        await self.refused(503, "livekit_down", self.join(self.teacher))

    async def test_only_its_teacher_can_close_a_class(self):
        await self.join(self.teacher)
        self.livekit_calls.clear()
        await self.ask("POST", "/close", self.student, room_name=ROOM)
        self.assertEqual((await self.join(self.student))[0], 200)
        self.assertNotIn(("DeleteRoom", ROOM), self.livekit_calls)
        self.assertEqual(await self.ask("POST", "/close", self.teacher, room_name=ROOM), (200, {}))
        self.assertIn(("DeleteRoom", ROOM), self.livekit_calls)
        await self.refused(404, "not_opened", self.join(self.student))


class Teachers(Case):
    async def asyncSetUp(self):
        await super().asyncSetUp()
        self.owner = await self.session()

    async def test_the_owner_adds_and_removes_a_teacher(self):
        lakshmi, student = await self.session("lakshmi@gmail.com"), await self.session("meera@gmail.com")
        await self.refused(404, "not_opened", self.join(lakshmi))
        self.assertEqual(await self.ask("POST", "/teachers", self.owner, email=" Lakshmi@Gmail.com "), (200, {"teachers": ["lakshmi@gmail.com"]}))
        self.assertEqual((await self.join(lakshmi))[0], 200)
        self.assertEqual((await self.join(student))[0], 200)
        self.assertEqual(await self.ask("POST", "/teachers/remove", self.owner, email="lakshmi@gmail.com"), (200, {"teachers": []}))
        self.assertIn(("DeleteRoom", ROOM), self.livekit_calls)
        await self.refused(404, "not_opened", self.join(student))
        await self.refused(404, "not_opened", self.join(lakshmi))

    async def test_teachers_cannot_change_the_list(self):
        await self.ask("POST", "/teachers", self.owner, email="lakshmi@gmail.com")
        lakshmi = await self.session("lakshmi@gmail.com")
        await self.refused(403, "not_the_owner", self.ask("GET", "/teachers", lakshmi))
        await self.refused(403, "not_the_owner", self.ask("POST", "/teachers", lakshmi, email="friend@gmail.com"))
        await self.refused(403, "not_the_owner", self.ask("POST", "/teachers/remove", lakshmi, email="lakshmi@gmail.com"))

    async def test_something_that_is_no_address(self):
        for wrong in ("lakshmi", "a b@gmail.com", "@gmail.com", "lakshmi@gmail"):
            await self.refused(400, "not_an_address", self.ask("POST", "/teachers", self.owner, email=wrong))

    async def test_the_owner_is_always_a_teacher(self):
        self.assertEqual(await self.ask("POST", "/teachers", self.owner, email=OWNER), (200, {"teachers": []}))
        await self.ask("POST", "/teachers/remove", self.owner, email=OWNER)
        self.assertEqual((await self.join(self.owner))[0], 200)

    async def test_an_address_google_does_not_run_cannot_teach(self):
        for email, more, can_teach in (
            ("ravi@college.example", {"hd": "college.example"}, True),
            ("ravi@mail.example", {}, False),
            ("ravi@school.example", {"hd": "school.example", "email_verified": False}, False),
        ):
            await self.ask("POST", "/teachers", self.owner, email=email)
            _, answer = await self.ask("POST", "/signin", **sign_in(email, **more))
            self.assertEqual(answer["teacher"], can_teach, email)

    async def test_deleting_an_account(self):
        await self.ask("POST", "/teachers", self.owner, email="lakshmi@gmail.com")
        lakshmi, tablet = await self.session("lakshmi@gmail.com"), await self.session("lakshmi@gmail.com")
        await self.join(lakshmi)
        self.assertEqual(await self.ask("POST", "/forget", lakshmi), (200, {}))
        for session in (lakshmi, tablet):
            await self.refused(401, "signed_out", self.join(session))
        self.assertEqual(await self.ask("GET", "/teachers", self.owner), (200, {"teachers": []}))
        self.assertEqual(self.passes.db.execute("SELECT count(*) FROM classes").fetchone(), (0,))
        self.assertEqual(self.passes.db.execute("SELECT count(*) FROM sessions").fetchone(), (1,))

    async def test_what_is_kept_about_a_student(self):
        session = await self.session("meera@gmail.com", sub="10987654321")
        await self.join(self.owner)
        await self.join(session)
        kept = "\n".join(self.passes.db.iterdump())
        for private in ("meera", "10987654321", "Some One", session, hashlib.sha256(b"meera@gmail.com").hexdigest()):
            self.assertNotIn(private, kept)


if __name__ == "__main__":
    unittest.main()
