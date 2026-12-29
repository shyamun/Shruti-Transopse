# Shruti Call

One-to-one online music classes where the teacher and the student each stay in their own shruti.
The student hears the teacher moved to the student's Sa, and the teacher hears the student moved to
the teacher's Sa. Android only for now.

## Set up once

1. **Class server.** Classes run through a server, and there are two free ways to have one:
   - **LiveKit Cloud** takes two minutes and is enough for about 40 hours of class a month. In
     [LiveKit Cloud](https://cloud.livekit.io), make a free project with Agent observability switched
     off, since the app has no agents. Open its Settings, turn on **Development token server** and
     copy the token server ID. Then switch on the page that class links open: in this repo's Settings,
     open Pages, pick "Deploy from a branch", then `main` and `/docs`.
   - **Your own server** takes about half an hour and has no limit. Everyone signs in to it with
     Google, once. [Follow the guide.](server/README.md)
2. **Install.** On an Android phone, download `shruti-call.apk` from the
   [test build](https://github.com/shyamun/Shruti-Transopse/releases/tag/test-build) and open it.
3. **First class.** On the teacher's phone choose "I teach", set the Sa and connect the class server.
   Then add a student and send them their link. Tap Start next to their name when it's time.

A student has nothing to set up. They tap the link their teacher sent, and get the app if they don't
have it yet. The first time, the app asks for their name and Sa. After that, tapping the link is all it
takes: it joins the class straight away, with the microphone on.

In the class, the button next to Mic and Camera switches between the transposed voice and the original.
Each side chooses for itself. While someone listens to the original, a yellow warning says so, and the
next class starts transposed again.

You can check how a voice sounds shifted without any of this: tap your picture at the top of the home
screen, then "Hear your voice shifted".

## Privacy

- **Nobody in between can listen.** Sound, video and the app's own messages are encrypted on one phone
  and only opened on the other. The key is in the class link, after the `#`, so it reaches neither
  the class server nor GitHub.
- **LiveKit is not told who anyone is.** Each phone joins with a random-looking ID that is different in
  every class. Names go inside the encrypted messages. LiveKit still sees the IP address and phone
  model of each side, and when a class happened.
- **Your own server knows who signs in.** It gets everyone's name and address from Google. It keeps the
  addresses of teachers, and of students only a mark that can't be turned back into an address.
- **The link is the key to the room.** Anyone who has it can join, so each student gets their own and
  should not forward it. If one gets out, tap that student and pick "Make a new link".
- **Two people only.** A second student who opens the same link is turned away, and the teacher sees
  the name they gave. Your own server doesn't let a third person in at all. On LiveKit Cloud it relies
  on them using this app, so it stops mistakes, not a determined attacker who already has the link.
- **No sound or video is recorded.** The app remembers when each class was, both shrutis and the
  teacher's note, and that stays on the two phones. It cannot stop the other person from recording
  their own screen.

## How it works

The [engineering guide](docs/shruti-call-engineering-guide.pdf) explains all of it from the ground up. In short:

All the shifting happens on the student's phone, in both directions. Everything on the network is in
the teacher's Sa, so the teacher's phone has nothing to do.

| File | What it does |
| --- | --- |
| `audio/VoiceShifter.java` | The pitch shifter. Finds each vocal cycle and lays the cycles closer together or further apart. |
| `audio/ShiftProcessor.kt` | Plugs the shifter into LiveKit, which hands over 10 ms of sound at a time. |
| `call/CallManager.kt` | The call: joining, who is there, microphone, camera and how much to shift. |
| `call/EntryPass.kt` | Gets this phone a pass to a class, from LiveKit Cloud or a class server. |
| `call/ClassServer.kt` | Everything the app asks a class server. |
| `call/CallService.kt` | Keeps the call alive in the background, with a notification to control it. |
| `widget/ShiftWidget.kt` | The home screen switch. |
| `data/Shruti.kt` | Where each Sa sits, and the gap between two of them. |
| `data/ClassLink.kt` | Makes and reads class links. |
| `data/Accounts.kt` | Where this phone is signed in. |
| `data/History.kt` | Past classes, saved on the phone. |
| `data/ClassRecord.kt` | One past class, and how its times, totals and messages read. |
| `ui/` | The screens, in Google's Material 3 style. `ShiftWave.kt` draws the shift as a wave, and `SignInScreen.kt` signs in with Google. |
| `server/` | A class server of your own. [Its guide](server/README.md) says how it works. |
| `docs/index.html` | The page a class link opens, which opens the app. The same as `server/passes/join.html`. |

The two phones send each other small encrypted messages on the `shruti` topic: `hello` (my name, role
and Sa), `shift` (how far apart the student's phone puts the two voices), `original` (whether the
teacher listens to the original) and `note` (what the teacher wrote about the class). Messages that are
not encrypted with the class key are ignored.

Each phone writes a class into its own history while both people are in it. A class that drops and
comes back within 15 minutes stays one class. Lists round the length to half hours, and the details of
a class give it to the second.

The shift is one fixed ratio. Nothing is snapped to a note, so gamakas survive and wrong notes stay
wrong. It adds about 28 ms.

## Building

GitHub builds a new APK on every push to `main` and puts it in the test build release. To build it
yourself, open the folder in Android Studio, or run `./gradlew testReleaseUnitTest assembleRelease`.

The build also packs the class server for the button in its guide. To give the app a class server from the
start, write its address after `classServer=` in `gradle.properties`.

"Check the app and the server" uses the whole app on emulators in real calls, sings to it and checks what
both sides hear: with LiveKit Cloud's kind of server, with one of its own, and in many classes in a row
whose network comes and goes. It also sets up class servers from nothing. It is slow, so run it when a
change touches any of that: open Actions, pick it and press Run workflow. The scripts are in `ci/`.

## Before this goes beyond testing

- **LiveKit Cloud's token server.** It gives an entry pass to anyone who asks. They can't hear a class
  without its link, but someone who does have the link could slip in without showing up, and anyone could
  use your LiveKit minutes. Teach real students on a server of your own, which checks who they are.
- **LiveKit Cloud's minutes.** The free plan covers 5,000 participant-minutes a month, about 40 hours of
  class. The app leaves an empty class after 10 minutes to save them.
- **Signing key.** `app/test-signing.jks` is public so that test builds install over each other. Make a
  private key for Play Store and never commit it. Google Cloud and `server/passes/passes.py` know the app
  by this key, so tell them about the new one.

## Credits

[LiveKit](https://github.com/livekit) (Apache 2.0), [Caddy](https://caddyserver.com) (Apache 2.0),
[Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0) and
[Google Sans Flex](https://github.com/googlefonts/googlesans-flex) (Open Font License 1.1). This app is
not made by or connected with Google.
