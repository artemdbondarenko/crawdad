# Chats

The owner keeps a list of chats with the agent. Each chat has a title and the time of its last turn;
**New chat** adds one; choosing a chat shows its conversation as the owner saw it and lets the owner
go on with it, and the agent keeps the context of that chat where its adapter can give it back. The
list and the chats outlive a reload of the page, a lost connection, a restart of the service and a
reboot. Why a chat is an entry of the service's registry and not a connection is in
[ADR-0012](../docs/adr/0012-session-registry.md).

Area of this file: `SES`.

Words used here:

- A **chat** is an entry of the session registry of the service, named by its `session_id`, a UUID
  the service gives it. It holds a title, the times of its creation and of its last turn, and its
  timeline.
- A **live session** is a session of the adapter that the service holds for a chat while the owner
  writes to it ([Agent adapters](agent-adapters.md)). A chat has at most one live session; most chats
  have none.
- The **timeline** of a chat is what the clients were shown in it: the owner's texts, the answers, the
  tool calls, the requests for approval with their outcomes, and notes of the service.
- The **mode** of a chat is how much the agent may do in it without asking the owner, one of the modes
  the adapter names ([Agent adapters](agent-adapters.md#modes)). A **free** mode lets something besides
  reading go without asking, or lets someone other than the owner decide
  ([`ADAPTER-31`](agent-adapters.md)); the **safe** mode is the one the adapter marks so.
- The **mode of a new chat** is a setting of the owner for one adapter and one working folder.
- A connection **has a chat open** from its `session.open`, or from the `session.opened` that answers
  its first message of a new chat, until its `session.close` or until it closes.

How a text, its answer, tool calls and requests for approval travel is in
[Conversation with the service](conversation.md); this file says how they are tied to chats. The
client's rules for the list are there too (`UI-20`–`UI-26`); where the list is on the page is a matter
of the layout ([The client page](client-ui.md)).

## What this protects against

Every paired device sees every chat and may open, continue and answer any of them: the owner is one
person ([ADR-0012](../docs/adr/0012-session-registry.md), decision 2). A device key therefore opens
the whole history, as it opened the agent before. What this file adds against misuse:

- **Answering a request one has not seen.** A request for approval is answered only from a connection
  that has its chat open and was sent that request (`SES-11`), so a client cannot allow what it was
  never shown, however it learns the id.
- **Work that goes on after the owner has left.** When no client of the owner is connected any more,
  every open request is declined and every answer stopped (`SES-13`). Revoking a device stops the
  answers it started (`SES-14`). Nothing stays allowed with nobody to answer.
- **A session that comes back on other terms.** The service resumes only sessions of its own
  registry, of the adapter and the working folder of this run (`SES-4`), and names a chat to a client
  only by its own id: the adapter's id of a session never reaches a client (`SES-5`). An adapter that
  resumes a session applies the folder, the sandbox and the approval policy of the current run, not
  ones kept with the session ([`ADAPTER-26`](agent-adapters.md)).
- **A mode the owner did not choose.** A chat starts in the mode of a new chat, and that is the safe
  mode until the owner sets another for this adapter and this folder (`SES-27`), so a free mode chosen
  for one project never applies by itself in another. A text runs only in the mode its client showed
  (`SES-30`), and a change drops what the owner allowed for the session before the next turn
  (`SES-29`). The agent changes the mode only through an option the owner chose (`SES-33`).
- **A free mode where it reaches the service.** Free modes are unavailable in a working folder that
  holds the data directory, in the home folder and in its parents, and, while a new device can be
  paired without a confirmation from a paired one, in most other cases too, and so is every free mode
  in which the agent can read the device keys of clients on this machine (`SES-31`). Every change
  is written to the log and the timeline with the device that made it (`SES-28`), and revoking any
  device puts every free mode back to the safe one (`SES-35`).
- **A disk that fills up and a list that floods.** Chats open per connection, live sessions, new chats
  per device and the size of timelines have limits (`SES-25`).
- **Conversations on disk.** The registry and the timelines hold the owner's texts and the agent's
  answers, commands, paths and output, which may hold secrets. They are files of the service, open to
  its OS user only ([`FILE-3`, `FILE-4`](owner-commands.md)), and never go to the log (`SES-26`).

Not protected against:

- **Whoever holds a paired device.** They see every chat and its timeline, and may choose a free mode:
  the client asks to confirm a free mode, but the service cannot tell a confirmed change from another.
- **What a free mode lets the agent do.** Files it changed and hooks of the repository run without a
  question, and an agent without a sandbox may change the files of the service. The description and
  the warning of the mode say so ([`ADAPTER-32`](agent-adapters.md), [`UI-29`](conversation.md)).
- **What an adapter keeps to resume a session.** It is the owner's conversation, kept by the adapter
  where its agent keeps sessions; the adapter keeps it readable by the owner only
  ([`ADAPTER-28`](agent-adapters.md)), and its specification says what else follows for the owner.
- **A chat continued outside Crawdad.** When the owner continues a session of the agent in another
  program, the agent may remember it, but the timeline of Crawdad does not show it.

## Scenarios

The scenarios run the fake agent ([Fake agent](conversation.md#fake-agent)), which does not resume
sessions, unless they say otherwise.

### S-SES-1. The first message of a new chat

Covers: `SES-1`, `SES-2`, `SES-6`–`SES-9`, `SES-19`, `SES-20`, `MSG-3`.

1. The service runs with `--agent fake`; its registry is empty. A client connects and gets
   `service.ready`. It asks for the list of chats and gets an empty page.
2. The client shows an empty chat. The owner types `hello world` and sends it.
3. The service creates a chat titled `hello world`, tells the client its id, tells every connection
   about the new chat, and the answer arrives as in [`S-MSG-1`](conversation.md).

```
service → {"type":"service.ready","can_stop":true,"markdown_version":"1.0","modes":[…],"new_chat_mode":"ask","folder_trusted":true}
client  → {"type":"session.list"}
service → {"type":"session.list.page","sessions":[],"next_cursor":null}
client  → {"type":"user.message","draft_id":"5d0c…","text":"hello world","mode_id":"ask"}
service → {"type":"session.opened","session_id":"3f2b…","draft_id":"5d0c…","summary":{"session_id":"3f2b…","title":"hello world","created_at":"2026-12-12T10:00:00Z","last_turn_at":"2026-12-12T10:00:00Z","state":"answering","mode_id":"ask"}}
service → {"type":"session.changed","summary":{"session_id":"3f2b…","title":"hello world",…,"state":"answering"}}
service → {"type":"agent.message.start","session_id":"3f2b…","message_id":"m1"}
…
service → {"type":"agent.message.end","session_id":"3f2b…","message_id":"m1"}
service → {"type":"session.changed","summary":{"session_id":"3f2b…",…,"last_turn_at":"2026-12-12T10:00:01Z","state":"idle"}}
```

### S-SES-2. The list outlives a restart

Covers: `SES-1`, `SES-3`, `SES-9`, `SES-16`, `SES-17`, `UI-24`.

1. The owner has two chats, `hello world` and `approve: hello`, both idle. The owner stops the
   service, reboots the computer and starts the service again with the same `--agent` and
   `--workdir`.
2. A client connects. The list holds the same two chats with the same titles and times.
3. The owner opens `hello world`. Its timeline is shown as before: the text, the answer.
4. The owner sends `again`. The fake agent cannot give its context back, so the service starts a new
   live session, and the timeline shows **The agent does not remember the messages above.** before
   the new text. The answer is `You said: again`.

### S-SES-3. Another adapter, another folder

Covers: `SES-3`, `SES-4`, `SES-24`.

1. The owner has chats made with `--agent fake --workdir ~/src/a`. The owner starts the service with
   `--agent fake --workdir ~/src/b`.
2. The list is empty. The chats of `~/src/a` stay in the registry: started again with
   `--workdir ~/src/a`, the service shows them again.
3. A client that sends `session.open` with the id of a chat of `~/src/a` gets `error`.

### S-SES-4. Switching chats during an answer

Covers: `SES-8`, `SES-12`, `UI-20`–`UI-22`.

1. The owner sends `approve: hello` in the chat `one`. The request is shown.
2. The owner chooses the chat `two` in the list. Nothing is stopped: in the list, `one` is marked as
   waiting for the owner and, with **Waiting for me** on, is at the top.
3. The owner comes back to `one`. The request is shown open, as part of the timeline, and the owner
   allows it; the answer ends as in [`S-MSG-5`](conversation.md).

### S-SES-5. Two devices and one request

Covers: `SES-11`, `SES-17`, `SES-20`, `SES-23`, `MSG-17`.

1. A laptop and a phone are connected. On the laptop the owner sends `approve: hello` in the chat
   `one`; the request `r1` is shown there.
2. The phone sees `one` marked as waiting in its list, but has not opened it. It sends
   `approval.answer` for `r1` in `one`. The service answers with `error`; the request stays open.
3. The phone opens `one`. The first page of the timeline holds the open request `r1`. The phone
   allows it, and the answer ends on both devices. A later answer from the laptop is ignored.

### S-SES-6. Nobody is connected

Covers: `SES-13`, `SES-16`, `SES-17`, `UI-24`.

1. The owner sends `approve: hello`; the request is shown. The owner closes the only tab. No other
   client of the owner is connected.
2. The service declines the request and stops the answer. The chat stays in the list.
3. The owner opens the page again and the chat. The timeline shows the request as declined,
   the answer as stopped and the note **Stopped: no client was connected.**

### S-SES-7. The service stops during an answer

Covers: `SES-10`, `SES-17`, `UI-24`.

1. An answer is under way in the chat `one`. The owner stops the service.
2. After the next start, `one` is marked in the list as interrupted. Nothing is resumed.
3. The owner opens `one`. The answer is shown as far as it had come, marked interrupted, followed by
   **The answer was interrupted when the service stopped.** The owner can send the next text.
4. The same holds when the service does not stop by itself but is killed.

### S-SES-8. A chat held elsewhere

Covers: `SES-9`, `UI-26`, [`ADAPTER-27`](agent-adapters.md).

1. The service runs an adapter that resumes sessions. The chat `one` has no live session, and its
   session is held by another program of the owner.
2. The owner sends a text in `one`. The adapter reports the session as busy. The service sends
   `session.busy`; no turn starts and the timeline gets nothing.
3. The client says that the chat is open elsewhere and keeps the typed text. When the other program
   lets go of the session, the next text is answered with the context of the chat.

### S-SES-9. Too many new chats

Covers: `SES-25`.

1. A client sends the first messages of 31 new chats within one minute.
2. The first 30 are answered. The 31st gets `error`, and no chat is created for it. A minute later a
   new chat is accepted again.

The scenarios below run the fake agent with its modes `ask`, which is safe, and `sandbox`, which is
free ([`FAKE-9`](conversation.md)).

### S-SES-10. Changing the mode of a chat

Covers: `SES-28`–`SES-30`, `SES-20`.

1. A laptop and a phone are connected; both have the chat `one` open, in the mode `ask`. An answer is
   under way in `one`.
2. On the laptop the owner chooses `sandbox` and confirms it. The service writes the mode with the
   device to the registry, sends `session.changed` with `mode_id` `sandbox` to both, and adds a `mode`
   entry to the timeline. The answer under way goes on in `ask`.
3. The phone has not yet shown the change and sends a text with `mode_id` `ask`. The service answers
   with `error`; no turn starts.
4. The answer ends. The service asks the adapter to drop the grants of the session; the laptop sends a
   text with `mode_id` `sandbox`, and its turn starts once the drop is done.

### S-SES-11. A new chat in a mode set for this folder

Covers: `SES-27`, `SES-34`.

1. The owner sets the mode of a new chat to `sandbox`. Every connection gets `settings.changed`.
2. The owner starts the service again in another working folder. `service.ready` names `ask` as the
   mode of a new chat: the setting was for the other folder.
3. The owner sends the first text of a new chat with `mode_id` `ask`. The chat is created in `ask`.

### S-SES-12. A free mode in the home folder

Covers: `SES-31`, `SES-32`.

1. The registry holds a chat in `sandbox`. The owner starts the service in the home folder.
2. `service.ready` marks `sandbox` as unavailable, saying why. The chat is in `ask`.
3. A `session.mode.set` with `sandbox` is answered with `error`.

### S-SES-13. Revoking a device resets free modes

Covers: `SES-35`, [`DEV-6`](owner-commands.md).

1. The chat `one` is in `sandbox` with an answer under way; the chat `two` is in `ask`. The mode of a
   new chat is `sandbox`. The registry also holds a chat of another folder in `sandbox`.
2. The owner revokes the phone. The answer in `one` is stopped, `one` and the chat of the other folder
   go back to `ask`, `one` gets a `mode` entry with `by` `reset`, and the mode of a new chat is `ask`
   again. `two` is not touched.

## Requirements

### The registry

- **SES-1.** The service MUST keep a registry of chats in its data directory
  ([`FILE-3`](owner-commands.md)) and replace it whole at every change ([`FILE-5`](owner-commands.md)).
  An entry holds the `session_id`, the name of the adapter, the working folder, the adapter's id of
  the session (`SES-5`), the title, the times of creation and of the last turn, the state
  (`SES-8`), and the mode with the device that set it and when (`SES-28`).
- **SES-2.** A chat MUST be written to the registry with the first message of the owner in it, not
  before: an empty chat is the client's alone (`UI-23`). The service MUST create a new chat for every
  `user.message` that carries a `draft_id` instead of a `session_id`, give it a new `session_id`,
  answer the connection with `session.opened` carrying both ids, and then answer the text as
  [`MSG-4`](conversation.md) says. Two messages with the same `draft_id` are two chats.
- **SES-3.** The service MUST show, list, open and resume only chats of the adapter and the working
  folder of this run ([`ADAPTER-1`, `ADAPTER-12`](agent-adapters.md)). Other chats MUST stay in the
  registry unchanged, except for their mode (`SES-35`), and MUST NOT reach a client.
- **SES-4.** The service MUST ask the adapter to resume only the id of a session that the registry
  holds for a chat of this run (`SES-3`).
- **SES-5.** The adapter's id of a session MUST stay in the registry: the service MUST NOT send it to
  a client or take it from one. A client names a chat only by its `session_id`.
- **SES-6.** The title of a chat MUST be the first 40 characters of the first message of the owner in
  it, with every line break and tab turned into a space; when the text is longer, the title MUST be
  those 40 characters followed by `…`. Characters are Unicode code points.
- **SES-7.** The time of the last turn MUST be the time of the last text of the owner in the chat or
  of the last end of an answer, whichever is later; an answer ends with `agent.message.end`,
  `agent.message.stopped` or a failure ([`MSG-9`](conversation.md)).
- **SES-8.** The state of a chat MUST be one of these:

  | State | When |
  |---|---|
  | `idle` | no answer is under way |
  | `answering` | an answer is under way and no request of it is open |
  | `waiting` | a request for approval of the chat is open ([`MSG-17`](conversation.md)) |
  | `interrupted` | an answer was under way when the service stopped (`SES-10`), and no text has been sent since |

### Live sessions

- **SES-9.** When a text arrives in a chat without a live session, and the working folder is trusted
  ([`TRUST-4`](folder-trust.md)), the service MUST raise one before the turn: it MUST ask the adapter to resume the session of the chat when the registry holds an id
  for it ([`ADAPTER-25`](agent-adapters.md)), and start a new session otherwise. When the adapter
  reports the session as gone ([`ADAPTER-27`](agent-adapters.md)), the service MUST start a new
  session and write the note `context_lost` to the timeline before the text. A chat without an id
  goes on the same way, with the note. When the adapter reports the session as busy, the service
  MUST answer the connection with `session.busy`, MUST NOT start a turn, and MUST NOT write the text
  to the timeline. The id of a new session MUST replace the old one in the registry.
- **SES-10.** At start the service MUST read the registry and resume no session. A chat that was
  `answering` or `waiting` when the service stopped MUST become `interrupted`, and its timeline MUST
  get the answer as far as it had come and the note `interrupted`. When the registry exists but
  cannot be read, is not a registry or has a format version the service does not know, the service
  MUST refuse to start ([`START-9`](service-start.md)); a missing registry is an empty one.
- **SES-11.** The service MUST pass an `approval.answer` on only when it comes from a connection that
  has the chat open and was sent that request: in an `agent.approval.request`, or in a page of the
  timeline while the request was open. Otherwise it MUST answer with `error`
  ([`MSG-8`](conversation.md)). Among those connections the first answer counts
  ([`MSG-17`](conversation.md)).
- **SES-12.** Choosing, opening or closing a chat MUST NOT stop an answer or close a request, of that
  chat or any other.
- **SES-13.** When the last open connection of the service closes, the service MUST decline every open
  request of every chat, stop every answer under way, write the note `no_client` to the timeline of
  each chat it stopped, and end every live session ([`ADAPTER-14`](agent-adapters.md)). The chats
  stay in the registry.
- **SES-14.** When the owner revokes a device ([`MSG-14`](conversation.md)), the service MUST also stop
  every answer whose text came from a connection of that device, decline its open requests, and write
  the note `device_revoked` to the timeline of its chat.
- **SES-36.** A text MUST NOT wait for an agent without the client knowing. When the service has
  stopped an answer by itself (`SES-13`, `SES-14`) and the adapter has not returned from that turn yet,
  the service MUST answer a text in the chat with `error` at once and start no turn.
- **SES-15.** The service MUST end the live session of a chat that has no answer under way and no open
  request, when no connection has the chat open. It MAY keep it for a while first. Ending a live
  session leaves the chat as it is.

### The timeline

- **SES-16.** The service MUST append to the timeline of a chat every entry of
  [Timeline entries](#timeline-entries) that the clients were shown: the owner's text when its turn
  starts, an answer when it ends, a tool call with its last status, a request for approval with its
  outcome, the notes of `SES-9`, `SES-10`, `SES-13` and `SES-14`, and every change of the mode
  (`SES-28`, `SES-33`, `SES-35`). The timeline MUST keep the
  order in which the clients were shown them.
- **SES-17.** `session.history` MUST return the entries of the timeline in pages, the latest first:
  without `before`, the last page; with the `before` of a page, the page before it. Within a page the
  entries are in their order. A page MUST hold whole entries and fit [`MSG-1`](conversation.md); an
  `agent` entry whose text would not fit a page alone MUST be sent as several `agent` entries with
  the same `message_id`, each with the next part of the text, which the client joins as
  [`MSG-5`](conversation.md) says. When a chat has an answer under way, the last page MUST end with
  it as far as it has come — its text, its tool calls and its open request, with `end` and `outcome`
  `null` — and the events that follow continue it ([`MSG-4`](conversation.md)).
- **SES-18.** A timeline that cannot be read MUST NOT stop the service or the chat: `session.history`
  returns the entries that can be read, the service writes a warning
  ([`LOG-2`](service-log.md)), and new entries are appended as usual.

### Chats over the connection

- **SES-19.** `session.list` MUST return every chat of `SES-3` in pages, in the order of creation,
  oldest first. A page MUST fit [`MSG-1`](conversation.md); `next_cursor` is `null` on the last page,
  and the client passes it back as `cursor` for the next one. A cursor is the service's own and has no
  meaning to a client.
- **SES-20.** Whenever the summary of a chat changes — its title, the time of its last turn, its
  state or its mode — and when a chat is created, the service MUST send `session.changed` with the new summary to
  every open connection of every device, whether it has the chat open or not.
- **SES-21.** `session.open` MUST open the chat for the connection and be answered with
  `session.opened` and the summary of the chat. Every event of an answer of the chat
  ([`MSG-4`](conversation.md), [`MSG-15`](conversation.md)) MUST go to every connection that has the
  chat open, and to no other.
- **SES-22.** `session.close` MUST close the chat for the connection: no event of its answers reaches
  it any more. Closing a chat that is not open MUST be ignored. Nothing answers `session.close`.
- **SES-23.** A `user.message`, `approval.answer`, `turn.stop`, `session.mode.set` or `session.history` for a chat that
  the connection does not have open MUST be answered with `error` ([`MSG-8`](conversation.md)).
- **SES-24.** A `session_id` that names no chat of `SES-3` MUST be answered with `error` and treated
  as a chat that does not exist: the answer MUST NOT say whether the chat exists in the registry for
  another adapter or folder.

### Modes

- **SES-27.** A new chat MUST start in the mode of a new chat for the adapter and the working folder of
  this run; when the owner has not set one, or it is not available (`SES-32`), in the safe mode. The
  first message of a new chat MUST carry that mode as `mode_id`; otherwise the service MUST answer
  with `error` and create no chat.
- **SES-28.** The service MUST change the mode of a chat on `session.mode.set` only when the mode is
  one of the adapter's and available (`SES-31`), and within the limit of `SES-25`; otherwise it MUST
  answer with `error` and change nothing. A change MUST be written to the registry with the device of
  the connection and the time, sent to every connection as `session.changed`, written to the log
  ([`LOG-2`](service-log.md)) and appended to the timeline as a `mode` entry. A `session.mode.set`
  with the mode the chat is in MUST change nothing.
- **SES-29.** A change MUST apply from the next text: an answer under way keeps the mode it started in.
  Before the next turn of a chat whose mode changed, the service MUST ask the adapter to drop the
  grants of its session ([`ADAPTER-36`](agent-adapters.md)) and wait until that is done. When the drop
  fails, the text MUST be answered with `error` and no turn starts; the next text tries again. A chat
  without a live session has nothing to drop.
- **SES-30.** Every `user.message` MUST carry the `mode_id` its client showed. When its turn starts,
  after the drop of `SES-29`, the service MUST compare it with the mode of the chat, and when they
  differ answer with `error` and start no turn.
- **SES-31.** A free mode MUST be unavailable when the working folder holds the data directory, is the
  home folder of the OS user, or holds that home folder. While a new device is paired without a
  confirmation from a paired one ([Pairing](pairing.md)), these MUST be unavailable too: a mode in
  which `edit` goes without asking, and a mode whose `bounded_by` is not `os_sandbox` in which
  `change_command` goes without asking or `decides` is `model`. A free mode that does not hide the
  places of device keys ([`ADAPTER-46`](agent-adapters.md)) MUST be unavailable as well. The one mode of
  an adapter that reports none ([`ADAPTER-38`](agent-adapters.md)) is always available, and so is the
  safe mode. `service.ready` MUST mark every unavailable mode with the reason.
- **SES-32.** When the mode of a chat or of a new chat is not one of the adapter's, or is not
  available, the service MUST treat it as the safe mode and write the safe mode to the registry when
  it next writes the chat.
- **SES-33.** The service MUST pass on to the client only the options of a request for approval whose
  mode, if they carry one, is available and within the limit of `SES-25`, and MUST check the owner's
  answer with such an option as `SES-28` says before it passes it to the adapter. That change applies
  at once, inside the answer under way; it MUST be written as `SES-28` says, with the device whose
  connection answered. When the adapter reports a change of mode that does not follow such an answer
  in the same turn, or names another mode ([`ADAPTER-37`](agent-adapters.md)), the service MUST stop
  the answer.
- **SES-34.** `settings.new_chat_mode.set` MUST set the mode of a new chat for the adapter and the
  working folder of this run only, under the checks of `SES-28` but without its limit. It MUST NOT
  change the mode of any chat. The service MUST keep it in its data directory with the device and the
  time, write it to the log and send `settings.changed` to every connection. When the file that keeps
  these modes cannot be used, the service MUST write a warning and go on as if none was set.
- **SES-35.** When the owner revokes a device, the service MUST set every free mode of a chat or of a
  new chat of this adapter, in every working folder, to the safe mode, and clear every mode of another
  adapter, whose modes it does not know, which `SES-32` then reads as the safe mode. It MUST stop every
  answer under way in a chat whose mode it changed, and append to the timeline of each such chat a
  `mode` entry with `by` `reset`. At start, the service MUST do the same for every mode set before the
  latest revocation of a device, so that a reset that could not be saved is done then. A service that
  starts with no device registry, or an empty one, MUST do the same for every mode, as if a device
  had been revoked at that moment: the owner reset the device list by hand
  ([`FILE-6`](owner-commands.md)).

### Limits

- **SES-25.** The service MUST hold these limits:

  | Limit | Value | Past the limit |
  |---|---|---|
  | chats open in one connection | 16 | opening a 17th closes, for that connection, the chat it opened or wrote in least recently (`SES-22`) |
  | live sessions | 8 | before raising a 9th, the service ends the live session that is idle (`SES-15`) and was used least recently; when every live session has an answer under way or an open request, the text is answered with `error` and no turn starts |
  | new chats from one device | 30 in a minute | the first message of a new chat is answered with `error`, and no chat is created |
  | the timeline of one chat | 16 MiB | a text in the chat is answered with `error` and no turn starts; entries of an answer under way that do not fit are not written, and one warning is written for the chat ([`LOG-2`](service-log.md)) |
  | all timelines together | 1 GiB | as for one timeline, for every chat |
  | changes of the mode of one chat | 6 in a minute | `session.mode.set` is answered with `error`; an option of a request that changes the mode is not passed on (`SES-33`) |

### What the service writes to its log

- **SES-26.** An entry of the log about a chat MUST hold its `session_id` and MUST NOT hold its
  title, a text, an answer, an entry of its timeline, or the adapter's id of its session
  ([`LOG-8`](service-log.md)).

## Messages

The exact format of each message is the JSON Schema
[`protocol/schema/crawdad-protocol.schema.json`](../protocol/schema/crawdad-protocol.schema.json).
The messages of answers, tool calls and requests are in
[Conversation with the service](conversation.md#messages).

| `type` | Direction | Fields besides `type` | Meaning |
|---|---|---|---|
| `"session.list"` | client → service | `cursor` (may be absent) | ask for a page of the list of chats (`SES-19`) |
| `"session.list.page"` | service → client | `sessions` (summaries), `next_cursor` (string or `null`) | a page of the list |
| `"session.open"` | client → service | `session_id` | open a chat (`SES-21`) |
| `"session.opened"` | service → client | `session_id`, `draft_id` (only for a new chat, `SES-2`), `summary` | the chat is open for this connection |
| `"session.close"` | client → service | `session_id` | close a chat (`SES-22`) |
| `"session.history"` | client → service | `session_id`, `before` (may be absent) | ask for a page of the timeline (`SES-17`) |
| `"session.history.page"` | service → client | `session_id`, `entries`, `before` (string or `null`) | a page of the timeline; `before` is `null` on the first page of the chat |
| `"session.changed"` | service → client | `summary` | the summary of a chat changed, or a chat was created (`SES-20`) |
| `"session.busy"` | service → client | `session_id` | the session of the chat is held elsewhere; the text was not accepted (`SES-9`) |
| `"user.message"` | client → service | `draft_id` instead of `session_id`, `text`, `mode_id` | the first message of a new chat (`SES-2`, `SES-27`) |
| `"session.mode.set"` | client → service | `session_id`, `mode_id` | change the mode of a chat (`SES-28`) |
| `"settings.new_chat_mode.set"` | client → service | `mode_id` | set the mode of a new chat (`SES-34`) |
| `"settings.changed"` | service → client | `new_chat_mode` | the mode of a new chat changed (`SES-34`, `SES-35`) |

### Summary of a chat

| Field | Value |
|---|---|
| `session_id` | the id of the chat |
| `title` | the title (`SES-6`) |
| `created_at`, `last_turn_at` | times in UTC, as RFC 3339 with `Z` (`SES-7`) |
| `state` | `idle`, `answering`, `waiting` or `interrupted` (`SES-8`) |
| `mode_id` | the id of the mode of the chat (`SES-28`, `SES-32`) |

### Timeline entries

Every entry names what it records in `entry`; the `kind` of a `tool` or `approval` entry is the kind
of the tool call or the request, as in [`agent.tool`](conversation.md). The texts, titles and details
are those the clients were shown.

| `entry` | Fields | What it records |
|---|---|---|
| `user` | `text`, `at` | a text of the owner |
| `agent` | `message_id`, `text`, `end`: `end`, `stopped`, `failed`, `interrupted` or `null` while it is under way, `at` | an answer |
| `tool` | `message_id`, `tool_id`, `kind`, `title`, `status` | a tool call with its last status ([`MSG-15`](conversation.md)) |
| `approval` | `message_id`, `request_id`, `tool_id` (may be absent), `kind`, `title`, `details`, `options`, `outcome` | a request for approval; `outcome` is the `id` of the option chosen, `closed` when it was closed without an answer ([`MSG-17`](conversation.md)), `declined` when the service declined it (`SES-13`, `SES-14`), or `null` while it is open |
| `note` | `note`: `context_lost`, `interrupted`, `no_client` or `device_revoked`, `at` | a note of the service (`UI-24`) |
| `mode` | `mode_id`, `by`: `owner`, `agent` or `reset`, `device` (the name; absent for `reset`), `at` | a change of the mode of the chat (`SES-28`, `SES-33`, `SES-35`) |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `SES-31` | A free mode that does not hide the places of device keys is available when nothing else closes it. | [#204](https://github.com/artemdbondarenko/crawdad/issues/204) |
| `SES-10` | When the computer loses power, up to the last second of the text of the answer under way may be missing. | — |
