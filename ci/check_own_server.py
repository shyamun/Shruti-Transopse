"""Uses two copies of the real app with a real class server: this repo's server folder, set up by its own setup.sh.

One copy is the teacher's, with the server's address built in. The other one belongs to a student who has nothing
but the class link. Only two things aren't real: the authority behind the certificates, and Google, because nobody
can sign in to a Google account from here. This script says who signs in instead.
"""
import ast
import asyncio
import json
import re
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qsl, urlparse

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa

import check_app
from check_app import (
    APP, C3, CLOCK, G3, HOST, TEACHER_APP, WARNING, Caller, Microphone, adb, check, find, go_through, hear_speaker, near,
    open_app, open_link, past_classes, photo, pitch, run, saved_students, shell, speaker, tap, type_into,
)

SERVER = HOST.replace(".", "-") + ".sslip.io"
CHROME = "com.android.chrome"
TEACHER, STUDENT = ("lakshmi.rao@gmail.com", "Lakshmi Rao"), ("ananya.k@gmail.com", "Ananya K")
link = ""  # the one that the teacher sends


class Google(BaseHTTPRequestHandler):
    """Google's window for choosing an account, and the keys that sign-ins are checked with."""

    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    chosen = {}  # the account that each copy of the app gets. Without one, the window is closed.

    def do_GET(self):
        address = urlparse(self.path)
        if address.path == "/keys":
            public = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(self.key.public_key()))
            return self.answer(json.dumps({"keys": [{**public, "kid": "check", "alg": "RS256", "use": "sig"}]}))
        ask = dict(parse_qsl(address.query))
        email, name = self.chosen.get(ask["app"], (None, None))
        now = int(time.time())
        person = {
            "iss": "https://accounts.google.com", "aud": ask["client_id"], "sub": email, "email": email, "email_verified": True,
            "name": name, "nonce": ask["nonce"], "iat": now, "exp": now + 3600,
        }
        self.answer(jwt.encode(person, self.key, "RS256", headers={"kid": "check"}) if email else "")

    def answer(self, text):
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(text.encode())

    def log_message(self, *args):
        pass


# ---- the phone ----

def trust_the_server():
    """Adds the authority behind the server's certificate, the way people can in their phone's settings."""
    root = Path("/tmp/class-server.crt")
    root.write_text(subprocess.check_output(["sudo", "cat", "/usr/local/share/ca-certificates/class-server.crt"], text=True))
    name = subprocess.check_output(["openssl", "x509", "-subject_hash_old", "-noout", "-in", root], text=True).strip() + ".0"
    folder = "/data/misc/user/0/cacerts-added"
    adb("push", str(root), f"/data/local/tmp/{name}")
    print(shell(
        f"mkdir -p {folder} && cp /data/local/tmp/{name} {folder}/ && chown -R system:system {folder} && "
        f"chmod 755 {folder} && chmod 644 {folder}/{name} && restorecon -R {folder} && ls -lZ {folder}"
    ))


def skip_chromes_welcome():
    shell("echo 'chrome --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line")
    shell(f"am set-debug-app --persistent {CHROME}")
    shell(f"pm grant {CHROME} android.permission.POST_NOTIFICATIONS")  # or it asks for that at some point
    print(shell(f"dumpsys package {CHROME} | grep versionName"))


def tap_in_whatsapp(address, handler=CHROME):
    """What a tap on a link in a chat does. Without a handler, Android picks the app that opens it."""
    shell(
        "am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE "
        f"--es com.android.browser.application_id com.whatsapp -d '{address}' {handler}"
    )


def on_top():
    """Which app is on screen."""
    found = re.search(r"topResumedActivity=.*? ([\w.]+)/", shell("dumpsys activity activities"))
    return found and found[1]


async def arrives(until):
    """Waits until a class gets somewhere. The emulator's network sometimes needs another go."""
    for attempt in range(1, 4):
        if await run(find, until, 40):
            return attempt
        await run(photo, f"no-connection-{len(check_app.results)}-{attempt}")
        if await run(find, "Leave", 3):
            await run(tap, "Leave")
        await asyncio.sleep(3)
        await run(tap, "Join class|Start", 10)


