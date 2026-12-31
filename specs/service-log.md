# The service log

The service writes a log for the owner: who paired, connected and was revoked, what was refused and
from where, and what went wrong. This file says which events are written, at which level and with
what in them, how values from outside are written, what never gets into the log, and how a source
that repeats itself is kept from flooding it.

Area of this file: `LOG`.

Each event has its own rule elsewhere — a refused handshake in
[Conversation with the service](conversation.md), a wrong code in
[Pairing and the device key](pairing.md), a certificate in [Addresses and TLS](network.md), the
control socket in [Owner's commands](owner-commands.md). This file collects them in one table
([Events](#events)) and sets the rules all of them follow. Where the log goes and how it is kept is
not part of the contract.

## What this protects against

- **A key used where it should not be.** Every accepted connection is written with the device name
  and the address it came from (`LOG-2`), so the owner can spot a copied key.
- **Guessing and probing the owner never hears of.** Wrong codes and refused requests are written
  with the address they came from (`LOG-2`).
- **A forged or garbled log.** A value from outside — a device name made from a `User-Agent`, a
  header, an address — cannot start a new line, move the cursor or reorder the text of a line when
  the log is read in a terminal (`LOG-3`).
- **Secrets in the log.** Codes, keys and private keys are never written (`LOG-4`), so whoever can
  read the log cannot pair or connect.
- **The content of the repository in the log.** The owner's answers to the agent's requests are
  written without the command, the paths or anything else the request shows (`LOG-8`).
- **A stranger who fills the log.** Repeated warnings from one source are written as one entry per
  minute with their number (`LOG-5`); a device that reconnects writes no warnings at all (`LOG-6`).

Not protected against:

- **Processes of the OS user who runs the service.** They can read and change the log.

## Scenarios

### S-LOG-1. Pairing, connecting, revoking

Covers: `LOG-1`, `LOG-2`, `LOG-6`.

1. The owner pairs a laptop on `http://127.0.0.1:8460/` with the name `laptop`. The service writes
   an INFO entry that `laptop` was paired from `127.0.0.1`.
2. The client of the laptop connects in two tabs. For each handshake the service writes an INFO entry
   that `laptop` connected from `127.0.0.1`.
3. The owner revokes `laptop`. The service writes an INFO entry that `laptop` was revoked and that
   two connections were closed.
4. The owner reloads a tab of the laptop. `GET /device` answers `401`; nothing is written.

The wording is not part of the contract; the entries may look like this:

```
INFO: Device paired: laptop from 127.0.0.1
INFO: Device connected: laptop from 127.0.0.1
INFO: Device connected: laptop from 127.0.0.1
INFO: Device revoked: laptop, closed 2 connections
```

### S-LOG-2. Someone guesses codes

Covers: `LOG-4`, `LOG-5`.

1. The owner has a valid code. Within one minute, a device at `100.101.102.7` in the owner's VPN
   sends 40 wrong codes to `POST /pair`.
2. At the first one the service writes a warning about a wrong pairing code from `100.101.102.7`.
3. The other 39 are not written one by one. At the end of the minute the service writes one warning
   that 39 more wrong codes came from `100.101.102.7`.
4. No entry contains a code, the right one or a wrong one.
5. A wrong code from another address, `100.101.102.8`, within the same minute is written at once:
   each source has its own minute.

### S-LOG-3. A header that tries to take over the terminal

Covers: `LOG-3`.

1. The owner reads the log in a terminal. A script in the owner's VPN sends `POST /pair` with an
   `Origin` that starts with the escape sequence that clears the screen, `ESC [2J`, followed by
   `INFO: Device revoked: phone, closed 1 connections`.
2. The request is refused for its `Origin`, and the service writes a warning with that `Origin`. The
   escape character is written as `\x1B`: the screen is not cleared, and the forged text stays
   inside the warning instead of passing for an entry of its own.

## Requirements

- **LOG-1.** Every entry MUST have a level: INFO for what happens in normal work, WARNING for a
  request the service refused or a failure it went on after, ERROR for a failure that stopped what
  the owner asked for.
- **LOG-2.** The service MUST write every event of the table [Events](#events), at its level and with
  everything the table lists for it. The wording of an entry is not part of the contract.
- **LOG-3.** A value that comes from outside the service — a device name, an address, the value of a
  header, the name of an OS user, a file name, the text of a cause — MUST be written with control
  characters, direction controls and line separators escaped and a backslash doubled, and cut to at
  most 200 characters, as [`PAIRCMD-8`](owner-commands.md) says for the commands. One entry MUST
  stay one line.
- **LOG-4.** An entry MUST NOT contain a pairing code, a device key or its hash, the value of a cookie, or
  a private key ([`PAIR-10`](pairing.md)).
- **LOG-5.** The warnings the table marks as aggregated MUST be written like this. The first warning
  of a kind from a source MUST be written at once. Further warnings of the same kind from the same
  source within the minute after it MUST NOT be written one by one; at the end of that minute the
  service MUST write one warning with their number, if there were any. The next warning after that
  minute starts a new one. A source is the address a request came from, on the control socket the OS
  user on the other end, or, for a limit of chats, the chat or the device.
- **LOG-6.** `GET /device` MUST NOT be written as a warning or an error when it answers `200` or
  `401`: a client asks it every time it connects again, and a revoked device would fill the log.
- **LOG-7.** When the service cannot record the last connection of a device
  ([`DEV-2`](owner-commands.md)), it MUST still accept the connection and write a warning with the
  device name, the address and the cause: the key has passed, and a failing disk must not cut off
  every device.
- **LOG-8.** An entry about a request for approval or a tool call MUST hold only the session, the
  `kind` of the call or the request and, for an answer, the `id` and the `kind` of the option. It
  MUST NOT hold a title, details, a label, a command or a path: they are content of the repository,
  and a command line may hold a secret.
- **LOG-9.** An entry about a recording MUST hold only the device, the length of the sound, the time it took
  and, for a failure, its kind. It MUST NOT hold sound, recognized text, the id of the recording, or the text
  of an exception that may contain any of them.
- **LOG-10.** An entry about a picture MUST hold only the device or the chat, the number of bytes and, for a failure, its
  kind. It MUST NOT hold the picture, its id, its address, its description, or the name or the path of its file.
- **LOG-11.** An entry about the changes in the working folder MUST hold only numbers, the time a count took, the device,
  the state of `CHG-1` and the kind of a failure. It MUST NOT hold a path, a content or anything git printed.

## Messages

### Events

| Event | Level | What the entry holds | Aggregated (`LOG-5`) | Rule |
|---|---|---|---|---|
| The agent adapter is chosen at start | INFO | adapter name, built in or its jar, the working folder, whether it executes repository configuration | — | `ADAPTER-10` |
| A device is paired | INFO | device name, address; when it needed a confirmation, the device that confirmed | — | `PAIR-6`, `PAIR-21` |
| A wait for a confirmation ends without a device | INFO | device name, address, how it ended: declined and by which device, the term ended, the new device left, no device left to confirm | — | `PAIR-18`, `PAIR-21` |
| A WebSocket handshake is accepted | INFO | device name, address | — | `WS-5` |
| The owner answers a request of the agent | INFO | session, kind of the request, id and kind of the option | — | `MSG-17`, `LOG-8` |
| The agent declines a tool call without asking | INFO | session, kind of the call | — | `MSG-21`, `LOG-8` |
| A chat is created | INFO | chat | — | `SES-2`, `SES-26` |
| A subchat is created | INFO | chat, its main chat, device, the modes of both, with or without a fork | — | `SES-48`, `SES-26` |
| A session of a chat is resumed, or a new one started for it | INFO | chat, resumed or new | — | `SES-9`, `SES-26` |
| The agent does not remember a chat (`context_lost`) | INFO | chat, why: no external id, or gone | — | `SES-9`, `SES-26` |
| The session of a chat is busy | INFO | chat | — | `SES-9`, `SES-26` |
| The live session of a chat is ended | INFO | chat, why: idle, limit, no client, revoked device, folder not trusted, its answer had to be stopped, or the service stops | — | `SES-10`, `SES-13`–`SES-15`, `SES-25`, `SES-33`, `TRUST-5` |
| Chats are marked interrupted at start | INFO | number of chats | — | `SES-10` |
| The mode of a chat changes | INFO | chat, old and new id of the mode, by the owner or the agent, device | — | `SES-28`, `SES-33`, `SES-26` |
| A chat is renamed, pinned, unpinned, archived or unarchived | INFO | chat, what was done, device; for a new text in an archived chat, that | — | `SES-37`–`SES-39`, `SES-26` |
| A chat is deleted | INFO | chat, device, whether the agent's record was deleted, not found or left | — | `SES-43`, `SES-26` |
| The mode of a new chat is set | INFO | old and new id of the mode, device | — | `SES-34` |
| Free modes are reset | INFO | number of chats and settings reset, at revocation or at start | — | `SES-35` |
| The modes of the adapter at start | INFO | id of each mode, available or why not | — | `SES-31` |
| A mode of a chat or a setting is taken as the safe one | INFO | chat or setting, the id that was there | — | `SES-32` |
| The owner trusts the working folder | INFO | adapter, working folder, number of items, fingerprint of the configuration, device | — | `TRUST-8`, `TRUST-11` |
| The working folder is no longer trusted | INFO | adapter, working folder, why: changed, another folder, revoked device or not listed; number of items and fingerprint when listed | — | `TRUST-5`, `TRUST-11` |
| Trust is taken back | INFO | number of folders, at revocation or at start | — | `TRUST-10` |
| The file of the modes of new chats or of trusted folders cannot be used | WARNING | file, why | — | `SES-34`, `TRUST-9` |
| The mode of a new chat, a reset of free modes, or the trust in the working folder cannot be saved | WARNING | the failure | — | `SES-34`, `SES-35`, `TRUST-8` |
| Trust taken back cannot be saved | WARNING | the failure | — | `TRUST-10` |
| A device is revoked | INFO | device name, number of connections closed | — | `MSG-14`, `DEV-6` |
| A recording is recognized | INFO | device name, seconds of sound, milliseconds it took | — | `SPEECH-9`, `LOG-9` |
| A device reads changed files | INFO | device name, number of files; written at the first one, and then once a minute with the number since | — | `CHG-14`, `LOG-11` |
| The changes can be counted, for the first time or again | INFO | number of files, milliseconds it took | — | `CHG-14`, `LOG-11` |
| A renewed certificate is taken | INFO | certificate file, valid until | — | `TLS-5` |
| The UI package is chosen at start | INFO | package name, or that the built-in one is used | — | `UIPKG-3` |
| `POST /pair` is refused for `Origin` or `Host` | WARNING | address, `Origin`, `Host` | yes | `PAIR-7` |
| A wrong pairing attempt | WARNING | address | yes | `PAIR-8` |
| `GET /device` is refused for `Origin` or `Host` | WARNING | address, `Origin`, `Host` | yes | `KEY-6` |
| A WebSocket handshake is refused for `Origin` or `Host` | WARNING | address, `Origin`, `Host` | yes | `WS-4` |
| A WebSocket handshake is refused for its key | WARNING | address | yes | `WS-5` |
| A `GET` is refused for `Origin` or `Host` | WARNING | address, path, `Origin`, `Host` | yes | `HTTP-5` |
| Several UI packages and no `current` | WARNING | the folder of packages | — | `UIPKG-2` |
| A file of the UI package is a link or too large | WARNING | package, path, why | yes | `UIPKG-5` |
| The layout of the UI package is not valid | WARNING | package, file, reason | yes | `UIPKG-8` |
| The changes cannot be counted | WARNING | the state: `no_git`, `foreign_repository`, `unreadable` or `too_slow`; milliseconds it took; written when the state changes | — | `CHG-14`, `LOG-11` |
| A count of the changes failed in a way nobody expected | WARNING | kind of the failure; the state is `unreadable` then | — | `CHG-14`, `LOG-11` |
| What the counts of the changes keep on the disk cannot be deleted, or not in time | WARNING | kind of the failure | — | `CHG-15`, `LOG-11` |
| A request to `/speech` is refused for `Origin` or `Host` | WARNING | address, `Origin`, `Host` | yes | `SPEECH-4` |
| A request to `/speech` is refused for its key | WARNING | address | yes | `SPEECH-4` |
| A recording is not recognized | WARNING | device name, seconds of sound, why: the process ended, time limit, not started | — | `SPEECH-13`, `LOG-9` |
| A request to `/pictures` is refused for `Origin` or `Host` | WARNING | address, `Origin`, `Host` | yes | `PIC-10`, `LOG-10` |
| A request to `/pictures` is refused for its key | WARNING | address | yes | `PIC-10` |
| A limit of pictures is reached | WARNING | the limit, the device | yes | `PIC-18`, `LOG-10` |
| A picture of an answer is not shown | WARNING | chat, the reason | yes | `PIC-24`, `LOG-10` |
| A picture cannot be kept, read or deleted | WARNING | device or chat, the kind of failure | — | `PIC-11`, `PIC-16`, `LOG-10` |
| A file of the recognizer does not match its checksum | WARNING | file | yes | `SPEECH-18` |
| A control socket connection of another OS user | WARNING | that user | yes | `CMD-5` |
| The last connection of a device cannot be recorded | WARNING | device name, address, cause | — | `LOG-7` |
| The agent fails to answer | WARNING | session, cause | — | `MSG-9` |
| A renewed certificate is not taken | WARNING | certificate file, why | — | `TLS-5` |
| The certificate expires in less than 14 days | WARNING | certificate file, expiry date | — | `TLS-6` |
| `XDG_RUNTIME_DIR` does not give the control socket a place | WARNING | where the socket goes instead | — | `FILE-2` |
| The device registry is missing at start | WARNING | registry file | — | `START-7` |
| A file in the folder of adapters is not an adapter | WARNING | file, why | — | `ADAPTER-8` |
| A limit of chats is reached; that of live sessions, when none of them can be ended | WARNING | the limit, the chat or the device | yes | `SES-25` |
| A timeline cannot be read, or an entry cannot be written | WARNING | chat, cause | — | `SES-18`, `SES-25` |
| The adapter could not rename or archive the agent's record of a chat | WARNING | chat, what was asked | — | `SES-40`, `SES-26` |
| A subchat could not be created | WARNING | main chat, device, why: no fork, no main chat any more, free modes reset, the device was revoked or left, the folder is not trusted any more, the agent failed, or the registry; for a fork that was made, whether its record was deleted | — | `SES-48`, `SES-49`, `SES-26` |
| A chat could not be deleted | WARNING | chat, device, why: busy, failed, no answer in time, a file or the registry; the device was revoked | — | `SES-43`, `SES-26` |
| A paired device cannot be saved | ERROR | address, cause | — | `PAIR-9` |
| A revocation cannot be saved | ERROR | device name, cause | — | `DEV-8` |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
