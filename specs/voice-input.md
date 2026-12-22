# Voice input

The owner dictates a message instead of typing it. The client records the sound and sends it to the
service; the service turns it into text on its own machine and forgets the sound; the client puts the
text into the message field. The owner reads it and sends it like any other text.

Areas of this file: `VOICE` (what the client does), `SPEECH` (the requests with sound, the recognizer and
installing it).

What the desktop app allows the page is in [The desktop app](desktop-app.md), `APP-12`. The hooks of
the new elements are in [The client page](client-ui.md). Why the sound is recognized here and by
this model is in [ADR-0017](../docs/adr/0017-voice-input.md).

## What this protects against

- **A microphone the owner forgot.** While it is on, the title of the window, the list of chats and a line
  at the message field say so (`VOICE-5`–`VOICE-7`). It goes off by itself when the page can no longer use
  what it hears (`VOICE-9`), and after 5 minutes at most (`VOICE-8`).
- **A microphone turned on by someone else.** The client turns it on only after a press of its button
  (`VOICE-2`). The desktop app allows it only right after a press in its window (`APP-12`).
- **Words the owner did not say.** The recognizer drops pieces it is not sure of (`SPEECH-14`), the inserted
  text is highlighted until the owner changes or sends it (`VOICE-12`), and nothing is sent by itself
  (`VOICE-11`).
- **Sound from anyone but a paired device.** `Origin`, `Host` and the device key are checked before the body
  is read (`SPEECH-4`), so a foreign page in the owner's browser is refused too.
- **A device that keeps the machine busy.** One recording for each device, four in the service, one
  recognized at a time, each with a time limit (`SPEECH-6`, `SPEECH-13`). Revoking a device drops its
  recording (`SPEECH-8`).
- **Another OS user next to the recognizer.** It listens on no port and no socket (`SPEECH-11`).
- **Sound or text left behind.** Neither is written to disk, to a crash report or to the log (`SPEECH-9`,
  `SPEECH-15`).
- **A replaced engine or model.** The program itself holds the SHA-256 of every file it runs or loads, and
  checks it when it installs them and whenever the recognizer starts (`SPEECH-17`, `SPEECH-18`).

Not protected against:

- **Everyone the microphone hears.** The recognizer does not tell voices apart. Speech from a call or a video
  gets into the text; the owner has to read it.
- **Words that are missing or wrong.** A lost "not" can only be noticed by reading.
- **A browser allowed to use the microphone for good.** While the service is not running, a program of
  another OS user can take its port on `127.0.0.1` and serve a page of its own, and the browser would let
  that page listen without asking. The README advises to allow the microphone only for the time being. On
  Linux the desktop app checks who holds the port ([`APP-9`](desktop-app.md)).
- **A script that runs in the page.** It could wait for any press of the owner and show no sign. The policy of
  [`HTTP-3`](conversation.md) and `UI-11` keep foreign scripts out.
- **Swap.** The operating system may write memory with sound to its swap file, which is often not encrypted.
- **Processes of the owner's OS user**, as in [Pairing](pairing.md).

## Scenarios

### S-VOICE-1. Dictating a message

Covers: `VOICE-1`–`VOICE-7`, `VOICE-10`–`VOICE-12`, `VOICE-14`, `VOICE-15`, `SPEECH-1`–`SPEECH-3`.

1. A client is connected and shows a chat. The recognizer is installed. The owner has typed
   `First run the tests.`, and the cursor is after it.
2. The owner presses the microphone button. The browser asks whether the page may use the microphone, and the
   owner allows it.
3. The title of the page begins with a microphone, the row of the chat in the list carries a microphone, and
   the line at the field says that the microphone is on and asks to wait. **Send** is not available. As soon as
   the microphone gives sound, a short signal is heard, and the line shows how long the recording is and
   a graph that moves with the voice.
4. The owner says "then rebase the branch onto main" and presses the button again. All three signs go away; the
   line says that the speech is being recognized.
5. The field holds `First run the tests. Then rebase the branch onto main.` The inserted part is highlighted, the cursor is after
   it, and the line asks to check it. Nothing has been sent.
6. The owner corrects a word: the highlight goes away. The owner presses **Send**.

```
client  → POST /speech
service → 204
client  → PUT /speech/7c1e5a90b3d24f68   (audio, 3.1 s)
service → 200 {"text":"Then rebase the branch onto main."}
```