async def stop_both():
    for app in (APP, TEACHER_APP):
        await run(shell, f"am force-stop {app}")  # so that Android forgets who had the microphone
    await asyncio.sleep(3)


# ---- the server ----

def ask_database(command):
    """Runs a command in the class server's database, and gives back everything that's left in it."""
    code = (
        "import sqlite3; db = sqlite3.connect('/data/passes.db', isolation_level=None); "
        f"db.execute({command!r}); "
        "print({t: db.execute('SELECT * FROM ' + t).fetchall() for t in ('sessions', 'teachers', 'classes')})"
    )
    return ast.literal_eval(subprocess.check_output(["docker", "exec", "passes", "python", "-c", code], text=True))


def what_it_knows():
    return ask_database("SELECT 1")


# ---- what people do ----

async def a_teacher_starts():
    await open_app(TEACHER_APP)
    asked = await run(find, "Continue with Google", 40)
    check("the first thing is signing in with Google", asked and await run(find, "Welcome to Shruti Call", 5))
    check("before any other question", not await run(find, "Your name|I teach|Not now", 1))
    await run(photo, "1-sign-in")
    await run(tap, "Continue with Google")
    await asyncio.sleep(3)
    check("closing Google's window changes nothing", await run(find, "Continue with Google", 10) and not await run(find, ".*[Tt]ry again.*", 1))

    Google.chosen[TEACHER_APP] = TEACHER
    await run(tap, "Continue with Google")
    check("signing in fills in your name", await run(find, "Lakshmi Rao", 30))
    await run(photo, "1-about-you")
    await run(tap, "I teach")
    await run(tap, "C, 1 kattai", 25, True)
    await run(tap, "Lower voice", 25, True)
    await run(tap, "Save", 25, True)
    check("a teacher has nothing else to set up", await run(find, "Add your first student", 20))
    await run(photo, "2-teacher-home")

    await run(tap, "New student")
    await run(type_into, "Student's name", "Ananya")
    await run(tap, "Add and send link")
    message = await run(find, "Join my music class.*", 15)
    await run(photo, "2-share")
    await run(shell, "input keyevent KEYCODE_BACK")
    global link
    link = re.search(r"https://\S+", message[0])[0]
    check("the link leads to the class server", link.startswith(f"https://{SERVER}/join#r="), link)


async def a_student_gets_the_link():
    await run(tap_in_whatsapp, link)
    check("without the app, the link says where to get it", await run(find, "You need the Shruti Call app first.", 60))
    await run(photo, "3-without-the-app")
    print(await run(adb, "install", "-r", "-g", "app/build/outputs/apk/check/app-check.apk"))
    Google.chosen[APP] = STUDENT
    await run(tap, "Join class")
    check("with the app, that page opens it", await run(find, "Continue with Google", 40))
    await run(tap, "Continue with Google")
    check("a student signs in too", await run(find, "Ananya K", 30))
    await run(tap, "G, 5 kattai")
    await run(tap, "Higher voice", 25, True)
    await run(photo, "3-about-you")
    await run(tap, "Save", 25, True)
    attempt = await arrives("Waiting for your teacher")
    check("and then the class starts by itself", attempt, f"attempt {attempt}")
    await run(photo, "4-student-waiting")


