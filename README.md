# Shruti Call

One-to-one online music classes where the teacher and the student each stay in their own shruti.
The student hears the teacher moved to the student's Sa, and the teacher hears the student moved to
the teacher's Sa. Android only for now.

## Set up once

1. **LiveKit.** In [LiveKit Cloud](https://cloud.livekit.io), make a free project with Agent
   observability switched off, since the app has no agents. Open its Settings, turn on
   **Development token server** and copy the token server ID.
2. **Class link page.** In this repo's Settings, open Pages, pick "Deploy from a branch", then
   `main` and `/docs`.
3. **Install.** On an Android phone, download `shruti-call.apk` from the
   [test build](https://github.com/shyamun/Shruti-Transopse/releases/tag/test-build) and open it.
4. **First class.** On the teacher's phone choose "I teach", set the Sa, paste the token server ID,
   then add a student and send them their link. Tap Start next to their name when it's time. On the
   student's phone, open the link, set the Sa and tap Join class.

You can check how a voice sounds shifted without any of this: tap your picture at the top of the home
screen, then "Hear your voice shifted".

## Privacy

- **Nobody in between can listen.** Sound, video and the app's own messages are encrypted on one phone
  and only opened on the other. The key is in the class link, after the `#`, so it reaches neither
  LiveKit nor GitHub.
- **LiveKit is not told who anyone is.** Each phone joins with a random-looking ID that is different in
  every class. Names go inside the encrypted messages. LiveKit still sees the IP address and phone
  model of each side, and when a class happened.
- **The link is the key to the room.** Anyone who has it can join, so each student gets their own and
  should not forward it. If one gets out, tap that student and pick "Make a new link".
- **Two people only.** A second student who opens the same link is turned away, and the teacher sees
  the name they gave. That relies on them using this app, so it stops mistakes, not a determined
  attacker who already has the link.
- **No sound or video is recorded.** The app remembers when each class was, both shrutis and the
  teacher's note, and that stays on the two phones. It cannot stop the other person from recording
  their own screen.

## How it works

All the shifting happens on the student's phone, in both directions. Everything on the network is in
the teacher's Sa, so the teacher's phone has nothing to do.

| File | What it does |
| --- | --- |
| `audio/VoiceShifter.java` | The pitch shifter. Finds each vocal cycle and lays the cycles closer together or further apart. |
| `audio/ShiftProcessor.kt` | Plugs the shifter into LiveKit, which hands over 10 ms of sound at a time. |
| `call/CallManager.kt` | The call: joining, who is there, microphone, camera and how much to shift. |
| `call/EntryPass.kt` | Asks LiveKit to let this phone into a class. |
| `call/CallService.kt` | Keeps the call alive in the background, with a notification to control it. |
| `widget/ShiftWidget.kt` | The home screen switch. |
| `data/Shruti.kt` | Where each Sa sits, and the gap between two of them. |
| `data/ClassLink.kt` | Makes and reads class links. |
| `data/History.kt` | Past classes, saved on the phone. |
| `data/ClassRecord.kt` | One past class, and how its times, totals and messages read. |
| `ui/` | The screens, in Google's Material 3 style. `ShiftWave.kt` draws the shift as a wave. |
| `docs/index.html` | The page a class link opens. |

The two phones send each other small encrypted messages on the `shruti` topic: `hello` (my name, role
and Sa), `shift` (how far the student's phone is shifting), `original` (the teacher wants the real
voice) and `note` (what the teacher wrote about the class). Messages that are not encrypted with the
class key are ignored.

Each phone writes a class into its own history while both people are in it. A class that drops and
comes back within 15 minutes stays one class. Lists round the length to half hours, and the details of
a class give it to the second.

The shift is one fixed ratio. Nothing is snapped to a note, so gamakas survive and wrong notes stay
wrong. It adds about 28 ms.

## Building

GitHub builds a new APK on every push to `main` and puts it in the test build release. To build it
yourself, open the folder in Android Studio, or run `./gradlew testReleaseUnitTest assembleRelease`.

`ci/check_app.py` uses the whole app on an emulator in a real call, sings to it and checks what both
sides hear. It is slow, so run it when a change touches the call: open Actions, pick "Check on an
emulator" and press Run workflow.

## Before this goes beyond testing

- **Token server.** The development token server gives an entry pass to anyone who asks. They can't
  hear a class without its link, but someone who does have the link could slip in without showing up,
  and anyone could use your LiveKit minutes. Replace it with your own before teaching real students.
- **Minutes.** The free plan covers 5,000 participant-minutes a month, about 40 one-hour classes.
  The app leaves an empty class after 10 minutes to save them.
- **Signing key.** `app/test-signing.jks` is public so that test builds install over each other. Make
  a private key for Play Store and never commit it.

## Credits

[LiveKit Android SDK](https://github.com/livekit/client-sdk-android) (Apache 2.0),
[Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0) and
[Google Sans Flex](https://github.com/googlefonts/googlesans-flex) (Open Font License 1.1). This app is
not made by or connected with Google.