### S-VOICE-2. Cancelling

Covers: `VOICE-4`, `VOICE-9`, `SPEECH-7`.

1. The owner is recording and presses **Cancel**. The microphone goes off, no sound is sent, and the field is
   as it was.
2. The owner records again and ends the recording. While it is recognized, the owner presses **Cancel**. The
   client sends `DELETE /speech/<id>`. No text appears, also when the service had it ready.

### S-VOICE-3. The microphone goes off by itself

Covers: `VOICE-8`, `VOICE-9`.

1. The owner is recording and switches to another window. The recording goes on, and the title of the client
   still shows the microphone.
2. The service stops. The client shows that the connection is lost; the microphone goes off, the recording is
   deleted, and the line at the field says so. The typed text stays.
3. The service is back. The owner records again and chooses another chat. The recording is deleted.
4. The owner records for 4 minutes and 30 seconds. The client warns that 30 seconds are left. At 5 minutes the
   recording ends as if the owner had ended it, and its text is inserted.

### S-VOICE-4. What can go wrong

Covers: `VOICE-13`, `SPEECH-2`, `SPEECH-5`.

1. The recognizer is not installed. The owner presses the microphone button. The browser does not ask for the
   microphone, and the line at the field says to run `crawdad speech install` on the service machine.
2. The owner installs it and presses again, without restarting the service. The owner refuses the microphone;
   the line says that the browser does not allow it.
3. The owner allows it, says nothing and ends the recording. The line says that no speech was heard.
4. In each case the typed text stays as it was.

### S-VOICE-5. A device is revoked while its recording is recognized

Covers: `SPEECH-8`, `VOICE-9`.

1. A phone has sent a recording of 5 minutes, and it is being recognized.
2. The owner revokes the phone. The service drops the recording and sends no text to it. The phone shows the
   pairing screen.

### S-SPEECH-1. A page that is not Crawdad

Covers: `SPEECH-4`.

1. The owner's browser is paired. A page of another site, or of another port of `127.0.0.1`, sends sound to
   `/speech/<id>`.
2. The service answers `403` before it reads the body and writes a warning. Nothing is recognized.

### S-SPEECH-2. Installing the recognizer

Covers: `SPEECH-16`–`SPEECH-19`.

1. The owner runs `crawdad speech install`. The command says what it downloads, from where, how large it is
   and under which licenses, then downloads it and checks it.
2. It prints that voice input is ready and exits with code `0`. The running service uses it at once.
3. The owner runs the command again. It says that everything is in place and downloads nothing.
4. A file was changed on the way. The command names it, says that its checksum is wrong, leaves what was
   installed before as it was and exits with code `1`.

## Requirements

### The client

- **VOICE-1.** The client MUST show a microphone button in the message field, next to **Send**. While the
  microphone is off, it MUST be disabled whenever the field is. It MUST have a name for a screen reader and a
  tooltip, and MUST work with the keyboard as any button. It MUST NOT have a keyboard shortcut of its own.
- **VOICE-2.** The client MUST turn the microphone on only after the owner pressed that button. Before it does,
  it MUST ask `POST /speech` and go on only after `204`. It MUST ask for the microphone alone, never for the
  camera.
- **VOICE-3.** While the microphone is on, the same button MUST end the recording and be named so, also while
  the field is disabled. The client MUST turn the microphone off at once, then send the sound (`SPEECH-3`) and
  show that it is being recognized.
- **VOICE-4.** While the microphone is on or the sound is being recognized, the client MUST offer **Cancel**. It
  MUST turn the microphone off, delete the sound, send `DELETE /speech/<id>` when the sound was sent, and leave
  the field as it was. An answer that comes after that MUST be ignored. `UI-39` holds for ending and for
  cancelling a recording.
- **VOICE-5.** While the microphone is on, the title of the page MUST begin with a microphone sign and say in
  words that the microphone is on. The title of the browser's tab and of the app's window follow it.
- **VOICE-6.** While the microphone is on, the row of the chat it belongs to MUST carry a microphone icon in the
  list of chats, with a name for a screen reader. An empty chat has no row (`UI-23`).
