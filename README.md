# Shruti Call

One-to-one online music classes where the teacher and the student each stay in their own shruti.
The student hears the teacher moved to the student's Sa, and the teacher hears the student moved to
the teacher's Sa. Android only for now.

## Set up once

1. **LiveKit.** In [LiveKit Cloud](https://cloud.livekit.io), make a free project. Open its
   Settings, turn on **Development token server** and copy the token server ID.
2. **Class link page.** In this repo's Settings, open Pages, pick "Deploy from a branch", then
   `main` and `/docs`.
3. **Install.** On an Android phone, download `shruti-call.apk` from the
   [test build](https://github.com/shyamun/Shruti-Transopse/releases/tag/test-build) and open it.
4. **First class.** On the teacher's phone choose "I teach", set the Sa, paste the token server ID,
   add a student and share their link. On the student's phone, open the link and set the Sa.

You can check how a voice sounds shifted without any of this: use "Hear your voice shifted" on the
home screen.

## How it works

All the shifting happens on the student's phone, in both directions. Everything on the network is in
the teacher's Sa, so the teacher's phone has nothing to do.

| File | What it does |
| --- | --- |
| `audio/VoiceShifter.java` | The pitch shifter. Finds each vocal cycle and lays the cycles closer together or further apart. |
| `audio/ShiftProcessor.kt` | Plugs the shifter into LiveKit, which hands over 10 ms of sound at a time. |
| `call/CallManager.kt` | The call: joining, who is there, microphone, camera and how much to shift. |
| `call/CallService.kt` | Keeps the call alive in the background, with a notification to control it. |
| `widget/ShiftWidget.kt` | The home screen switch. |
| `data/Shruti.kt` | Where each Sa sits, and the gap between two of them. |
| `data/ClassLink.kt` | Makes and reads class links. |
| `ui/` | The screens. |
| `docs/index.html` | The page a class link opens. |

The two phones send each other small messages on the `shruti` topic: `hello` (my Sa), `shift` (how
far the student's phone is shifting) and `original` (the teacher wants the real voice).

The shift is one fixed ratio. Nothing is snapped to a note, so gamakas survive and wrong notes stay
wrong. It adds about 28 ms.

## Building

GitHub builds a new APK on every push to `main` and puts it in the test build release. To build it
yourself, open the folder in Android Studio, or run `./gradlew testReleaseUnitTest assembleRelease`.

`ci/check_app.py` uses the whole app on an emulator in a real call, sings to it and checks what both
sides hear. It is slow, so run it when a change touches the call: open Actions, pick "Check on an
emulator" and press Run workflow.

## Before this goes beyond testing

- **Token server.** The development token server lets anyone with a class link use your LiveKit
  minutes. Replace it with your own before sharing the app widely.
- **Minutes.** The free plan covers 5,000 participant-minutes a month, about 40 one-hour classes.
  The app leaves an empty class after 10 minutes to save them.
- **Signing key.** `app/test-signing.jks` is public so that test builds install over each other. Make
  a private key for Play Store and never commit it.

## Credits

[LiveKit Android SDK](https://github.com/livekit/client-sdk-android) (Apache 2.0) and
[Material Icons](https://github.com/google/material-design-icons) (Apache 2.0).
