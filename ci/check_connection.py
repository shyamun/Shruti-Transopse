"""Joins a class again and again, and takes the network away in the middle of one.

The worst thing this app could do is to look fine while nobody hears the person holding it. LiveKit's library can end
up like that when it is asked for two things within a few milliseconds, and after it has lost its connection. That
is rare enough to miss in a single class, so this goes through a lot of them.
"""
import asyncio
import re
import threading
import time
from http.server import ThreadingHTTPServer

import check_app
from check_app import (
    APP, C3, G3, Caller, Microphone, TokenServer, adb, check, find, go_through, near, open_app, open_link, photo, pitch,
    run, set_up_student, shell, speaker, tap,
)

JOINS = 15


async def is_heard(teacher, seconds=30):
    """How long it takes until the teacher hears the student sing, or None if that never happens."""
    begun = time.time()
    while time.time() - begun < seconds:
        if teacher.app():
            with Microphone(G3):
                if near(pitch(await teacher.listen(seconds=2)), C3):
                    return round(time.time() - begun, 1)
        await asyncio.sleep(0.5)
    return None


async def is_seen(teacher, seconds=30):
    """The same for the student's camera."""
    teacher.seen.clear()
    begun = time.time()
    while time.time() - begun < seconds:
        if len(teacher.seen.get(teacher.app(), [])) > 5:
            return round(time.time() - begun, 1)
        await asyncio.sleep(0.2)
    return None


async def leave():
    if await run(find, "Leave", 5):
        await run(tap, "Leave")
    elif await run(find, "OK", 2):
        await run(tap, "OK")


async def cut_off(seconds, name=None):
    await run(shell, "svc data disable")
    await asyncio.sleep(seconds)
    if name:
        await run(photo, name)
    await run(shell, "svc data enable")


def log_says(words):
    """How many times the app has logged this."""
    return len(re.findall(words, adb("logcat", "-d", "-s", "CallManager:V")))


async def the_first_time(teacher):
    await open_link()
    await set_up_student()
    check("the first class works", await is_heard(teacher))
    await leave()


async def every_time(teacher):
    """From a cold start, when the phone is at its slowest and most likely to trip."""
    took = []
    for i in range(JOINS):
        await run(shell, f"am force-stop {APP}")
        await asyncio.sleep(2)
        await open_link()
        took.append(await is_heard(teacher))
        if took[-1] is None:
            await run(photo, f"30-not-heard-{i}")
        await leave()
    check(f"the student is heard in {JOINS} classes out of {JOINS}", all(took), f"seconds: {took}")


async def with_the_camera(teacher):
    """Pressing the camera button while the call connects, so that sound and picture want to go out at the same time."""
    seen, heard = [], []
    for i in range(5):
        await run(shell, f"am force-stop {APP}")
        await asyncio.sleep(2)
        TokenServer.wait = 6
        await open_link()
        await run(tap, "Turn camera on", 6)
        TokenServer.wait = 0
        seen.append(await is_seen(teacher))
        if seen[-1] is None:
            await run(photo, f"31-not-seen-{i}")
        elif await run(find, "Turn camera off", 5):
            await run(tap, "Turn camera off")  # the test machine can't keep the sound steady while it films
            await asyncio.sleep(1)
        heard.append(await is_heard(teacher))
        await leave()
    check("the camera works when it's pressed early", all(seen), f"seconds: {seen}")
    check("and so does the microphone", all(heard), f"seconds: {heard}")


async def carries_on(teacher, name):
    """Whether both people hear each other again."""
    check(f"{name}, the teacher hears the student", heard := await is_heard(teacher, 60), f"after {heard} s")
    teacher.singing = True
    await asyncio.sleep(1)
    await speaker(G3, f"{name}, the student hears the teacher")
    teacher.singing = False


async def a_short_break(teacher):
    await open_link()
    await is_heard(teacher)
    await run(tap, "Turn camera on")
    check("the camera is on", await is_seen(teacher))
    await cut_off(5)
    check("after five seconds without a network, the picture is back", seen := await is_seen(teacher, 60), f"after {seen} s")
    await run(tap, "Turn camera off")
    await carries_on(teacher, "after a short break")


async def a_long_break(teacher):
    await run(tap, "Turn camera on")
    check("the camera is on again", await is_seen(teacher))
    await cut_off(40, "32-cut-off")
    check("after forty seconds without a network, the picture is back", seen := await is_seen(teacher, 60), f"after {seen} s")
    await run(photo, "32-back")
    await run(tap, "Turn camera off")
    await carries_on(teacher, "after a long break")


async def a_break_while_muted(teacher):
    await run(tap, "Mute")
    await cut_off(40)
    check("the phone comes back with its microphone off", await run(find, r"\d\d:\d\d", 60) and await run(find, "Unmute", 5))
    with Microphone(G3):
        check("and lets nothing through", pitch(await teacher.listen()) is None)
    await run(tap, "Unmute")
    check("until it's switched on again", heard := await is_heard(teacher, 20), f"after {heard} s")


async def no_way_back(teacher):
    await run(shell, "svc data disable")
    begun = time.time()
    said = await run(find, "Couldn't reach the class server.*", 400)
    check("without a network, the app gives up after about five minutes", said and 270 < time.time() - begun < 390, f"{time.time() - begun:.0f} s")
    await run(photo, "33-given-up")
    check("and nothing keeps running", "CallService" not in await run(shell, f"dumpsys activity services {APP}"))
    await run(shell, "svc data enable")
    await asyncio.sleep(5)
    await run(tap, "OK")
    await run(tap, "Join class")
    await carries_on(teacher, "in the next class")
    await leave()


async def how_often(_):
    print("      LiveKit lost its request", log_says("Trying a new call"), "times", flush=True)


async def main():
    threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8080), TokenServer).serve_forever, daemon=True).start()
    check_app.start("app/build/outputs/apk/check/app-check.apk")
    teacher = Caller("Lakshmi", "TEACHER", 0)
    await teacher.join()
    await go_through([(part, (teacher,)) for part in (
        the_first_time, every_time, with_the_camera, a_short_break, a_long_break, a_break_while_muted, no_way_back, how_often,
    )])


if __name__ == "__main__":
    asyncio.run(main())