- **VOICE-7.** While the microphone is on, a line at the message field MUST say so and show how long the recording
  is. It MUST be in sight whenever the field is (`UI-42`), also when the list of chats is not. The three signs
  MUST appear as soon as the browser has given the microphone, before the first sound is kept, and MUST NOT go away before the microphone is off. What a screen
  reader announces MUST NOT include every second of the time.
- **VOICE-8.** A recording MUST end by itself after 5 minutes, and what was recorded MUST be recognized. The client
  MUST warn 30 seconds before. The length MUST be counted by the recorded sound, so that a page in the background
  counts right. When the microphone is unplugged, the recording MUST end in the same way.
- **VOICE-9.** The client MUST cancel, as `VOICE-4` says, when the connection is lost (`UI-5`), when the device is
  no longer paired, when the message field is no longer shown, and when another chat or **New chat** is chosen
  (`UI-18`). The line at the field, when there is one, MUST say that the recording was deleted. The client MUST NOT
  cancel because the owner went to another window or tab, or because the field became disabled but is still
  shown.
- **VOICE-10.** The client MUST put the whole text into the field at once, after the selection or at the cursor,
  and MUST NOT remove anything typed. It MUST add a space where the text would touch a word. This MUST work while
  the field is disabled too.
- **VOICE-11.** The client MUST NOT send the text by itself. While the microphone is on or the sound is being
  recognized, **Send** and Ctrl+Enter MUST do nothing.
- **VOICE-12.** The inserted text MUST be highlighted until the owner changes the text of the field or sends it,
  and its beginning MUST be in sight. The highlight MUST NOT be a selection, so that typing does not replace the text.
  The line at the field MUST ask the owner to check the text.
- **VOICE-13.** The client MUST say what is wrong at the message field, each case in its own words, and leave the
  typed text as it is: there is no microphone; the browser or the app does not allow it; the microphone is there but
  cannot be used, and another program may be using it; the page has no access to microphones at this address; the
  recognizer is not installed, with the command to run; another recording of this device is not finished, or the
  service is busy; the recognition failed; no speech was heard.
- **VOICE-14.** A recording MUST begin only when the microphone really gives sound: when the first sound comes that is
  not complete silence, the client MUST play a short, quiet signal and keep sound and count its length only after the signal
  has ended. Until then the line at the field MUST ask the owner to wait for the signal, the button MUST turn the
  microphone off, and nothing the microphone hears is kept. When only complete silence comes for about 3 seconds, as from a
  muted microphone, the recording MUST begin without the signal, and the line MUST say that nothing comes from the
  microphone until something does. When nothing at all comes for 5 seconds, the client MUST turn the microphone
  off and say that it cannot be used (`VOICE-13`). A signal that cannot be played MUST NOT keep the recording
  from beginning.
- **VOICE-15.** While the microphone is on, the line at the field MUST show a running graph of how loud the last seconds
  were, changed 10 to 20 times a second. Speech MUST be clearly seen in it, and complete silence MUST be a flat line. It
  MUST stay in sight in a narrow window. When the owner asked the system for less motion, it MUST NOT run, and MUST
  change about twice a second. A screen reader MUST pass over it. It is drawn from the sound the page gets anyway:
  nothing of it is kept after the recording or sent anywhere.

### Requests with sound

- **SPEECH-1.** Each address of the service MUST accept these requests from a paired device. Every answer MUST carry
  `Cache-Control: no-store` and the headers of [`HTTP-3`](conversation.md).

  | Request | What it does | Answer |
  |---|---|---|
  | `POST /speech` | asks whether a recording can be recognized now | `204`, or an error of `SPEECH-5` |
  | `PUT /speech/<id>` | sends a recording and waits for its text | `200 {"text":"…"}`, or an error of `SPEECH-5` |
  | `DELETE /speech/<id>` | cancels that recording | `204`, also when there is none |

- **SPEECH-2.** `POST /speech` MUST be answered without waiting for the recognizer to load; the service SHOULD start
  it then, so that it is ready when the owner stops speaking.
- **SPEECH-3.** The body of `PUT` MUST be sound of 16000 samples a second, one channel, 16-bit signed little-endian,
  without a header, with the type `application/octet-stream`. It MUST have a `Content-Length`, an even one, of at most
  9600000 bytes, which is 5 minutes. The `<id>` is made by the client for each recording: 16 to 64 characters of
  `0-9a-f`, chosen at random. It belongs to the device: no device can reach a recording of another.