async def the_first_class():
    """The student came first, so Android gives them the microphone and the teacher can only listen."""
    # Android asks a server on the internet whether an app may open its links. This server isn't on the internet.
    await run(shell, f"pm set-app-links --package {TEACHER_APP} 2 {SERVER}")
    await run(tap_in_whatsapp, link, "")
    attempt = await arrives("You hear Ananya K in C")
    check("the same link starts the class for the teacher, without a browser", attempt, f"attempt {attempt}")
    await run(photo, "5-teacher-in-class")
    with Microphone(G3):
        await asyncio.sleep(2)
        await speaker(C3, "the teacher's app plays the student's G as C")
        await run(tap, "Hear the original")
        await asyncio.sleep(1)
        await speaker(G3, "or as sung, if the teacher switches to the original")
        check("with a warning", await run(find, WARNING, 5))
        await run(photo, "5-teacher-original")
        await run(tap, "Hear it transposed")
        await asyncio.sleep(1)
        await speaker(C3, "and as C again after switching back")
    await run(tap, "Write a class note")
    await run(type_into, "What to practise", "Sarali%s1%sto%s5")
    await run(photo, "5-writing-a-note")
    await run(tap, "Save")
    check("the teacher sees the note", await run(find, "Sarali 1 to 5", 10))
    await open_app()
    check("and so does the student", await run(find, "Sarali 1 to 5", 10))
    await run(photo, "5-note-arrived")
    await open_app(TEACHER_APP)
    await run(tap, "Leave")
    await open_app()
    check("the student sees the teacher leave", await run(find, "Waiting for your teacher", 20))


async def the_next_class():
    """The teacher comes first this time, and gets the microphone."""
    await stop_both()
    await open_app(TEACHER_APP)
    check("the teacher stays signed in", await run(find, "Your students", 20))
    await run(tap, "Start")
    await arrives("Waiting for your student")
    await run(tap_in_whatsapp, link)
    check("tapping the link in a chat is all a student has to do", await run(find, "Leave", 40))
    attempt = await arrives(r"\d\d:\d\d")
    check("and they meet again", attempt, f"attempt {attempt}")
    await run(photo, "6-student-in-class")
    with Microphone(C3):
        await asyncio.sleep(2)
        await speaker(G3, "the student's app plays the teacher's C as G")
        await run(tap, "Hear the original")
        await asyncio.sleep(1)
        await speaker(C3, "or as sung, if the student switches to the original")
        check("with a warning", await run(find, WARNING, 5))
        await run(photo, "6-student-original")
        await run(tap, "Hear it transposed")
    await asyncio.sleep(16)
    await run(shell, f"am force-stop {APP}")  # as if the student's phone had died
    died = int(await run(shell, "date +%s000"))
    student = (await run(past_classes))[0]
    check("a phone that dies still has the class", 0 <= died - student["ended"] < 20_000, f"{(died - student['ended']) / 1000} s lost")
    check("with the teacher's note", student["name"] == "Lakshmi Rao" and student["note"] == "Sarali 1 to 5", student)
    await run(tap_in_whatsapp, link)  # the browser still has the page from last time
    check("the same link works again and again", await run(find, "Leave", 40) and await arrives(r"\d\d:\d\d"))
    await run(tap, "Leave")

    await open_app(TEACHER_APP)
    await run(tap, "Leave", 40)
    teacher = await run(past_classes, TEACHER_APP)
    check("a short break doesn't split the class in two", len(teacher) == 1 and teacher[0]["ended"] - teacher[0]["started"] > 60_000, teacher)
    await run(tap, "Classes")
    await run(tap, "Ananya")
    await run(tap, CLOCK)
    check("the teacher's copy has the note too", await run(find, "Sarali 1 to 5", 10))
    await run(photo, "6-teacher-class")


async def the_server_restarts():
    """In the middle of a class, the way it does after an update. Nobody touches their phone."""
    await stop_both()
    await open_app(TEACHER_APP)
    await run(tap, "Start")
    await arrives("Waiting for your student")
    await run(tap_in_whatsapp, link)
    await arrives(r"\d\d:\d\d")
    await run(subprocess.run, ["docker", "restart", "livekit", "passes", "caddy"])
    begun, got = time.time(), None
    # Android gives the microphone to either of the two, so the other one plays the note a fifth up or down.
    while time.time() - begun < 90 and not (near(got, G3) or near(got, C3 * 2 ** (-7 / 12))):
        with Microphone(C3):
            await asyncio.sleep(1)
            got = pitch(await run(hear_speaker, 3))
    took = round(time.time() - begun)
    check("after a restart of the server, they hear each other again", took < 90, f"after {took} s, heard {got and round(got, 1)}")
    check("the student is back in class", await run(find, r"\d\d:\d\d", 5))
    await run(photo, "6-after-a-restart")
    await run(tap, "Leave")
    await open_app(TEACHER_APP)
    check("and the teacher was too", await run(find, "Waiting for your student", 20))
    await run(tap, "Leave")


