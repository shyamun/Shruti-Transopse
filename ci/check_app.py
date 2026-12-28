"""Uses the real app on an emulator, in a real LiveKit call, and checks what both people hear.

This script plays everyone else in the call: the teacher, a student, a second student who got hold of
the link, and an eavesdropper who has no link. It sings into the emulator's microphone and listens to
its speaker over the emulator's gRPC port. Results land in check-results/. The workflow in
.github/workflows/check.yml sets it up.
"""
import asyncio
import json
import os
import re
import subprocess
import sys
import threading
import time
import traceback
import wave
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import numpy as np
from livekit import api, rtc
from PIL import Image

RATE = 48000
C3, G3, A3 = 130.81, 196.0, 220.0
ROOM = "chk-room-one"
KEY = "Ab3dEf6hIj9kLm2nOp5qRs"
ORANGE = (235, 120, 30)
SINGING = (168, 199, 250)  # the line around whoever is singing
CLOCK = r"\d+:\d\d [AP]M"
APP = "app.shruticall"
TEACHER_APP = "app.shruticall.teacher"
HOST = subprocess.check_output(["hostname", "-I"], text=True).split()[0]
OUT = Path("check-results")
OUT.mkdir(exist_ok=True)
results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), str(detail)))
    print(("PASS  " if ok else "FAIL  ") + name + (f"  ({detail})" if detail != "" else ""), flush=True)


# ---- a stand-in for LiveKit's development token server ----

def token(identity, room):
    grants = api.VideoGrants(room_join=True, room=room)
    return api.AccessToken("devkey", "secret").with_identity(identity).with_grants(grants).to_jwt()


class TokenServer(BaseHTTPRequestHandler):
    asked = []  # everything the app has told it
    wait = 0

    def do_POST(self):
        ask = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        known = self.headers["X-Sandbox-ID"] == "test-server"
        self.asked.append(ask)
        time.sleep(self.wait)
        body = json.dumps({
            "server_url": f"ws://{HOST}:7880",
            "participant_token": token(ask["participant_identity"], ask["room_name"]),
        } if known else {"error": "not found"}).encode()
        self.send_response(200 if known else 404)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


# ---- sound ----

def voice(hz, seconds):
    """A steady "aa" at a known pitch."""
    t = np.arange(int(RATE * seconds)) / RATE
    x = np.zeros_like(t)
    for h in range(1, 30):
        f = h * hz
        loud = sum(1 / (1 + ((f - c) / w) ** 2) for c, w in ((700, 130), (1200, 160), (2600, 250))) + 0.05
        x += loud * np.sin(2 * np.pi * f * t) / h ** 0.5
    return (x / np.abs(x).max() * 0.5).astype(np.float32)


takes = 0


