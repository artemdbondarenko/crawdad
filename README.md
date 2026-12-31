# Crawdad

**A client that runs Claude Code and keeps you close to your code.**

> **Status:** early development. The service and the client talk to a fake agent, or to Codex CLI
> through the adapter this repository builds; Claude Code is not connected yet.
>
> Pairing, device keys and TLS required by [ADR-0002](docs/adr/0002-service-and-thin-clients.md)
> are implemented as the [specification](specs/) describes them. See
> [development](docs/development.md#run-the-service) and [remote access](docs/remote-access.md).

In a chat, the agent's explanations keep their usual appearance while commands run. Each answer
with commands ends in an expandable list. A small terminal icon marks the heading, which describes
the current action or its outcome.
Expand it to review earlier commands and their results, even after reopening the chat.

## The problem

Working with an AI coding agent, it is easy to lose touch with your own code. You describe what you
want, the agent writes it, and by the time you open the pull request it reads like someone else's
work:

- **While the agent works**, you cannot see what your words turn into. You say "this needs to be
  restricted", and you don't know whether that became an `if`, an exception or a validation rule, or
  where it went.
- **When you review**, the pull request is new code to you. You understand it only slightly better
  than any other reviewer, because you didn't see it being written and can't tell which part
  implements which of your requirements.
- **Later on**, you come back to the code and can't find its entry points and exits.

## The idea

Crawdad makes the path from what you want to the code that does it visible, in both directions:

**intent → requirements → code**

- An **intent** is an abstract goal: *users must not see other users' orders*.
- A **requirement** is a concrete, verifiable condition: *requesting an order with someone else's
  `userId` returns 403*. One intent unfolds into one or more requirements.
- **Traceability** means you can follow any intent down to the code that implements it, and walk
  back from any piece of code to the requirement and intent it exists for. Crayfish walk backwards;
  so can you.

How exactly to achieve this is still being designed.

## Scope

Crawdad is a client, not an agent:

- **It runs Claude Code** and aims to support everything Claude Code's own interface does.
- **It edits the standard agent settings** through its UI. Settings it doesn't cover remain
  available through the agent's own configuration files.
- **It does not include its own AI agent** or its own code editor. Working with code relies on an
  existing IDE or on open-source editor components.
- **Other model providers** may be supported, but only as long as they don't get in the way of the
  main idea.

## Platforms

The service runs on Linux. The [desktop app](#desktop-app) is also built for Windows and macOS; there
it is checked by hand only.

## Requirements

Crawdad runs the Claude Code installed on your machine. It does not include Claude Code.

- Install Claude Code by following
  [Anthropic's official instructions](https://code.claude.com/docs/en/overview).
- Sign in to Claude Code with your own Claude account. Crawdad never sees, stores or passes on
  your credentials.

The minimum supported version of Claude Code will be stated here once there is something to run.

### git

The service counts the changed files of the working folder with the git of your machine, for the panel that will
show them. It needs git 2.45.0 or newer; without it everything else works.

### Codex CLI

The agent adapter this repository builds, `codex`, runs Codex CLI by OpenAI. Crawdad does not
include Codex CLI and is not made or endorsed by OpenAI.

- Install Codex CLI by following OpenAI's instructions, for example with
  `npm install -g @openai/codex`.
- Sign in to Codex CLI with your own OpenAI API key:
  `printenv OPENAI_API_KEY | codex login --with-api-key`. Crawdad never sees, stores or passes on
  the key; OpenAI bills its use to you.
- A chat with Codex has two modes. In **Ask before changes**, the mode of a new chat, Codex only reads and
  asks before anything else. In **Work in the folder** it also changes files and runs commands in the
  working folder without asking, and writes the caches of build tools (`~/.m2`, `~/.cache`, `~/.npm`,
  `~/.gradle`). It still asks before a commit, before it uses the network or writes anywhere else, and
  before it changes `.git`, `.codex`, `.agents` or the files of instructions. The first text after a change
  of mode waits about a minute, while Codex closes the thread and Crawdad opens it again.
- Codex works in a sandbox that cannot read `~/.ssh`, `~/.aws`, `~/.gnupg` and `~/.codex/auth.json`, nor
  where the clients keep their device keys, and approving a command does not open them. Push over SSH and
  sign commits with GPG yourself, outside the chat.
- Before a chat starts, Crawdad shows what Codex would read from the working folder and the folders above it
  up to the root of the repository, each entry of `.codex/config.toml` on its own line, and the version of
  Codex. After Codex is updated, trust the folder again; Crawdad sees the new version when it starts.

How to build the adapter and start the service with it: [development](docs/development.md#the-codex-adapter).

## Desktop app

The client also runs in a window of its own instead of a browser tab. `./mvnw verify` builds the app for
your operating system into `clients/desktop-shell/dist/`, next to one archive of it, and prints the
SHA-256 of that archive. The app is not published as a download.

- **Ubuntu.** Install it, and repeat this after every build you want to use:
  `sudo clients/desktop-shell/install-ubuntu.sh`. It puts the app into `/opt/crawdad`, adds the AppArmor
  profile its sandbox needs and an entry in the menu of applications.
- **Windows and macOS.** Open the app from the build folder. A build made on the same computer normally
  opens without a question. The app is not signed. To use it on another computer, copy the archive and
  compare its SHA-256 there with the one the build printed (`certutil -hashfile <archive> SHA256` on
  Windows, `shasum -a 256 <archive>` on macOS). Only if they are equal, use **Open Anyway** (macOS,
  System Settings → Privacy & Security) or **Run anyway** (Windows). Smart App Control in Windows 11 may
  block the app; build it on that computer instead of turning Smart App Control off.

The app opens `http://127.0.0.1:8460/`. For another address start it with `--address <address>`, or put
`{"address": "https://<name>:8460/"}` into `~/.config/crawdad-desktop/settings.json`
(`%APPDATA%\crawdad-desktop\` on Windows, `~/Library/Application Support/crawdad-desktop/` on macOS).
Pair it like a browser: it is a device of its own, named `Crawdad on <system>`. Every device but the first
needs a confirmation on a device that is paired already
([Pairing a second device](docs/remote-access.md#pairing-a-second-device)).

- The app does not update itself. From 8 weeks after a build it reminds you to update Electron and build
  it again.
- The key that pairs it with the service is stored unencrypted: if the disk is lost, run
  `crawdad revoke <name>`.
- On Linux the app talks to `127.0.0.1` only while a program of your own OS user serves the port.

The rules are in [The desktop app](specs/desktop-app.md).

The app contains [Electron](https://github.com/electron/electron) (MIT), with
[Chromium](https://chromium.googlesource.com/chromium/src) and
[FFmpeg](https://chromium.googlesource.com/chromium/third_party/ffmpeg), parts of which are under the
LGPL. Their licenses are in the files `LICENSE` and `LICENSES.chromium.html` next to the app.

## Voice input

You can dictate a message in Russian and English, also mixed. The sound goes to the service on your
machine, a local model turns it into text there, and nothing of it is stored. The recognizer runs on
Linux on x86-64 only.

Install it once, on the machine of the service, with the jar the service runs from. The service may be
running and needs no restart. The page asks for `crawdad speech install`; there is no `crawdad` command
yet, so run:

```sh
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar speech install
```

It downloads about 180 MB from GitHub and checks it: the engine
[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) with
[onnxruntime](https://github.com/microsoft/onnxruntime) (MIT, with parts under licenses of their own),
and the model [GigaAM-v4](https://huggingface.co/ai-sage/GigaAM-v4) (MIT). They take about 280 MB in
`~/.local/share/crawdad/speech/` (or in `$XDG_DATA_HOME/crawdad/speech/`), next to the texts of their
licenses. To remove voice input, delete that folder.

Press the microphone in the message field, wait for the short signal, speak, and press the button again.
The text comes as a whole after that. A recording is at most 5 minutes long.

- **Read the text before you send it.** The model can lose or invent a word and often misspells the names
  of tools, and the microphone hears everyone in the room.
- **In a browser, allow the microphone only for this time, not for good.** While Crawdad is not running,
  another program on your computer could take its address, and a browser that always allows the
  microphone would let it listen.

The rules are in [Voice input](specs/voice-input.md).

## Your chats

In the default chat, your messages appear on the right. A vertical line marks a quote within a reply.
Only notices and errors carry a label.

In a window at least 768 pixels wide, the page has columns: the list of chats, the chat, the changed files and the
code of one of them. The button with an arrow folds a column into a strip at the side, and a click on the strip unfolds
it. In a window narrower than 1120 pixels, one of the other three is unfolded beside the chat at a time. An orange sign
on a strip says that a chat waits for your answer.

### What has changed in the folder

The column **Changes** shows the files in the working folder that differ from the last commit of git, whoever changed
them, and follows the agent as it works. Choose a file to see its code beside the chat, with the added and the removed
lines marked. After a commit the list is empty.

- The panel only shows. It changes neither the files nor the repository.
- Files that the rules of git hide, such as an `.env` listed in `.gitignore`, are not shown; under the list you see how
  many there are. Every other file is shown as it is, also one with a secret in it, and to every paired device.
- A yellow sign says that rules of git, or the repository itself, changed within the last hour. Select it to see which:
  the agent can hide a file from you with such a rule.
- The panel needs git on the computer of the service and a folder you trust. It does not work in your home folder.
- In a window narrower than 768 pixels, such as that of a phone, the button **Changes** above the conversation opens the
  files in its place. You can go on writing to the agent; **Back to the chat** shows the conversation again.

The rules are in [Changes in the working folder](specs/changes.md).

### Where the chats are kept

Crawdad keeps every chat with the agent on the computer where its service runs. The list of chats, and
each chat as you saw it, outlive a reload of the page, a restart of the service and a reboot. The agent
remembers a chat it goes on with where its adapter can give the context back; otherwise the chat says
that it does not.

When your question scrolls out of view, a preview stays on the right above the answer.
In a scrollable chat, the space for two lines stays in place as you scroll between answers.
Select the preview to return to the original, or use **Expand** to read a longer question.

- The chats are files in `~/.local/share/crawdad/` (or in `$XDG_DATA_HOME/crawdad/`), open to your OS user
  only: `sessions.json` is the list, and `timelines/` holds the conversations, with commands, paths and
  output, which may contain secrets.
- The service shows the chats of the agent and the working folder it was started with. The others stay in
  the files.
- Every paired device sees every chat.
- **⋯** at a chat, or a right click on it, renames it, pins it to the top of the list or puts it into
  the archive, on every device. **Archived** under the list unfolds the archive; a new message in an archived chat
  brings it back. Archiving deletes nothing.
- **Delete…** in the same menu asks first and then deletes the chat with its files for good. Where the agent can
  delete its own record of the chat, that goes too; otherwise the page says that the record is left. The adapter
  `codex` cannot delete it yet ([issue 287](https://github.com/artemdbondarenko/crawdad/issues/287)), so the thread
  stays in Codex.

The rules are in [Chats](specs/sessions.md).

## Pictures

Paste a picture from the clipboard into the message field, such as a screenshot. It waits in the field above the text,
where you can open it or take it out, and goes with your next message, with or without a text. PNG, JPEG and WebP
are taken, up to 10 pictures in a message.

- **A picture goes to whoever runs the model of your agent**, like everything you write. Look at it before you send it:
  a screenshot often shows more than you mean.
- Codex sees the pictures. When the model you set in Codex CLI does not support them, it is told that there were some,
  and the chat says that the agent has not seen them.
- A picture with a side above 3840 pixels or above 7 MB is made smaller on the page first; its thumbnail says so. Any
  other goes as it is, with whatever its file holds, such as the place where a photo was taken.
- The pictures are files in `pictures/` next to the files of the chats, open to your OS user only. They stay as long as
  the chat does: **Delete…** deletes them too. All chats together hold at most 2 GiB; past that, the page asks you
  to delete chats you do not need.

The agent can show you pictures too. When it names a file in its answer as `![Login page](/tmp/shot.png)`, the picture
is in the chat at that place, on every paired device. A picture Codex has generated appears by itself.

- The service copies the picture into the chat, so it stays when the file is changed or deleted. It reads the file
  with your rights, also where the agent itself may not look; only the places of device keys are closed.
- Up to 10 pictures of an answer are shown, each up to 3840 pixels on a side and 7 MB. When one cannot be shown, the
  chat says why, and the text stays as the agent wrote it.
- All pictures of the agent together take at most 1 GiB of the 2 GiB.
- A picture at an address on the internet is not loaded: it stays text.

The rules are in [Pictures in the chat](specs/pictures.md).

## Device keys on this computer

A paired browser or the desktop app keeps its device key in a file. Whoever reads that file can act as
the device, until you revoke it with `crawdad revoke`. The agent runs as your OS user on the computer of
the service, so Crawdad keeps it from reading these files.

- **Hidden from the agent:** the profiles of Firefox, Chrome, Chromium, Edge and Brave in their usual
  folders, also as snap and Flatpak, the folder of the desktop app and the data of Crawdad. Codex works
  under a permission profile that forbids reading them, and Crawdad checks that it does.
- **Not hidden:** other browsers, profiles kept elsewhere, copies and backups of a profile, crash dumps of a
  browser, a browser started with a debugging port, and the keys of devices on other computers.
- **Not covered:** servers of tools (MCP) and hooks of the agent, which run outside its sandbox; a command
  you approve; code you run yourself.
- With an agent that does not hide them, the client says so next to the mode, and only the safe mode is
  available.

Why and how: [ADR-0019](docs/adr/0019-agent-cannot-read-device-keys.md).

## How the project is built

- **Specification first.** Requirements are written down before code. The specification lives in
  [`specs/`](specs/) and may run ahead of the code; every place where the code does not match it
  yet is listed in the specification itself.
- **Architecture decisions** are recorded as ADRs in [`docs/adr/`](docs/adr/). The ground rules
  for working with Claude Code are in [ADR-0001](docs/adr/0001-legal-ground-rules.md).
- **Every change goes through a pull request.** No direct commits to `main`.
- **Tests are part of done.** A requirement is not implemented until a test checks it, and the test
  names the requirement ([development](docs/development.md#tests-and-requirements)). Unit test
  coverage is kept at around 80% or higher.
- **Only permissively licensed dependencies** (MIT, BSD, Apache-2.0 and similar).

## Contributing

Crawdad does not accept external pull requests, but forks are welcome. See
[CONTRIBUTING.md](CONTRIBUTING.md).

## License

[MIT](LICENSE) © Artem Bondarenko

Crawdad is an independent project. It is not affiliated with, endorsed by or sponsored by
Anthropic. Claude and Claude Code are trademarks of Anthropic, PBC.
