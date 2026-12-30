# Specifications

This directory describes what Crawdad does: its observable behaviour, from the point of view of the
person using it and of the clients talking to the service.

- **What goes here:** behaviour and contracts — user scenarios, the messages between the service
  and its clients, the rules the service enforces.
- **What does not:** how things are built and why a design was chosen. Those are architecture
  decisions, recorded in [`docs/adr/`](../docs/adr/).

## Specification first

Requirements are agreed before code is written, and the specification reaches `main` before the
code that implements it. So on `main` the specification may run ahead of the code. Every place where
the code does not match it yet is listed in the specification itself, in the
[Implementation status](#implementation-status) section of the file it belongs to. When the two
disagree, the specification wins and the code is fixed.

## Structure of a specification file

Each file covers one part of the behaviour and has these sections, in this order:

1. **Scenarios** — end-to-end stories that are the reference for the observable behaviour:
   preconditions, steps, the expected result, an example exchange and, where it helps, a sequence
   diagram. A scenario lists the requirements it covers. Scenarios describe what is visible from
   outside — what the person does and sees, what goes over the wire — never class names or
   internal steps.
2. **Requirements** — normative rules, one rule each.
3. **Messages** — formats, with a reference to a machine-readable schema where one exists.
4. **Implementation status** — where the code on `main` does not match the file yet.

Each file also says briefly what its rules protect against.

A text of the interface in bold, such as **New chat**, is the English one. What the client shows in another
language is its translation ([The language of the interface](language.md)). Translations are not repeated here.

### Requirement levels

The words **MUST**, **MUST NOT**, **SHOULD**, **SHOULD NOT** and **MAY** are used as described in
[RFC 2119](https://www.rfc-editor.org/rfc/rfc2119) and
[RFC 8174](https://www.rfc-editor.org/rfc/rfc8174): they carry this meaning only when written in
capitals.

### Identifiers

- **Requirements** are named by area and number: `PAIR-1`, `KEY-1`, `TLS-1`. Each area belongs to
  one file.
- **Scenarios** use the same areas with `S-`: `S-PAIR-1`.
- A scenario refers to the requirements it covers. One requirement may be covered by several
  scenarios or by none.
- **Identifiers are never reused.** A removed requirement or scenario keeps its number, marked as
  removed, so that old references never point at a different rule.
- **Tests refer to the identifiers they check**, so that a requirement can be followed to its
  tests and back.

### Implementation status

A table describing `main`:

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `PAIR-1` | what actually happens instead | the issue or pull request that fixes it |

An empty table means the code matches the file. A change that fixes a mismatch removes its row in
the same pull request.

## Specifications

- [Conversation with the service](conversation.md) — sending a text and receiving the streamed
  answer; the agent's tool calls; the owner's answers to its requests for approval; stopping an
  answer; starting a new chat; how the client shows the conversation and a request; the messages
  between the service and its clients; the WebSocket handshake.
- [Chats](sessions.md) — the owner's chats kept in the service's registry: creating a chat with its
  first text, its title and state, opening and switching chats over one connection, the timeline of a
  chat, live sessions of the adapter raised and ended under chats, the mode of a chat and of a new chat,
  naming, pinning, archiving and deleting a chat, subchats that start from a fork of another chat,
  what happens when no client is connected, and the limits.
- [Trust in the working folder](folder-trust.md) — the owner is asked whether they trust the folder before
  the agent works in it; what the question shows; when it is asked again; what happens without trust.
- [The changes in the working folder](changes.md) — the files that differ from the last commit and the code of each, next to
  the chat; what the service compares and how it keeps a repository from running programs; files that are not in git; what is hidden
  and the sign of recent changes; its messages.
- [Addresses and TLS](network.md) — where the service listens; the network address, served only
  over TLS; certificates from files and the service's own root certificate.
- [The client page](client-ui.md) — the page built from widgets by a layout and dressed by a
  style; UI packages kept by the owner and served by the service; the hooks and tokens a style uses;
  the format of a layout.
- [The Markdown of the chat](markdown.md) — the one Markdown dialect of the chat, for the answers of
  every agent and for the texts of the owner:
  the constructs it holds and how it differs from CommonMark, which addresses become links, writing
  text into a code span, its limits, its versions and how a client learns the version of a session.
- [The desktop app](desktop-app.md) — the client page in a window of its own: which address the app
  opens, what it shows when it cannot open it, what the page may do in its window, the check of the
  owner of the port, certificates, building and installing the app.
- [Voice input](voice-input.md) — dictating a message: recording, the signs that the microphone is on,
  when it goes off by itself, inserting the text; the requests with sound; the recognizer on the service
  machine and installing it.
- [Pictures in the chat](pictures.md) — pasting a picture into a message, looking at it before and after sending,
  the requests with pictures, how long they are kept and their limits, and what an agent that accepts none is told;
  the pictures of the agent: finding them in an answer, which files may be shown, and why one is not.
- [The language of the interface](language.md) — which texts of the client are translated, how the language is
  chosen from the browser and the system, errors by their code, and what a translation keeps.
- [Pairing and the device key](pairing.md) — pairing a browser with a one-time code; confirming a new
  device on one that is paired already, with a check value on both screens; the device key in a
  cookie; the device check; the pairing screen of the client.
- [Owner's commands](owner-commands.md) — how the owner's commands reach the service and who may use
  them; one service per OS user; how a command fails; where the service keeps its files; getting a
  pairing code with `crawdad pair` and waiting for the confirmation of the new device; resetting the
  device list by hand; listing and revoking devices; exporting the service's own root certificate.
- [Starting the service](service-start.md) — how the service refuses to start: one line that says
  why, the exit code, no stack trace, no address listened on, nothing left behind on disk.
- [Agent adapters](agent-adapters.md) — choosing the agent adapter with `--agent`; adapters as jars
  in a folder of the data directory; what an adapter tells the service about itself; when the
  service refuses to start with one; the folder the agent works in; ending, resuming and forking a session,
  passing requests for approval on and stopping an answer; the approval modes an adapter offers; listing what its agent reads from
  the repository; the version of the adapter contract. The rules of
  the text of an answer are split in three: its format ([the Markdown dialect](markdown.md)), what
  every adapter does to form it (The answer, here), and the specifics of one agent (the spec of its
  adapter). How to write an adapter, with a checklist of its rules: [Writing an agent
  adapter](../docs/adapters.md).
- [The codex adapter](codex-adapter.md) — the adapter `codex` this repository builds: running the
  owner's Codex CLI as `codex app-server`, a session as a thread, a text as a turn; Codex's requests
  for approval passed to the owner, its commands and changes of files shown as tool calls.
- [The service log](service-log.md) — which events the service writes, at which level and with what
  in them; escaping values from outside; no secrets; aggregating repeated warnings.
