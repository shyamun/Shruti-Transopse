# Your own class server

LiveKit Cloud's free plan is enough for about 40 hours of class a month. A server of your own has no such limit,
and on Oracle Cloud's free plan it costs nothing either. Setting it up takes about half an hour, once.

After that, people sign in to the app with Google one time. The app keeps the sign-in, so from then on a class
opens with one tap.

You need a Google account, a bank card, and an authenticator app on your phone, such as Google Authenticator. Oracle
uses the card to check who you are, and says it won't charge it unless you upgrade your account yourself. It refuses
prepaid cards.

Everything happens on web pages, without typing a single command. That's easiest on a computer. On a phone, use Chrome,
switch on **Desktop site** in its menu and hold the phone sideways. If a page won't work there, do that step on a
computer.

## 1. Tell Google about the app

1. [Make a project](https://console.cloud.google.com/projectcreate) in Google Cloud. Call it Shruti Call.
2. Open the [Google Auth Platform](https://console.developers.google.com/auth/overview), check that your new
   project is chosen at the top of the page, and press **Get started**. The app name is Shruti Call. For the
   audience choose **External**. Don't choose Personal: that lets in only you, and can't be changed later.
3. Open [Clients](https://console.developers.google.com/auth/clients), press **Create client** and choose
   **Android**. Fill in these two, then press **Create**:

   | Field | Value |
   | --- | --- |
   | Package name | `app.shruticall` |
   | SHA-1 certificate fingerprint | `10:50:25:BC:F6:48:08:E8:06:3A:5A:28:A1:00:25:DE:E3:19:57:77` |

4. Press **Create client** again and choose **Web application**. Give it any name, leave the rest empty, and press
   **Create**. Copy the **client ID**. It looks like `123-abc.apps.googleusercontent.com`. You don't need the
   client secret.

You can skip "Publish app" and Google's verification. Google doesn't ask for them when an app only wants to know
someone's name and email address.

## 2. Make the server

1. [Sign up for Oracle Cloud](https://www.oracle.com/cloud/free/). As your home region, pick the one nearest to you
   and your students. You can't change it later, and only that region has free servers.
2. Press this button and sign in:

   [![Deploy to Oracle Cloud](https://oci-resourcemanager-plugin.plugins.oci.oraclecloud.com/latest/deploy-to-oracle-cloud.svg)](https://cloud.oracle.com/resourcemanager/stacks/create?zipUrl=https://github.com/shyamun/Shruti-Transopse/releases/download/test-build/oracle-server.zip)

   The first time, Oracle wants a second step besides your password. Press **Enable Secure Verification**, choose
   **Mobile App**, and tick the box for offline mode or another authenticator app. Then scan the code with your
   authenticator app. If the code is on the same phone, choose to enter the key by hand, and copy it into the app.

3. Accept Oracle's terms and press **Next**. Paste the client ID from Google, type the Google address you sign in to
   the app with, and press **Next**.
4. Leave **Run apply** on and press **Create**.
5. When the job has succeeded, open the stack's **Application information** tab. It shows your server's address, such
   as `140-238-1-2.sslip.io`. Wait about five minutes, then open the page there. It says "Your class server is
   running".

If the job fails with "Out of host capacity", Oracle has no free server of that kind left right now. Open the stack,
choose **Edit**, pick the other type of server or another data centre, and run Apply again. If neither works, try
again a few hours later.

## 3. Use it in the app

Tap your picture, then **Change your details**, and choose **I teach**. When the app asks for your class server, type
the address. If you already teach with LiveKit Cloud, tap your picture and then **Class server** instead. Your class
links change with the server, so send them to your students again.

You run the server, so you decide who teaches on it: tap your picture, then **Teachers on your server**. Students
don't need adding, and have nothing to set up. They tap their class link and sign in with Google.

**Better still, build the address into the app.** Write it after `classServer=` in
[`gradle.properties`](../gradle.properties) on `main`. In the next build, signing in with Google is the first thing
on a new phone, teachers have no address to type, and class links open the app without a detour through the browser.
If you already teach with LiveKit Cloud, you still switch once as above, but the address is filled in for you.

## If something doesn't work

| What you see | What to do |
| --- | --- |
| "Google doesn't know this app yet" | The Android client in Google Cloud is missing or has a typing mistake, or it's in another project than the web client. Correct it, wait five minutes and try again. It also happens if the client ID on your server isn't the one of the **web** client. |
| "You can't teach on this server yet" | You signed in with another address than the one in the form. Use that one, or let the owner add you. |
| "This class isn't open" | The teacher hasn't started the app since the server was made, or has made a new link. |
| The server's page doesn't open after ten minutes | Run the stack's Destroy job, then Apply. It gets a new address. |
| It stopped after a quiet week | Oracle may switch off free servers that do almost nothing for seven days, above all the Intel type. In Oracle's menu, open Compute, then Instances, and start it again. |

## Good to know

- **It can't listen.** Sound, video and messages are locked with the key in the class link, and that key never
  reaches the server. The server does see when a class happens, and the internet address and model of both phones.
  Someone who got into your server could change the page that class links open so that it gives the keys away, so
  look after your Oracle account.
- **What it keeps.** The Google addresses of the teachers you add, because you have to see who they are, and which
  classes are theirs. Of everyone else it keeps a mark that can't be turned back into an address. "Delete account" in
  the app removes a person from all of this. Its log notes when phones joined, their model and most of their internet
  address, and drops the oldest notes by itself.
- **Who else learns your address.** Let's Encrypt and ZeroSSL, which make the server's security certificates, get the
  Google address from the form.
- **Changing the form makes a new server.** It keeps its address, so class links still work, but everyone signs in
  again and you add your teachers again.
- **Updating.** Download [`oracle-server.zip`](https://github.com/shyamun/Shruti-Transopse/releases/download/test-build/oracle-server.zip),
  choose **Edit** on the stack, put it in place of the old one and run Apply. This makes a new server too.
- **Removing it.** Choose **Destroy** on the stack.
- **The name.** [sslip.io](https://sslip.io) is a free service that turns an internet address into a name. If it
  ever stops, your server can't be found until you give it a name of your own, as shown below.

## On any other server

Everything runs on a small Ubuntu 24.04 server with a public address, 1 GB of memory and these ports open: TCP 80, 443
and 7881, UDP 443 and 7882. Copy this folder to it and run:

```bash
sudo ./setup.sh 123-abc.apps.googleusercontent.com you@gmail.com
```

To use a name of your own, first point it and `turn.` in front of it to the server, for example `class.example.org`
and `turn.class.example.org`. Then add it at the end:

```bash
sudo ./setup.sh 123-abc.apps.googleusercontent.com you@gmail.com class.example.org
```

Running the script again is safe. It keeps the sign-ins and the server's secrets.

## How it works

```mermaid
flowchart LR
  phone["Phone"] -- "TCP 443" --> caddy["Caddy<br>certificates, front door"]
  caddy -- "sign-in, class passes, /join" --> passes["passes.py"]
  caddy -- "joining a call" --> livekit["LiveKit"]
  caddy -- "calls that can only use TCP 443" --> livekit
  phone -- "sound and video, UDP 7882, TCP 7881 or UDP 443" --> livekit
  passes -- "checks Google's signature" --> google["Google's public keys"]
  passes -- "who is in a class" --> livekit
```

| File | What it does |
| --- | --- |
| `setup.sh` | Turns a fresh Ubuntu server into a class server: ports, Docker, settings, start. |
| `compose.yaml` | The three programs and their settings. |
| `Caddyfile`, `certificates.caddy` | The front door on port 443, and where its certificates come from. |
| `passes/passes.py` | Checks who signs in with Google and hands out passes to classes. |
| `passes/join.html` | The page that a class link opens, which opens the app. |
| `oracle.tf`, `schema.yaml` | Make the server on Oracle Cloud, and the form that asks for the two values. |

### What the app asks the server

Everything is JSON over HTTPS. After signing in, the app sends its session as `Authorization: Bearer …`. If the
server says no, the answer is `{"error": "…"}` with one of the reasons on the right.

| Request | Who | What it does | Reasons to say no |
| --- | --- | --- | --- |
| `GET /` | anyone | A page that shows the server's address | |
| `GET /join` | anyone | The page that a class link opens | |
| `GET /.well-known/assetlinks.json` | Android | Lets a class link open the app without the browser, if the address is built into the app | |
| `GET /about` | anyone | Gives the client ID that a sign-in has to be made for | |
| `POST /signin` | anyone | Swaps a fresh Google sign-in for a session that lasts until it hasn't been used for 180 days | `not_google`, `google_unreachable` |
| `POST /signout` | signed in | Ends this session | |
| `POST /forget` | signed in | Deletes everything about this account and closes its classes | |
| `POST /pass` | signed in | Gives a pass to one class, good for ten minutes | `not_opened`, `full`, `livekit_down` |
| `POST /open` | teachers | Opens classes, so that students can join them | `not_a_teacher` |
| `POST /close` | teachers | Closes a class for good and ends it if it's on | |
| `GET /teachers`, `POST /teachers`, `POST /teachers/remove` | the owner | Lists, adds and removes teachers | `not_the_owner`, `not_an_address` |

Two reasons can come from anywhere: `signed_out` when the session is unknown or too old, and `bad_request` when the
request makes no sense.

### Checks

`python -m unittest` in `passes/` tests the program on its own. "Check the app and the server" under Actions sets up
whole servers from nothing, in a virtual machine the way Oracle does it and on an Arm computer, and uses the app with
one.
