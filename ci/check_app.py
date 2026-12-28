"""Uses the real app on an emulator, in a real LiveKit call, and checks what both people hear.

This script plays the teacher (Sa on C). The app is the student (Sa on G). It sings into the
emulator's microphone and listens to its speaker over the emulator's gRPC port. Results land in
check-results/. The workflow in .github/workflows/check.yml sets it up.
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

RATE = 48000
C3, G3 = 130.81, 196.0
ROOM = "chk-room-one"
APP = "app.shruticall"
HOST = subprocess.check_output(["hostname", "-I"], text=True).split()[0]
OUT = Path("check-results")
OUT.mkdir(exist_ok=True)
results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), str(detail)))
    print(("PASS  " if ok else "FAIL  ") + name + (f"  ({detail})" if detail != "" else ""), flush=True)


# ---- a stand-in for LiveKit's development token server ----

def token(identity, name, room):
    return (
        api.AccessToken("devkey", "secret").with_identity(identity).with_name(name)
        .with_grants(api.VideoGrants(room_join=True, room=room)).to_jwt()
    )


class TokenServer(BaseHTTPRequestHandler):
    def do_POST(self):
        ask = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        body = json.dumps({
            "server_url": f"ws://{HOST}:7880",
            "participant_token": token(ask["participant_identity"], ask["participant_name"], ask["room_name"]),
        }).encode()
        self.send_response(200)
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
    lag = next(i for i in range(lo, hi) if ac[i] > 0.85 * top and ac[i] >= ac[i - 1] and ac[i] >= ac[i + 1])
    a, b, c = ac[lag - 1 : lag + 2]
    return RATE / (lag + 0.5 * (a - c) / (a - 2 * b + c))


def near(got, want):
    return got is not None and abs(1200 * np.log2(got / want)) < 25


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
        for text, x, y, n in nodes():
            if re.fullmatch(pattern, text, re.S):
                return text, x, y, n
        if scroll:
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


def tap_switch():
    for _, x, y, n in nodes():
        if n.get("checkable") == "true" and n.get("clickable") == "true":
            shell(f"input tap {x} {y}")
            time.sleep(0.8)
            return
    raise AssertionError("No switch on screen")


def type_into(label, text):
    tap(label)
    shell(f"input text '{text}'")
    shell("input keyevent 111")  # puts the keyboard away
    time.sleep(0.8)


# ---- the teacher ----

class Teacher:
    def __init__(self):
        self.room = rtc.Room()
        self.messages = []
        self.heard = np.zeros(0, np.float32)
        self.singing = False
        self.room.on("data_received", self._message)
        self.room.on("track_subscribed", self._listen)

    async def join(self):
        await self.room.connect(f"ws://127.0.0.1:7880", token("teacher", "Lakshmi", ROOM))
        source = rtc.AudioSource(RATE, 1)
        track = rtc.LocalAudioTrack.create_audio_track("voice", source)
        await self.room.local_participant.publish_track(track, rtc.TrackPublishOptions(source=rtc.TrackSource.SOURCE_MICROPHONE, dtx=False))
        self.job = asyncio.create_task(self._sing(source))

    async def _sing(self, source):
        note = (voice(C3, 100 / C3 * 100) * 32767).astype(np.int16)
        at, n = 0, RATE // 100
        while True:
            block = note[at : at + n] if self.singing else np.zeros(n, np.int16)
            at = (at + n) % (len(note) - n)
            await source.capture_frame(rtc.AudioFrame(block.tobytes(), RATE, 1, n))

    def _listen(self, track, *_):
        if track.kind == rtc.TrackKind.KIND_AUDIO:
            asyncio.create_task(self._record(track))

    async def _record(self, track):
        async for event in rtc.AudioStream(track, sample_rate=RATE, num_channels=1):
            frame = np.frombuffer(event.frame.data, dtype=np.int16).astype(np.float32) / 32768
            self.heard = np.concatenate([self.heard[-4 * RATE :], frame])

    def _message(self, packet):
        if packet.topic == "shruti":
            self.messages.append(json.loads(packet.data))
            print("      app says", self.messages[-1], flush=True)

    async def say(self, **message):
        await self.room.local_participant.publish_data(json.dumps(message), topic="shruti")

    def student_here(self):
        return any(True for _ in self.room.remote_participants.values())

    async def hears(self):
        self.heard = np.zeros(0, np.float32)
        await asyncio.sleep(4)
        return pitch(self.heard)

    async def told(self, seconds=8, **want):
        end = time.time() + seconds
        while time.time() < end:
            if any(all(m.get(k) == v for k, v in want.items()) for m in self.messages):
                return True
            await asyncio.sleep(0.2)
        return False


run = asyncio.to_thread


async def student_class(teacher):
    link = f"shruticall://join?c={ROOM}&s=test-server&t=Lakshmi&sa=0"
    await run(shell, f"am start -W -a android.intent.action.VIEW -d '{link}' {APP}")
    check("first launch asks for your shruti", await run(find, "Set your shruti"))
    await run(photo, "1-first-launch")
    await run(type_into, "Your name", "Ananya")
    await run(tap, "G, 5 kattai")
    await run(tap, "Higher voice", 25, True)
    await run(photo, "2-shruti")
    await run(tap, "Save", 25, True)
    check("the link offers the teacher's class", await run(find, "Lakshmi's class"))
    await run(photo, "3-student-home")
    for attempt in range(1, 4):  # the emulator's network sometimes needs another go
        await run(tap, "Join class")
        if await teacher.told(type="hello", sa=19, seconds=30):
            break
        await run(photo, f"no-connection-{attempt}")
        await run(tap, "Leave", 3)
        await asyncio.sleep(3)
    check("joins and tells the teacher the student's Sa", teacher.messages, f"attempt {attempt}")
    check("shows the shift", await run(find, r"\+7"))
    await teacher.say(type="hello", sa=0)
    check("tells the teacher how far it shifts", await teacher.told(type="shift", semitones=7))
    await run(photo, "4-in-class")

    teacher.singing = True
    await asyncio.sleep(2)
    got = pitch(await run(hear_speaker))
    check("student hears the teacher's C as G", near(got, G3), f"wanted {G3} Hz, heard {got and round(got, 1)}")
    teacher.singing = False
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
    await run(tap, "Use the lower octave .*")
    check("the octave button gives the smaller shift", await teacher.told(type="shift", semitones=-5))
    await run(tap, "Use the higher octave .*")

    await run(tap, "Camera on")
    await asyncio.sleep(4)
    await run(photo, "6-camera")

    await run(shell, "input keyevent KEYCODE_HOME")
    await asyncio.sleep(8)
    with Microphone(G3):
        await asyncio.sleep(2)
        got = await teacher.hears()
        check("the class carries on in the background", teacher.student_here() and near(got, C3), f"heard {got and round(got, 1)}")
    await run(shell, "cmd statusbar expand-notifications")
    await asyncio.sleep(2)
    await run(photo, "7-notification")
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

    await run(shell, f"am start -W -n {APP}/.MainActivity")
    check("coming back shows the call again", await run(find, r"\+7"))
    await run(tap, "Leave")
    check("leaving goes home", await run(find, "Lakshmi's class"))
    await asyncio.sleep(3)
    check("the teacher sees the student leave", not teacher.student_here())
    check("nothing keeps running", "CallService" not in await run(shell, f"dumpsys activity services {APP}"))


async def teacher_side():
    await run(tap, "Change")
    await run(tap, "I teach")
    await run(tap, "C, 1 kattai", 25, True)
    await run(tap, "Lower voice", 25, True)
    await run(tap, "Save", 25, True)
    check("a new teacher is asked for the class server", await run(find, "Connect your class server"))
    await run(type_into, "Token server ID", "test-server")
    await run(tap, "Save", 25, True)
    await run(tap, "Add a student", 25, True)
    await run(type_into, "Student's name", "Rohan")
    await run(tap, "Add")
    check("the student is listed", await run(find, "Rohan"))
    await run(photo, "8-teacher-home")
    await run(tap, "Start class")
    check("the teacher waits in the class", await run(find, "Waiting for your student", 40))
    check("with the student's name on top", await run(find, "Rohan", 5))
    await run(photo, "9-teacher-waiting")
    await run(tap, "Leave")
    await run(find, "Rohan")


async def try_the_shift():
    await run(find, "Record", 25, True)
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
    await run(photo, "10-voice-test")
    check("and is ready to go again", await run(find, "Record", 25))


async def main():
    threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8080), TokenServer).serve_forever, daemon=True).start()
    print(adb("install", "-r", "-g", "app/build/outputs/apk/check/app-check.apk"))
    adb("logcat", "-c")
    global pb, phone
    pb, phone = emulator()
    teacher = Teacher()
    await teacher.join()
    for part in (lambda: student_class(teacher), teacher_side, try_the_shift):
        try:
            await part()
        except Exception as e:  # keep going, so that one run shows as much as possible
            traceback.print_exc()
            check(getattr(part, "__name__", "student_class") + " finished", False, e)
            photo(f"stuck-{len(results)}")
            shell(f"am start -W -n {APP}/.MainActivity")
    log = adb("logcat", "-d", "-v", "time")
    (OUT / "logcat.txt").write_text(log)
    crashes = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "Fatal signal" in l or f"ANR in {APP}" in l]
    check("no crashes", not crashes, crashes[:3] or "")
    failed = [r for r in results if not r[1]]
    (OUT / "results.txt").write_text("\n".join(f"{'PASS' if ok else 'FAIL'}  {name}  {detail}" for name, ok, detail in results))
    print(f"{len(results) - len(failed)} passed, {len(failed)} failed", flush=True)
    sys.stdout.flush()
    os._exit(1 if failed else 0)


asyncio.run(main())