async def no_surprises():
    """Nobody should end up in a class, with their microphone on, because they opened something else."""
    await stop_both()
    details = link.split("#")[1]
    from_recent_apps = 0x10000000 | 0x00100000  # FLAG_ACTIVITY_NEW_TASK, FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
    await run(shell, f"am start -W -f {from_recent_apps} -a android.intent.action.VIEW -d 'shruticall://join?{details}' {APP}")
    check("the list of recent apps opens the app, not the class", await run(find, "Join class", 20) and not await run(find, "Leave", 3))
    await run(shell, f"monkey -p {CHROME} -c android.intent.category.LAUNCHER 1")
    await asyncio.sleep(6)
    check("opening the browser again leaves you there", await run(on_top) == CHROME, await run(on_top))
    await run(photo, "7-browser-again")


async def what_the_server_keeps():
    knows = await run(what_it_knows)
    check("the server knows two sign-ins and one class", [len(rows) for rows in knows.values()] == [2, 0, 1], knows)
    logs = "".join(
        subprocess.run(["docker", "logs", name], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
        for name in ("livekit", "passes", "caddy")
    )
    key = re.search("k=([^&]+)", link)[1]
    given_away = [word for word in (key, "Ananya", "ananya", "Lakshmi") if word in str(knows) + logs]
    check("but no name, no student's address and no key", len(logs) > 1000 and not given_away, given_away)


async def an_old_link():
    await open_app(TEACHER_APP)
    await run(tap, "Ananya")
    await run(tap, "Make a new link")
    await run(tap, "Make new link")
    await asyncio.sleep(3)
    old = dict(part.split("=", 1) for part in link.split("#")[1].split("&"))
    new = (await run(saved_students, TEACHER_APP))[0]
    knows = await run(what_it_knows)
    check("the server learns about a new link", [room for room, _ in knows["classes"]] == [new["code"]], knows["classes"])
    await open_link(old["r"], old["k"], SERVER)
    check("the old one doesn't open a class any more", await run(find, "This class isn't open.*", 40))
    await run(photo, "7-old-link")
    await run(tap, "OK")

    others = [Caller("Meera", "STUDENT", 19, key=new["key"]), Caller("Lakshmi", "TEACHER", 0, key=new["key"])]
    for other in others:
        await other.join(new["code"])
    await open_link(new["code"], new["key"], SERVER)
    check("a third person doesn't get in", await run(find, "Two people are already in this class.*", 40))
    await run(tap, "OK")
    for other in others:
        await other.leave()


async def another_teacher():
    """The student wants to teach as well. Whoever runs the server decides about that."""
    await run(tap, "Your details")
    await run(tap, "Change your details")
    await run(tap, "I teach")
    await run(tap, "Save", 25, True)
    check("the app without a server built in asks for one", await run(find, "Connect your class server", 10))
    await run(type_into, "Server address", "example.org")
    await run(tap, "Connect", 25, True)
    check("a web page isn't a class server", await run(find, "There is something at this address, but it isn't a class server.", 20))
    await run(photo, "8-wrong-address")
    await run(tap, "example.org")
    await run(shell, "input keyevent KEYCODE_MOVE_END " + "KEYCODE_DEL " * 12)
    await run(type_into, "Server address", f"https://{SERVER}/")
    await run(photo, "8-own-server")
    await run(tap, "Connect", 25, True)
    check("someone the owner hasn't added can't teach there", await run(find, "You can't teach on this server yet", 20))
    check("and hears whom to ask", await run(find, f"Ask the owner of {SERVER} to add {STUDENT[0]}.*", 5))
    await run(photo, "8-not-a-teacher")

    await open_app(TEACHER_APP)
    await run(tap, "Your details")
    check("the settings show the Google account and the server", await run(find, TEACHER[0], 5) and await run(find, SERVER, 5))
    await run(photo, "9-settings")
    await run(tap, "Teachers on your server")
    await run(type_into, "Google address", STUDENT[0])
    await run(tap, "Add teacher")
    check("the owner adds a teacher", await run(find, f"Remove {re.escape(STUDENT[0])}", 10))
    await run(photo, "9-teachers")

    await open_app()
    await run(tap, "Check again")
    check("then they can teach", await run(find, "Add your first student", 20))
    await run(tap, "New student")
    await run(type_into, "Student's name", "Rohan")
    await run(tap, "Add and send link")
    await run(find, "Join my music class.*", 15)
    await run(shell, "input keyevent KEYCODE_BACK")
    await asyncio.sleep(2)
    check("their class is open to their student", len((await run(what_it_knows))["classes"]) == 2)

    await open_app(TEACHER_APP)
    await run(tap, f"Remove {re.escape(STUDENT[0])}")
    await run(tap, "Remove")
    await asyncio.sleep(2)
    knows = await run(what_it_knows)
    check("the owner can take that back, which closes their classes", (len(knows["teachers"]), len(knows["classes"])) == (0, 1), knows)
    await run(shell, "input keyevent KEYCODE_BACK")


async def signing_out():
    await open_app(TEACHER_APP)
    await run(ask_database, "DELETE FROM sessions")
    await run(tap, "Start")
    check("if the server has forgotten you, you sign in again", await run(find, "Continue with Google", 40) and await run(find, "Not now", 5))
    await run(photo, "10-sign-in-again")
    await run(tap, "Continue with Google")
    check("and carry on where you were", await run(find, "Your students", 30))

    await run(subprocess.run, ["docker", "stop", "caddy"], stdout=subprocess.DEVNULL)
    await run(tap, "Start")
    check("a server that is down says so", await run(find, "Couldn't reach the class server.*", 60))
    await run(photo, "10-server-down")
    await run(tap, "OK")
    await run(subprocess.run, ["docker", "start", "caddy"], stdout=subprocess.DEVNULL)
    await asyncio.sleep(5)

    await run(tap, "Your details")
    await run(tap, "Google account")
    check("the account page says who you are and where", await run(find, f"Signed in to your class server, {SERVER}", 5))
    await run(photo, "10-account")
    await run(tap, "Sign out")
    check("signing out asks who comes next", await run(find, "Continue with Google", 10))
    await asyncio.sleep(3)
    check("and the server hears about it", not (await run(what_it_knows))["sessions"])
    await run(tap, "Not now")
    check("the students are still there", await run(find, "Your students", 10))
    await run(tap, "Your details")
    await run(tap, "Sign in with Google")
    await run(tap, "Continue with Google")
    check("signing in again works from the settings", await run(find, "Your students", 30) and not await run(find, "Continue with Google", 1))

    await run(tap, "Your details")
    await run(tap, "Google account")
    await run(tap, "Delete account")
    check("deleting the account asks first", await run(find, "Delete your account\\?", 5))
    await run(photo, "10-delete")
    await run(tap, "Delete")
    check("then you are signed out", await run(find, "Continue with Google", 20))
    knows = await run(what_it_knows)
    check("and the server knows nothing about you", not any(knows.values()), knows)


async def main():
    threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", 9100), Google).serve_forever, daemon=True).start()
    check_app.start("app/build/outputs/apk/checkTeacher/app-checkTeacher.apk")
    trust_the_server()
    skip_chromes_welcome()
    await go_through([(part, ()) for part in (
        a_teacher_starts, a_student_gets_the_link, the_first_class, the_next_class, the_server_restarts, no_surprises,
        what_the_server_keeps, an_old_link, another_teacher, signing_out,
    )])


if __name__ == "__main__":
    asyncio.run(main())