def pitch(x):
    """Pitch of a steady voice, or None if there is hardly any sound. Keeps the recording too."""
    global takes
    takes += 1
    with wave.open(str(OUT / f"sound-{takes}.wav"), "wb") as f:
        f.setparams((1, 2, RATE, 0, "NONE", ""))
        f.writeframes((np.clip(x, -1, 1) * 32767).astype(np.int16).tobytes())
    x = np.asarray(x, dtype=np.float64)
    if len(x) < RATE or np.sqrt(np.mean(x[-RATE:] ** 2)) < 0.003:
        return None
    x = x[-RATE:] - np.mean(x[-RATE:])
    size = 2 * len(x)
    ac = np.fft.irfft(np.abs(np.fft.rfft(x, size)) ** 2)[: RATE // 50]
    lo, hi = RATE // 450, RATE // 60
    top = max(ac[lo:hi])
    lag = next(i for i in range(lo, hi) if ac[i] > 0.93 * top and ac[i] >= ac[i - 1] and ac[i] >= ac[i + 1])
    a, b, c = ac[lag - 1 : lag + 2]
    return RATE / (lag + 0.5 * (a - c) / (a - 2 * b + c))


def near(got, want):
    return got is not None and abs(1200 * np.log2(got / want)) < 25


def clearness(x, hz):
    """How much of the sound is a voice singing at hz: near 1 for the real thing, about 0.1 for noise."""
    x = np.asarray(x[-RATE:], dtype=np.float64)
    if len(x) < RATE or np.sqrt(np.mean(x ** 2)) < 0.003:
        return 0.0
    power = np.abs(np.fft.rfft(x * np.hanning(len(x)))) ** 2
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    band = (f > 60) & (f < 1500)
    note = band & (np.abs(f - np.round(f / hz) * hz) < 6)
    return float(power[note].sum() / power[band].sum())


def likeness(one, two):
    """1 for the same picture, around 0 for two that have nothing to do with each other."""
    return float(np.corrcoef(one.ravel(), two.ravel())[0, 1]) if one.std() and two.std() else 0.0


def emulator():
    """The emulator's own remote control, built from the definition that ships with it."""
    from grpc_tools import protoc
    import grpc
    import grpc_tools

    made = Path("/tmp/emulator-grpc")
    made.mkdir(exist_ok=True)
    source = Path(os.environ["ANDROID_HOME"]) / "emulator" / "lib"
    shared = Path(grpc_tools.__file__).parent / "_proto"
    protoc.main(["", f"-I{source}", f"-I{shared}", f"--python_out={made}", f"--grpc_python_out={made}", "emulator_controller.proto"])
    sys.path.insert(0, str(made))
    import emulator_controller_pb2 as pb
    import emulator_controller_pb2_grpc as pb_grpc

    return pb, pb_grpc.EmulatorControllerStub(grpc.insecure_channel("127.0.0.1:8554"))


def hear_speaker(seconds=4):
    fmt = pb.AudioFormat(samplingRate=RATE, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16)
    sound, end, stream = b"", time.time() + seconds, phone.streamAudio(fmt, timeout=seconds + 5)
    try:
        for packet in stream:
            sound += packet.audio
            if time.time() > end:
                break
    except Exception as e:
        print("      speaker:", str(e)[:300], flush=True)
    stream.cancel()
    return np.frombuffer(sound[: len(sound) // 2 * 2], dtype=np.int16).astype(np.float32) / 32768


class Microphone:
    """Sings into the emulator's microphone until stopped."""

    def __init__(self, hz):
        self.sound = (voice(hz, 100 / hz * 100) * 32767).astype(np.int16)

    def __enter__(self):
        self.on = True
        self.call = phone.injectAudio.future(self._packets())
        return self

    def _packets(self):
        fmt = pb.AudioFormat(samplingRate=RATE, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16)
        n, at, start = RATE // 50, 0, time.time()
        while self.on:
            yield pb.AudioPacket(format=fmt, audio=np.take(self.sound, range(at, at + n), mode="wrap").tobytes())
            at += n
            time.sleep(max(0, start + at / RATE - 0.1 - time.time()))

    def __exit__(self, *_):
        self.on = False
        time.sleep(0.2)
        if self.call.done() and self.call.exception():
            print("      microphone:", self.call.exception().details(), flush=True)
        self.call.cancel()
        time.sleep(0.5)


# ---- the phone ----

def adb(*args, binary=False):
    done = subprocess.run(["adb", *args], capture_output=True, timeout=90)
    return done.stdout if binary else done.stdout.decode(errors="replace")


def shell(command):
    return adb("shell", command)


def photo(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def nodes():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty")
    start, end = raw.find("<?xml"), raw.rfind("</hierarchy>")
    if start < 0 or end < 0:
        return []
    found = []
    for n in ET.fromstring(raw[start : end + len("</hierarchy>")]).iter("node"):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
        found.append((n.get("text") or n.get("content-desc") or "", (x1 + x2) // 2, (y1 + y2) // 2, n))
    return found


def find(pattern, seconds=25, scroll=False):
    end = time.time() + seconds
    while time.time() < end:
        seen = nodes()
        for text, x, y, n in seen:
            if re.fullmatch(pattern, text, re.S):
                return text, x, y, n
        wait = [(x, y) for text, x, y, _ in seen if text == "Wait"]
        if wait and any("isn't responding" in text for text, *_ in seen):
            shell(f"input tap {wait[0][0]} {wait[0][1]}")
        elif scroll:
            shell("input swipe 540 1700 540 1000 300")
        time.sleep(0.5)
    return None


def tap(pattern, seconds=25, scroll=False):
    hit = find(pattern, seconds, scroll)
    if hit is None:
        raise AssertionError(f"Never saw {pattern!r}. On screen: {[t for t, *_ in nodes() if t]}")
    shell(f"input tap {hit[1]} {hit[2]}")
    time.sleep(0.8)
    return hit


def tap_lowest(pattern):
    """For a word that is on screen more than once, such as Join class on the page and in the sheet over it."""
    y, x = max((y, x) for text, x, y, _ in nodes() if re.fullmatch(pattern, text))
    shell(f"input tap {x} {y}")
    time.sleep(0.8)


def tap_switch():
    for _, x, y, n in nodes():
        if n.get("checkable") == "true" and n.get("clickable") == "true":
            shell(f"input tap {x} {y}")
            time.sleep(0.8)
            return
    raise AssertionError("No switch on screen")


def type_into(label, text):
    """Types a few letters at a time. Android throws away keys that have waited 10 seconds, and this emulator is slow."""
    tap(label)
    for _ in range(3):
        if all(type_piece(text[:end], text[start:end]) for start, end in pieces(text)):
            break
        shell("input keyevent 123")  # to the end, then wipe it all and start again
        for _ in range(0, len(text) + 5, 10):
            shell("input keyevent" + " 67" * 10)
    shell("input keyevent 111")  # puts the keyboard away
    time.sleep(0.8)


def pieces(text, size=10):
    """Where each piece starts and ends. "%s" is how adb types a space, so it is never cut in half."""
    keys, at = re.findall("%s|.", text), 0
    for i in range(0, len(keys), size):
        end = at + len("".join(keys[i : i + size]))
        yield at, end
        at = end


def type_piece(so_far, piece):
    shell(f"input text '{piece}'")
    return find(re.escape(so_far.replace("%s", " ")), 12) is not None


# ---- the other people ----

class Caller:
    """Someone else in the call. With the class key they take part. Without it they can only try to listen in."""

    everyone = set()

    def __init__(self, name, role=None, sa=0, note=C3, key=KEY):
        self.name, self.role, self.sa, self.key = name, role, sa, key
        self.note = (voice(note, 100 / note * 100) * 32767).astype(np.int16)
        self.everyone.add(name)
        self.reset()

    def reset(self):
        self.messages, self.heard, self.seen, self.jobs, self.film = [], {}, {}, [], None
        self.singing = False
        self.room = rtc.Room()
        self.room.on("data_received", self._message)
        self.room.on("track_subscribed", self._track)
        self.room.on("participant_connected", lambda _: self.hello())

    async def join(self, room=ROOM):
        lock = rtc.E2EEOptions(key_provider_options=rtc.KeyProviderOptions(shared_key=self.key.encode())) if self.key else None
        await self.room.connect("ws://127.0.0.1:7880", token(self.name, room), rtc.RoomOptions(encryption=lock))
        source = rtc.AudioSource(RATE, 1)
        self.voice = rtc.LocalAudioTrack.create_audio_track("voice", source)
        await self.room.local_participant.publish_track(self.voice, rtc.TrackPublishOptions(source=rtc.TrackSource.SOURCE_MICROPHONE, dtx=False))
        self.jobs.append(asyncio.create_task(self._sing(source)))
        self.hello()

    async def leave(self):
        for job in filter(None, [*self.jobs, self.film]):
            job.cancel()
        await self.room.disconnect()
        self.reset()

    async def _sing(self, source):
        at, n = 0, RATE // 100
        while True:
            block = self.note[at : at + n] if self.singing else np.zeros(n, np.int16)
            at = (at + n) % (len(self.note) - n)
            await source.capture_frame(rtc.AudioFrame(block.tobytes(), RATE, 1, n))

    async def show(self, colour):
        """Switches on a camera pointed at a plain wall."""
        source = rtc.VideoSource(640, 360)
        self.camera = rtc.LocalVideoTrack.create_video_track("camera", source)
        options = rtc.TrackPublishOptions(source=rtc.TrackSource.SOURCE_CAMERA, simulcast=False)
        await self.room.local_participant.publish_track(self.camera, options)
        wall = np.full((360, 640, 4), (*colour, 255), np.uint8).tobytes()

        async def film():
            while True:
                source.capture_frame(rtc.VideoFrame(640, 360, rtc.VideoBufferType.RGBA, wall))
                await asyncio.sleep(1 / 15)

        self.film = asyncio.create_task(film())

    async def stop_showing(self):
        self.film.cancel()
        await self.room.local_participant.unpublish_track(self.camera.sid)

    def _track(self, track, _, person):
        listen = self._record if track.kind == rtc.TrackKind.KIND_AUDIO else self._watch
        self.jobs.append(asyncio.create_task(listen(track, person.identity)))

    async def _record(self, track, who):
        async for event in rtc.AudioStream(track, sample_rate=RATE, num_channels=1):
            frame = np.frombuffer(event.frame.data, dtype=np.int16).astype(np.float32) / 32768
            self.heard[who] = np.concatenate([self.heard.get(who, frame[:0])[-4 * RATE :], frame])

    async def _watch(self, track, who):
        async for event in rtc.VideoStream(track, format=rtc.VideoBufferType.RGB24):
            frame = event.frame
            picture = Image.frombytes("RGB", (frame.width, frame.height), bytes(frame.data)).convert("L").resize((64, 36))
            self.seen.setdefault(who, []).append(np.asarray(picture, dtype=np.float64))

    def _message(self, packet):
        if packet.topic != "shruti":
            return
        message = json.loads(packet.data)
        self.messages.append(message)
        print(f"      {self.name} gets", message, flush=True)
        if message.get("type") == "hello" and not message.get("reply"):
            self.hello(reply=True)

    def hello(self, reply=False):
        if self.role:
            asyncio.create_task(self.say(type="hello", name=self.name, role=self.role, sa=self.sa, reply=reply))

    async def say(self, **message):
        await self.room.local_participant.publish_data(json.dumps(message), topic="shruti")

    def app(self):
        """The app's ID in this call, or None if it isn't here."""
        return next((who for who in self.room.remote_participants if who not in self.everyone), None)

    async def listen(self, who=None, seconds=4):
        """What comes from the app, or from someone else, over the next few seconds."""
        who = who or self.app()
        self.heard.pop(who, None)
        await asyncio.sleep(seconds)
        return self.heard.get(who, np.zeros(0, np.float32))

    async def hears(self):
        return pitch(await self.listen())

    async def told(self, seconds=8, **want):
        end = time.time() + seconds
        while time.time() < end:
            if any(all(m.get(k) == v for k, v in want.items()) for m in self.messages):
                return True
            await asyncio.sleep(0.2)
        return False


run = asyncio.to_thread


async def open_link(code=ROOM, key=KEY, server="test-server"):
    link = f"shruticall://join?r={code}&k={key}&s={server}&t=Lakshmi&sa=0"
    await run(shell, f"am start -W -a android.intent.action.VIEW -d '{link}' {APP}")


async def open_app(app=APP):
    await run(shell, f"am start -W -n {app}/app.shruticall.MainActivity")
    await asyncio.sleep(2)


async def join_class(teacher):
    """Taps Join until the call is up. The emulator's network sometimes needs another go."""
    for attempt in range(1, 4):
        teacher.messages.clear()
        await run(tap, "Join class")
        if await teacher.told(type="hello", role="STUDENT", sa=19, seconds=30):
            break
        await run(photo, f"no-connection-{attempt}")
        await run(tap, "Leave", 3)
        await asyncio.sleep(3)
    return attempt


def server_says(*words, seconds=10):
    """Waits for a line in the LiveKit server's log with all of these words in it."""
    end = time.time() + seconds
    while time.time() < end:
        log = subprocess.run(["docker", "logs", "--since", "30s", "livekit"], capture_output=True, text=True)
        if any(all(word in line for word in words) for line in (log.stdout + log.stderr).splitlines()):
            return True
        time.sleep(1)
    return False


async def picture_of(colour, seconds=12):
    """Whether the other person's camera, pointed at a plain wall, shows up on the phone's screen."""
    end = time.time() + seconds
    while True:
        await run(photo, "6-camera")
        screen = Image.open(OUT / "6-camera.png").convert("RGB")
        dot = screen.getpixel((screen.width // 3, screen.height // 3))
        if max(abs(a - b) for a, b in zip(dot, colour)) < 40 or time.time() > end:
            return max(abs(a - b) for a, b in zip(dot, colour)) < 40, dot
        await asyncio.sleep(1)


async def student_class(teacher):
    await open_link()
    check("first launch asks for your shruti", await run(find, "Welcome to Shruti Call") and await run(find, "Where is your Sa\\?", 5))
    await run(photo, "1-first-launch")
    await run(type_into, "Your name", "Ananya")
    await run(tap, "G, 5 kattai")
    await run(tap, "Higher voice", 25, True)
    await run(photo, "2-shruti")
    await run(tap, "Save", 25, True)
    check("the link offers the teacher's class", await run(find, "Lakshmi's class"))
    await run(photo, "3-student-home")
    attempt = await join_class(teacher)
    check("joins and tells the teacher who it is", await teacher.told(type="hello", name="Ananya", sa=19), f"attempt {attempt}")
    check("shows the shift", await run(find, r"\+7"))
    check("tells the teacher how far it shifts", await teacher.told(type="shift", semitones=7))
    await run(photo, "4-in-class")
    await run(tap, "Private")
    check("explains that the call is private", await run(find, "Only your two phones can open this class", 10))
    await run(photo, "4-private")
    await run(shell, "input keyevent KEYCODE_BACK")
    await run(find, "Shift to my shruti")

    teacher.singing = True
    await asyncio.sleep(2)
    await run(photo, "4-singing")
    got = pitch(await run(hear_speaker))
    check("student hears the teacher's C as G", near(got, G3), f"wanted {G3} Hz, heard {got and round(got, 1)}")
    teacher.singing = False
    screen = Image.open(OUT / "4-singing.png").convert("RGB")
    line = screen.crop((0, 900, 60, 901)).getdata()
    check("shows that the teacher is singing", any(max(abs(a - b) for a, b in zip(dot, SINGING)) < 12 for dot in line))
    teacher.voice.mute()
    check("shows when the teacher's microphone is off", await run(find, "Their microphone is off", 10))
    teacher.voice.unmute()
    with Microphone(G3):
        await asyncio.sleep(2)
        got = await teacher.hears()
        check("teacher hears the student's G as C", near(got, C3), f"wanted {C3} Hz, heard {got and round(got, 1)}")
        await teacher.say(type="original", on=True)
        await asyncio.sleep(1)
        got = await teacher.hears()
        check("teacher can ask for the real voice", near(got, G3), f"wanted {G3} Hz, heard {got and round(got, 1)}")
        await run(photo, "5-original-asked")
        await teacher.say(type="original", on=False)

    teacher.messages.clear()
    await run(tap_switch)
    check("the switch turns the shift off", await teacher.told(type="shift", semitones=0))
    teacher.singing = True
    await asyncio.sleep(1)
    got = pitch(await run(hear_speaker))
    check("with it off the teacher sounds as sung", near(got, C3), f"wanted {C3} Hz, heard {got and round(got, 1)}")
    teacher.singing = False
    teacher.messages.clear()
    await run(tap_switch)
    check("and on again", await teacher.told(type="shift", semitones=7))
    teacher.messages.clear()
    await run(tap, "Try the lower octave .*")
    check("the octave button gives the smaller shift", await teacher.told(type="shift", semitones=-5))
    await run(tap, "Try the higher octave .*")

    await run(tap, "Turn camera on")
    await teacher.show(ORANGE)
    seen, colour = await picture_of(ORANGE)
    check("student sees the teacher", seen, colour)
    check("teacher sees the student", len(teacher.seen.get(teacher.app(), [])) > 10, f"{len(teacher.seen.get(teacher.app(), []))} pictures")
    back = []
    for _ in range(4):
        await teacher.stop_showing()
        await asyncio.sleep(1)
        await teacher.show(ORANGE)
        back.append(await picture_of(ORANGE))
    check("and again each time the teacher's camera comes back", all(seen for seen, _ in back), [colour for _, colour in back])

    await run(shell, "input keyevent KEYCODE_HOME")
    check("off the screen, the phone stops receiving the camera", await run(server_says, "close downtrack", teacher.camera.sid))
    await open_app()
    seen, colour = await picture_of(ORANGE)
    check("and the picture is back when the app is", seen, colour)


async def eavesdropper(teacher):
    """Someone LiveKit lets in, but who doesn't have the class link."""
    spy = Caller("spy", note=A3, key=None)
    await spy.join()
    check("warns that someone without the link is there", await run(find, "Someone else is connected but hasn't given a name.*", 40))
    await run(photo, "7-eavesdropper")
    # A decoder will draw something from almost any scrambled data, so look at what it drew.
    real = teacher.seen[teacher.app()][-1]
    alike = [max(likeness(got, real), likeness(got, real[:, ::-1])) for got in spy.seen.get(teacher.app(), [])]
    check("the eavesdropper can't make out the pictures", max(alike, default=0) < 0.6, f"{len(alike)} pictures, likeness {[round(a, 2) for a in alike[:5]]}")

    # The test machine can't keep the sound steady while it also draws and films.
    await run(tap, "Turn camera off")
    await teacher.stop_showing()
    check("the student's camera goes off", await run(find, "Turn camera on", 5))
    await asyncio.sleep(2)

    # One at a time: when both sing the same note, the phone takes the student for an echo of its speaker.
    teacher.singing = True
    await asyncio.sleep(2)
    from_teacher = clearness(await spy.listen(teacher.name), C3)
    teacher.singing = False
    with Microphone(G3):
        await asyncio.sleep(2)
        to_teacher, to_spy = [clearness(x, C3) for x in await asyncio.gather(teacher.listen(), spy.listen())]
    check("the teacher hears the student clearly", to_teacher > 0.8, round(to_teacher, 2))
    check("the eavesdropper can't make out the student", to_spy < 0.4, round(to_spy, 2))
    check("or the teacher", from_teacher < 0.4, round(from_teacher, 2))
    check("and reads no messages", not spy.messages, spy.messages)

    spy.singing = True
    await asyncio.sleep(1)
    sound = await run(hear_speaker)
    check("the student can't hear them either", pitch(sound) is None, f"heard {pitch(sound)}")
    spy.singing = False
    await spy.say(type="original", on=True)
    with Microphone(G3):
        await asyncio.sleep(2)
        got = await teacher.hears()
        check("their messages are ignored", near(got, C3), f"heard {got and round(got, 1)}")

    server = api.LiveKitAPI("http://127.0.0.1:7880", "devkey", "secret")
    there = (await server.room.list_participants(api.ListParticipantsRequest(room=ROOM))).participants
    await server.aclose()
    app = next(p for p in there if p.identity == teacher.app())
    check("LiveKit has no name for the student", not app.name and "Ananya" not in str(app), app.identity)
    check("and knows every track is encrypted", app.tracks and all(t.encryption == 1 for t in app.tracks))
    await spy.leave()
    await asyncio.sleep(2)
    check("the warning goes when they do", not await run(find, "Someone else is connected.*", 2))


async def uninvited(teacher):
    """Someone who got hold of the class link."""
    priya = Caller("Priya", "STUDENT", 14)
    await priya.join()
    check("warns that someone else is in the class", await run(find, "Priya is also in this class.*", 20))
    await run(photo, "8-uninvited")
    await run(shell, "settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    await asyncio.sleep(3)
    buttons = [await run(find, label, 8) for label in ("Mute", "Leave")]
    check("Mute and Leave stay in reach with the phone on its side", all(b and b[2] < 1080 for b in buttons))
    await run(photo, "8-on-its-side")
    await run(shell, "settings put system user_rotation 0")
    await asyncio.sleep(3)
    await priya.leave()
    check("and still says so after they leave", await run(find, "Priya opened this class link too.*", 10))


async def in_the_background(teacher):
    await run(shell, "input keyevent KEYCODE_HOME")
    await asyncio.sleep(8)
    with Microphone(G3):
        await asyncio.sleep(2)
        got = await teacher.hears()
        check("the class carries on in the background", near(got, C3), f"heard {got and round(got, 1)}")
    await run(shell, "cmd statusbar expand-notifications")
    await asyncio.sleep(2)
    await run(photo, "9-notification")
    teacher.messages.clear()
    if await run(find, "Class with Lakshmi", 5) and not await run(find, "(?i)Turn shift off", 2):
        await run(tap, "Expand", 5)
    await run(tap, "(?i)Turn shift off", 10)
    check("the notification switches the shift", await teacher.told(type="shift", semitones=0))
    await run(shell, "cmd statusbar collapse")

    await run(adb, "root")
    await asyncio.sleep(4)
    teacher.messages.clear()
    await run(shell, f"am broadcast -n {APP}/.widget.ShiftWidget -a app.shruticall.WIDGET_TOGGLE")
    check("the widget's tap switches the shift", await teacher.told(type="shift", semitones=7))

    await open_app()
    check("coming back shows the call again", await run(find, r"\+7"))
    await run(tap, "Leave")
    check("leaving goes home", await run(find, "Lakshmi's class"))
    await run(tap, "Classes")
    check("a student's Classes tab lists the class", await run(find, CLOCK + ", Lakshmi", 10) and await run(find, "Under 15 min", 5))
    await run(photo, "9-student-classes")
    check("with nothing else to choose", not await run(find, "Students|All classes|Share .*", 1))
    await run(tap, CLOCK + ", Lakshmi")
    check("tapping it gives the exact length", await run(find, r"\d+ min( \d+ sec)?", 10) and await run(find, "Teacher's Sa", 5))
    await run(photo, "9-student-class")
    check("but a student can't change it", not await run(find, "Add a note|Delete this class", 1))
    await run(shell, "input keyevent KEYCODE_BACK")
    await run(tap, "Home")
    await asyncio.sleep(3)
    check("the teacher sees the student leave", not teacher.app())
    check("nothing keeps running", "CallService" not in await run(shell, f"dumpsys activity services {APP}"))


async def joining_again(teacher):
    _, x, y, _ = await run(find, "Join class")
    TokenServer.wait = 4  # long enough to press Mute before the call is up
    teacher.messages.clear()
    await run(shell, f"input tap {x} {y}")
    await run(tap, "Mute", 4)
    TokenServer.wait = 0
    check("joins again", await teacher.told(type="hello", role="STUDENT", seconds=30))
    with Microphone(G3):
        sound = await teacher.listen(seconds=5)
        check("pressing Mute while it connects sticks", clearness(sound, C3) < 0.4 and await run(find, "Unmute", 3), round(clearness(sound, C3), 2))
        await run(tap, "Unmute")
        await asyncio.sleep(1)
        got = await teacher.hears()
        check("and Unmute brings the voice back", near(got, C3), f"heard {got and round(got, 1)}")
    await run(tap, "Leave")
    await run(find, "Join class")

    priya = Caller("Priya", "STUDENT", 14)
    await priya.join()
    await asyncio.sleep(3)
    await run(tap, "Join class")
    check("is turned away when the place is taken", await run(find, "Someone is already in this class.*", 40))
    await run(photo, "10-turned-away")
    await asyncio.sleep(2)
    check("and really leaves", not teacher.app())
    await priya.leave()
    await run(tap, "OK")

    await open_link(server="wrong-server")
    await run(tap, "Join class")
    check("a link with a wrong server says so", await run(find, "LiveKit doesn't accept this class link.*"))
    await run(tap, "OK")
    teacher.messages.clear()
    await run(tap, "Join with another link")
    await run(type_into, "Class link", f"#r={ROOM}&k={KEY}&s=test-server&t=Lakshmi&sa=0")
    check("a pasted link is recognised", await run(find, "Join with a link", 5) and await run(find, "Lakshmi's class", 5))
    await run(photo, "10-pasted-link")
    await run(tap_lowest, "Join class")
    check("and joins straight away", await teacher.told(type="hello", role="STUDENT", seconds=30))
    await run(tap, "Leave", 30)


def saved_students(app=APP):
    saved = ET.fromstring(shell(f"cat /data/data/{app}/shared_prefs/shruti-call.xml"))
    return json.loads(saved.find("string[@name='students']").text)


def past_classes(app=APP):
    """What the app's class history holds, newest first. Reads a copy, to leave the app's own file alone."""
    shell(f"rm -f /data/local/tmp/history.db*; cp /data/data/{app}/databases/history.db* /data/local/tmp/")
    return json.loads(shell("sqlite3 -json /data/local/tmp/history.db 'SELECT * FROM classes ORDER BY started DESC'") or "[]")


async def set_up_teacher(student):
    """Fills in everything a new teacher is asked for, and gives back the message their first student gets."""
    await run(tap, "I teach")
    await run(tap, "C, 1 kattai", 25, True)
    await run(tap, "Lower voice", 25, True)
    await run(tap, "Save", 25, True)
    check("a new teacher is asked for the class server", await run(find, "Connect your class server"))
    await run(type_into, "Token server ID", "wrong")
    await run(tap, "Connect", 25, True)
    check("a wrong ID is caught straight away", await run(find, "LiveKit doesn't know this ID.*"))
    await run(photo, "11-wrong-server")
    await run(tap, "wrong")
    await run(shell, "input keyevent KEYCODE_MOVE_END " + "KEYCODE_DEL " * 5)
    await run(type_into, "Token server ID", "test-server")
    await run(tap, "Connect", 25, True)
    await run(find, "Add your first student")
    await run(photo, "11-no-students")
    await run(tap, "New student")
    await run(type_into, "Student's name", student)
    await run(photo, "11-new-student")
    await run(tap, "Add and send link")
    message = await run(find, "Join my music class.*", 15)
    await run(photo, "12-share")
    await run(shell, "input keyevent KEYCODE_BACK")
    check("the student is listed", await run(find, "Your students") and await run(find, student, 5))
    return message[0] if message else ""


async def both_apps():
    """A class between two copies of the app, first with the student singing, then with the teacher.

    Android gives the microphone to whichever copy was in the call first, so they take turns at that.
    """
    print(await run(adb, "install", "-r", "-g", "app/build/outputs/apk/checkTeacher/app-checkTeacher.apk"))
    await open_app(TEACHER_APP)
    await run(type_into, "Your name", "Lakshmi")
    await set_up_teacher("Ananya")
    link = (await run(saved_students, TEACHER_APP))[0]

    async def join(opening, button, until):
        """The emulator's network sometimes needs another go."""
        for attempt in range(1, 4):
            await opening
            await run(tap, button)
            if await run(find, until, 25):
                return attempt
            await run(photo, f"no-connection-{button}-{attempt}")
            await run(tap, "Leave", 3)
            opening = asyncio.sleep(3)

    def teacher_joins(until):
        return join(open_app(TEACHER_APP), "Start", until)

    def student_joins(until):
        return join(open_link(link["code"], link["key"]), "Join class", until)

    await student_joins("Waiting for your teacher")
    attempt = await teacher_joins("You hear Ananya in C")
    check("two real apps meet", attempt, f"attempt {attempt}")
    await run(photo, "18-both-teacher")
    with Microphone(G3):
        await asyncio.sleep(2)
        got = pitch(await run(hear_speaker))
        check("the teacher's app plays the student's G as C", near(got, C3), f"wanted {C3} Hz, heard {got and round(got, 1)}")
    await run(tap, "Write a class note")
    await run(type_into, "What to practise", "Sarali%s1%sto%s5")
    await run(photo, "18-writing-a-note")
    await run(tap, "Save")
    check("the teacher sees the note", await run(find, "Sarali 1 to 5", 10))
    await open_app()
    check("and so does the student", await run(find, "Sarali 1 to 5", 10))
    await run(photo, "18-note-arrived")
    await open_app(TEACHER_APP)
    await run(tap, "Leave")
    await open_app()
    check("the student sees the teacher leave", await run(find, "Waiting for your teacher", 20))
    for app in (APP, TEACHER_APP):
        await run(shell, f"am force-stop {app}")  # so that Android forgets who had the microphone
    await asyncio.sleep(3)

    await teacher_joins("Waiting for your student")
    attempt = await student_joins(r"\d\d:\d\d")
    check("they meet in the other order too", attempt, f"attempt {attempt}")
    await run(photo, "19-both-student")
    with Microphone(C3):
        await asyncio.sleep(2)
        got = pitch(await run(hear_speaker))
        check("the student's app plays the teacher's C as G", near(got, G3), f"wanted {G3} Hz, heard {got and round(got, 1)}")
    await asyncio.sleep(16)
    await run(shell, f"am force-stop {APP}")  # as if the student's phone had died
    died = int(await run(shell, "date +%s000"))
    student = (await run(past_classes))[0]
    check("a phone that dies still has the class", 0 <= died - student["ended"] < 20_000, f"{(died - student['ended']) / 1000} s lost")
    check("with the teacher's note", student["name"] == "Lakshmi" and student["note"] == "Sarali 1 to 5", student)

    await open_app(TEACHER_APP)
    await run(tap, "Leave", 40)
    teacher = await run(past_classes, TEACHER_APP)
    check("a short break doesn't split the class in two", len(teacher) == 1 and teacher[0]["ended"] - teacher[0]["started"] > 60_000, teacher)
    await run(tap, "Classes")
    await run(tap, "Ananya")
    await run(tap, CLOCK)
    check("the teacher's copy has the note too", await run(find, "Sarali 1 to 5", 10))
    await run(photo, "19-teacher-class")
    await run(shell, f"am force-stop {TEACHER_APP}")
    await open_app()


async def teacher_side():
    await run(tap, "Your details")
    await run(photo, "11-you")
    await run(tap, "Change your details")
    shared = await set_up_teacher("Rohan")
    await run(photo, "11-teacher-home")
    first = (await run(saved_students))[0]
    check("the link sent to a new student carries the room and its key", f"#r={first['code']}&k={first['key']}&" in shared)

    await run(tap, "Start")
    check("the teacher waits in the class", await run(find, "Waiting for your student", 40))
    await run(tap, "Send class link")
    again = await run(find, "Join my music class.*", 15)
    check("and can send the link again from there", again and again[0] == shared)
    await run(shell, "input keyevent KEYCODE_BACK")
    check("with the student's name on top", await run(find, "Rohan", 5))
    await run(photo, "13-teacher-waiting")
    student = Caller("Rohan K", "STUDENT", 19, key=first["key"])
    await student.join(first["code"])
    check("hears from the teacher's phone", await student.told(type="hello", name="Ananya", role="TEACHER", sa=0, seconds=15))
    await student.say(type="shift", semitones=7)
    check("shows who came and where they sing", await run(find, "You hear Rohan K in C") and await run(find, "G", 5))
    await run(photo, "14-teacher-in-class")
    student.singing = True
    await asyncio.sleep(2)
    got = pitch(await run(hear_speaker))
    check("the teacher hears the student", near(got, C3), f"wanted {C3} Hz, heard {got and round(got, 1)}")
    student.singing = False
    with Microphone(G3):
        await asyncio.sleep(2)
        got = await student.hears()
        check("the teacher's own voice is left alone", near(got, G3), f"wanted {G3} Hz, heard {got and round(got, 1)}")
    await run(tap_switch)
    check("the teacher can ask for the real voice", await student.told(type="original", on=True))
    await run(tap, "Leave")
    await student.leave()

    await run(tap, "Rohan")
    await run(photo, "15-student")
    await run(tap, "Make a new link")
    await run(photo, "16-new-link")
    await run(tap, "Make new link")
    second = (await run(saved_students))[0]
    fresh = second["name"] == "Rohan" and second["code"] != first["code"] and second["key"] != first["key"]
    check("a new link changes both the room and the key", fresh)
    await run(tap, "Classes")
    check("and keeps the student's past classes", await run(find, r"1 class\. Last on .*", 10))


async def a_busy_teacher():
    """Looks through two months of made-up classes, the way a teacher with several students would."""
    await run(shell, f"am force-stop {APP}")
    rohan = (await run(saved_students))[0]["id"]
    now = int(await run(shell, "date +%s000"))
    made_up = [
        (rohan, "Rohan", 7, ((1, 56, "Mayamalavagowla: sarali 1 to 5 in two speeds. Hold the top Sa for four counts."), (4, 62, ""), (8, 31, ""), (33, 58, ""))),
        ("gone-1", "Meera", 14, ((2, 80, "Vathapi pallavi"), (9, 47, ""), (36, 55, ""))),
        ("gone-2", "Arjun", 9, ((3, 28, ""), (10, 9, ""))),
    ]
    rows = [
        f"('{key}','TEACHER','{name}',{now - days * 86400000 - minutes * 60000 - 12000},{now - days * 86400000},0,{sa},'{note}')"
        for key, name, sa, past in made_up for days, minutes, note in past
    ]
    sql = "INSERT INTO classes (person, role, name, started, ended, my_sa, other_sa, note) VALUES " + ",".join(rows)
    print(await run(shell, f'sqlite3 /data/data/{APP}/databases/history.db "{sql}"'))
    await open_app()
    await run(tap, "Classes")
    check("lists students, also ones who were removed", await run(find, "Rohan", 10) and await run(find, "Meera", 5) and await run(find, "Arjun", 5))
    await run(photo, "20-by-student")
    await run(tap, "Meera")
    seen = [t for t, *_ in await run(nodes)]
    check("a student's classes are rounded to half hours", "1 hr 30 min" in seen and seen.count("1 hr") == 2, seen)
    await run(photo, "21-one-student")
    await run(tap, r"Share \w+ 20\d\d")
    check("a month can be shared", await run(find, r"Meera's music classes, \w+ 20\d\d.*Total: \d class.*", 15))
    await run(shell, "input keyevent KEYCODE_BACK")
    await run(tap, "Back")
    await run(tap, "All classes")
    await asyncio.sleep(1)
    seen = [t for t, *_ in await run(nodes)]
    order = [t.split(", ")[1] for t in seen if re.fullmatch(CLOCK + r", \w+", t)]
    check("the other side lists every class, newest first", order[:5] == ["Rohan", "Rohan", "Meera", "Arjun", "Rohan"], order)
    await run(photo, "22-by-date")
    row = (await run(tap, CLOCK + ", Meera"))[0]
    check("details are exact", await run(find, "1 hr 20 min 12 sec", 10) and await run(find, "Vathapi pallavi", 5))
    await run(photo, "23-details")
    await run(tap, "Change note")
    await run(tap, "Vathapi pallavi")
    await run(shell, "input keyevent KEYCODE_MOVE_END; input text '%sin%stwo%sspeeds'; input keyevent 111")
    await run(tap, "Save")
    check("a note can be changed later", await run(find, "Vathapi pallavi in two speeds", 10))
    await run(tap, "Delete this class")
    await run(tap, "Delete")
    await asyncio.sleep(1)
    left = [t for t, *_ in await run(nodes)]
    check("a class can be deleted", len(left) > 10 and row not in left, row)
    await run(shell, "input keyevent KEYCODE_BACK")
    check("back returns to the Home tab", await run(find, "Your students", 10))


async def try_the_shift():
    await run(tap, "Hear your voice shifted", 25, True)
    await run(find, "Record")
    listening = asyncio.create_task(run(hear_speaker, 24))
    await run(tap, "Record")
    with Microphone(G3):  # the emulator only takes sound once something is recording
        await asyncio.sleep(7)
    sound = await listening
    second = [pitch(sound[i : i + RATE]) for i in range(0, len(sound) - RATE, RATE)]
    sung = [i for i, p in enumerate(second) if near(p, G3)]
    moved = [i for i, p in enumerate(second) if near(p, G3 * 2 ** (7 / 12))]
    heard = [p and round(p) for p in second]
    check("the voice test plays it as sung, then shifted", sung and moved and max(sung) < min(moved), f"heard {heard}")
    await run(photo, "17-voice-test")
    check("and is ready to go again", await run(find, "Record", 25))
    await run(shell, "input keyevent KEYCODE_BACK")


async def nothing_given_away():
    told = json.dumps(TokenServer.asked)
    names = [w for w in ("Ananya", "Lakshmi", "Rohan", "participant_name") if w in told]
    check("the token server was never given a name", TokenServer.asked and not names, names or f"{len(TokenServer.asked)} requests")
    ids = {ask["room_name"]: ask["participant_identity"] for ask in TokenServer.asked if ask["room_name"] != "setup-check"}
    check("the phone has a different ID in each class", len(ids) > 1 and len(set(ids.values())) == len(ids), f"{len(ids)} classes")
    log = subprocess.run(["docker", "logs", "livekit"], capture_output=True, text=True)
    everything = told + log.stdout + log.stderr
    check("the server never saw the key", len(log.stdout + log.stderr) > 1000 and KEY not in everything)
    check("or the student's name", "Ananya" not in everything)


async def main():
    threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8080), TokenServer).serve_forever, daemon=True).start()
    print(adb("install", "-r", "-g", "app/build/outputs/apk/check/app-check.apk"))
    adb("logcat", "-c")
    shell("settings put global hide_error_dialogs 1")  # a slow launcher must not cover the app
    shell("svc wifi disable")  # the emulator's make-believe Wi-Fi drops calls that its mobile data carries fine
    time.sleep(5)
    global pb, phone
    pb, phone = emulator()
    teacher = Caller("Lakshmi", "TEACHER", 0)
    await teacher.join()
    parts = [(p, (teacher,)) for p in (student_class, eavesdropper, uninvited, in_the_background, joining_again)]
    for part, people in parts + [(p, ()) for p in (both_apps, teacher_side, a_busy_teacher, try_the_shift, nothing_given_away)]:
        print(f"---- {part.__name__}", flush=True)
        try:
            await part(*people)
        except Exception as e:  # keep going, so that one run shows as much as possible
            traceback.print_exc()
            check(part.__name__ + " finished", False, e)
            photo(f"stuck-{len(results)}")
            shell("cmd statusbar collapse")
            await open_app()
    log = adb("logcat", "-d", "-v", "time")
    (OUT / "logcat.txt").write_text(log)
    crashes = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or f"ANR in {APP}" in l]
    check("no crashes", not crashes, crashes[:3] or "")
    failed = [r for r in results if not r[1]]
    (OUT / "results.txt").write_text("\n".join(f"{'PASS' if ok else 'FAIL'}  {name}  {detail}" for name, ok, detail in results))
    print(f"{len(results) - len(failed)} passed, {len(failed)} failed", flush=True)
    sys.stdout.flush()
    os._exit(1 if failed else 0)


if __name__ == "__main__":
    asyncio.run(main())