- **SPEECH-4.** The service MUST check in this order, before it reads any of the body: `Host` and `Origin` as
  [`PAIR-7`](pairing.md) says; the device key ([`KEY-2`](pairing.md)); that the recognizer is installed; the
  limits of `SPEECH-6`; the length. Sound MUST be kept in memory only.
- **SPEECH-5.** A request that is refused or fails MUST be answered so:

  | Status | Body | When |
  |---|---|---|
  | `403` | `{"error":"forbidden"}` | `Origin` or `Host` does not match |
  | `401` | `{"error":"not_paired"}` | there is no valid key, or it was revoked meanwhile |
  | `405` | — | another method |
  | `503` | `{"error":"not_installed"}` | the recognizer is not installed, or not in the version this service needs |
  | `429` | `{"error":"busy"}` | a limit of `SPEECH-6` is reached |
  | `411`, `413`, `400` | `{"error":"invalid"}` | no length; too long; anything else wrong with the request |
  | `409` | `{"error":"cancelled"}` | the recording was cancelled |
  | `500` | `{"error":"failed"}` | the recognizer failed, or the time limit passed |

  An empty `text` in `200` means that no speech was heard.
- **SPEECH-6.** The service MUST hold at most one recording of a device and four in all, and recognize one at a time,
  in the order they came.
- **SPEECH-7.** A cancelled recording MUST be dropped: one that waits, at once; one that is being recognized, after the
  piece in work at the latest. When the page is closed, the client SHOULD cancel its recording. When the connection of the
  request breaks off otherwise, the service MAY recognize the recording to the end; its text goes nowhere.
- **SPEECH-8.** The service MUST check the key again before it recognizes a recording and before it answers. When a
  device is revoked, its recordings MUST be dropped as cancelled.
- **SPEECH-9.** The service MUST forget the sound and the text as soon as it has answered. It MUST NOT write either to
  disk or to the log ([`LOG-9`](service-log.md)).
- **SPEECH-10.** A request whose body has arrived MUST NOT be ended because its connection is silent while the recording
  waits or is recognized.

### The recognizer

- **SPEECH-11.** The recognizer MUST be a process of its own, started by the service, that takes sound and gives
  text. It MUST talk to the service only through its standard input and output, and MUST end when the service does. It
  MUST be replaceable without a change to the client or to these requests.
- **SPEECH-12.** Every exchange with the process MUST carry a number, and an answer with another number MUST be dropped,
  so that the text of one recording never answers another.
- **SPEECH-13.** Recognizing a recording MUST be given up after 30 seconds plus the length of the recording. The process
  MUST then be stopped, and the next recording MUST start a new one. A failure of the process MUST NOT affect the
  chats. The service SHOULD end a process that had nothing to do for 5 minutes, to free its memory.
- **SPEECH-14.** Russian and English MUST be recognized, also in one recording. A piece the model is not sure to be speech
  MUST be left out.
- **SPEECH-15.** The process MUST leave no memory dump and no crash file, its working folder MUST be in the data
  directory, and what the engine prints MUST be thrown away. It SHOULD run at a lower priority than the service
  and use at most half of the processor's cores and four of them.

### Installing the recognizer

- **SPEECH-16.** `crawdad speech install` MUST install the engine and the model into `speech/` of the data directory
  ([`FILE-1`](owner-commands.md)). It MUST first print what it downloads, from which addresses, how large it is and
  under which licenses. It MUST work whether the service is running or not, and a running service MUST use what was
  installed without a restart. Nothing else in Crawdad may download it.
- **SPEECH-17.** The command MUST download only over HTTPS, and MUST take only files whose SHA-256 is written in the
  program. It MUST keep only the libraries, the files of the model and the license texts, never a script. A download that
  gets nothing for a minute MUST fail, also when its connection does not break. When anything fails, it MUST say what, leave what was installed before, remove what it downloaded and exit with code `1`.
- **SPEECH-18.** Whenever the recognizer starts, the SHA-256 of every file it loads MUST be checked. The files MUST be
  loaded from the data directory by their full path. A file that does not match counts as not installed.
- **SPEECH-19.** The command MUST download nothing when everything is in place, and MUST replace an older version. On a
  system the engine is not offered for, it MUST say so and exit with code `1`; for now it is offered for Linux on
  x86-64.

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
