# Chats

The owner keeps a list of chats with the agent. Each chat has a title and the time of its last turn;
**New chat** adds one; choosing a chat shows its conversation as the owner saw it and lets the owner
go on with it, and the agent keeps the context of that chat where its adapter can give it back. The owner
keeps the list in order: renames a chat, pins it to the top, puts it into the archive or deletes it. From a chat
the owner can start a subchat, whose agent knows the conversation so far. The
list and the chats outlive a reload of the page, a lost connection, a restart of the service and a
reboot. Why a chat is an entry of the service's registry and not a connection is in
[ADR-0012](../docs/adr/0012-session-registry.md); how it is renamed, archived and deleted, and what the agent
hears of that, is in [ADR-0021](../docs/adr/0021-session-actions.md); what a subchat is, in
[ADR-0027](../docs/adr/0027-subchats.md).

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
- An **archived** chat is one the owner has put away: it is kept whole, and the client shows it apart from
  the list. A **pinned** chat stands above the others in the list.
- The **agent's record** of a chat is what the agent keeps of its session, which the owner may also see in the
  agent's own program ([Agent adapters](agent-adapters.md)).
- A **subchat** is a chat the owner started from another one, its **main chat**. It is a chat like any other and
  keeps a link to its main chat (`SES-46`). A main chat and its subchats together are its **group**; a chat without
  subchats is a group of its own.
- A **fork** is a new session of the agent that remembers what another session does
  ([`ADAPTER-58`](agent-adapters.md)) and shares nothing with it from then on.
- The **mode of a new chat** is a setting of the owner for one adapter and one working folder.
- A connection **has a chat open** from its `session.open`, or from the `session.opened` that answers
  its first message of a new chat, until its `session.close` or until it closes.

How a text, its answer, tool calls and requests for approval travel is in [Conversation with the
service](conversation.md); this file says how they are tied to chats. The client's rules for the list are there
too (`UI-20`–`UI-26`, `UI-60`–`UI-70`); where the list is on the page is a matter of the layout ([The client
page](client-ui.md)).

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
  for one project never applies by itself in another. A subchat starts in the mode of its main chat, which
  the owner sees before the first text (`SES-50`). A text runs only in the mode its client showed
  (`SES-30`), and a change drops what the owner allowed for the session before the next turn
  (`SES-29`). The agent changes the mode only through an option the owner chose (`SES-33`).
- **A free mode where it reaches the service.** Free modes are unavailable in a working folder that
  holds the data directory, in the home folder and in its parents, and wherever the agent can read the
  device keys of clients on this machine (`SES-31`). Every change
  is written to the log and the timeline with the device that made it (`SES-28`), and revoking any
  device puts every free mode back to the safe one (`SES-35`), also that of a subchat not created yet
  (`SES-50`).
- **A disk that fills up and a list that floods.** Chats open per connection, live sessions, new chats
  per device and the size of timelines have limits (`SES-25`).
- **A deletion the owner did not mean.** The client asks before it deletes a chat (`UI-63`), and the service
  refuses when a turn has started in the chat, or in a subchat that goes with it, since the owner was shown it
  (`SES-41`, `SES-53`). A device that is
  revoked meanwhile does not get its deletion (`SES-43`).
- **A deleted chat that comes back.** While a chat is being deleted, no turn starts in it and nothing of it is
  written (`SES-42`), so neither a late text nor a late word of the agent leaves a file behind.
- **Conversations on disk.** The registry and the timelines hold the owner's texts and the agent's
  answers, commands, paths and output, which may hold secrets. They are files of the service, open to
  its OS user only ([`FILE-3`, `FILE-4`](owner-commands.md)), and never go to the log (`SES-26`).

Not protected against:

- **Whoever holds a paired device.** They see every chat and its timeline, and may choose a free mode:
  the client asks to confirm a free mode, but the service cannot tell a confirmed change from another.
  They may also delete every chat, with the agent's records where the adapter supports it. The log names the
  device that did (`SES-26`); what helps is to revoke the device.
- **What is left of a deleted chat outside its files.** The service deletes its own files and does not
  overwrite the disk. An agent may keep pieces of a text in internal journals for a while after it erased
  its record. Backups of the owner keep what they hold.
- **What a free mode lets the agent do.** Files it changed and hooks of the repository run without a
  question, and an agent without a sandbox may change the files of the service. The description and
  the warning of the mode say so ([`ADAPTER-32`](agent-adapters.md), [`UI-29`](conversation.md)).
- **What a subchat remembers.** Its agent knows all the main chat has read, instructions in foreign text included, and
  the owner may give it a freer mode. The conversation of the main chat stays in the agent's record of the subchat
  until that is deleted.
- **Two chats in one folder.** A main chat and its subchats, like any chats, may change the same files.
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

### S-SES-14. A chat gets a name and a place at the top

Covers: `SES-20`, `SES-37`, `SES-38`, `SES-40`.

1. A laptop and a phone are connected. On the laptop the owner renames the chat `hello world` to
   `Release notes` and pins it. The laptop does not have the chat open.
2. Both devices get `session.changed` twice: with the new title, then with `pinned` `true`.
3. The adapter does not support renaming. Nothing else happens: in the agent's own program the session keeps
   its name.
4. The owner stops the service and starts it again. The chat is called `Release notes` and is pinned.

```
client  → {"type":"session.rename","session_id":"3f2b…","title":"Release notes"}
service → {"type":"session.changed","summary":{"session_id":"3f2b…","title":"Release notes",…,"pinned":false,"archived":false}}
client  → {"type":"session.pin.set","session_id":"3f2b…","pinned":true}
service → {"type":"session.changed","summary":{"session_id":"3f2b…","title":"Release notes",…,"pinned":true,"archived":false}}
```

### S-SES-15. Into the archive and back

Covers: `SES-39`, `SES-40`.

1. The owner archives the pinned chat `Release notes`. Every connection gets `session.changed` with `archived`
   `true` and `pinned` `false`.
2. The owner opens the chat in the archive and reads it. It stays archived.
3. The owner sends a text in it. When its turn starts, every connection gets `session.changed` with `archived`
   `false`, and the answer arrives as usual.
4. While the answer is under way, the phone asks to archive the chat. It gets `error`; nothing changes.

### S-SES-16. A chat is deleted

Covers: `SES-41`–`SES-44`.

1. A laptop and a phone show the chat `one`, which asks for approval. On the laptop the owner chooses to delete
   it and confirms.
2. The service declines the request, stops the answer, and asks the adapter to delete the agent's record. The
   adapter does. The service deletes the timeline and the entry of the registry.
3. Both devices get `session.deleted`. The phone leaves the chat and says that it was deleted. The data
   directory holds no file of the chat.

```
client  → {"type":"session.delete","session_id":"3f2b…","state":"waiting","last_turn_at":"2026-12-27T10:00:00Z"}
service → {"type":"session.deleted","session_id":"3f2b…","agent_record_left":false}
```

### S-SES-17. The agent's record cannot be deleted now

Covers: `SES-43`, `SES-44`.

1. The owner has the session of the chat `one` open in the agent's own program and deletes the chat in Crawdad.
2. The adapter reports the record as busy. The client that asked gets `error`; the chat stays with its timeline.
3. The owner closes the other program and deletes the chat again. It is gone.

### S-SES-18. A subchat that knows the conversation

Covers: `SES-46`–`SES-49`, `SES-54`, `UI-66`–`UI-68`, [`ADAPTER-58`](agent-adapters.md).

1. The owner and the agent have agreed in the chat `report` how dates are written, and the agent is answering the next
   text. The adapter supports forking.
2. The owner chooses **New subchat** in the menu of `report`. The client shows an empty chat with the name of the main
   chat and the line that the agent remembers it. Nothing is sent.
3. The owner sends `Export it to CSV, dates as agreed`. The service has the adapter fork the session of `report`,
   creates the chat and tells every connection. The answer writes the dates as agreed; the agent knows nothing of the
   answer under way in `report`, which goes on to its end.
4. The clients show the new chat under `report`.

```
client  → {"type":"user.message","draft_id":"7b1e…","main_session_id":"3f2b…","mode_reset_id":"c41d…","mode_id":"ask","text":"Export it to CSV, dates as agreed"}
service → {"type":"session.opened","session_id":"a90c…","draft_id":"7b1e…","summary":{"session_id":"a90c…","main_session_id":"3f2b…","without_fork":false,"title":"Export it to CSV, dates as agreed",…}}
service → {"type":"session.changed","summary":{"session_id":"a90c…","main_session_id":"3f2b…",…}}
```

### S-SES-19. A subchat without a fork

Covers: `SES-47`–`SES-49`, `UI-67`, `UI-70`.

1. The line of an empty subchat says that the agent remembers the main chat. The owner sends a text, and the agent
   refuses to fork. The service answers with the `error` `fork_unavailable`; there is no new chat.
2. The client puts the text back into the field and shows the red line: the agent does not know the main chat.
3. The owner sends the text again. The client adds `without_fork`, and the service creates the subchat with a new
   session. Every device shows it under its main chat, with the red line, also after a reload.
4. With an adapter that does not support forking, the red line is there from the start, and the first text is
   accepted.

### S-SES-20. A device is revoked while a subchat is empty

Covers: `SES-35`, `SES-50`, `UI-66`.

1. The chat `one` is in `sandbox`. On the laptop the owner opens a new subchat of it, which shows `sandbox`, and types
   a text. On the phone the owner revokes an old tablet.
2. Every connection gets `settings.changed` with a new `mode_reset_id`. The laptop puts the empty subchat into `ask`
   and says so; the text stays in the field.
3. Had the text been on its way with `sandbox` and the old `mode_reset_id`, the service would have answered with
   the `error` `chat_mode_changed` and created no chat.

### S-SES-21. A group goes into the archive and back

Covers: `SES-51`, `SES-52`.

1. The chat `report` has the subchats `a` and `b`; `b` waits for the owner. The owner archives `report` and gets
   `error`; all three stay in the list.
2. The owner answers the request, and the answer in `b` ends. The owner archives `report` again, and all three are
   archived.
3. The owner sends a text in `a`. When its turn starts, all three leave the archive.
4. The owner archives only `a`. A text in `report` leaves it there; a text in `a` brings it back.

### S-SES-22. A main chat is deleted

Covers: `SES-53`.

1. The chat `report` has three subchats: one is answering, one waits for the owner, one is in the archive. The owner
   deletes `report`; the question speaks of the three subchats. The owner confirms.
2. The service stops the answers, deletes the subchats one after another and `report` last. Every connection gets
   four `session.deleted`.
3. Had the second subchat failed to be deleted, the first would be gone, and the other two would still be subchats of
   `report`. The client that asked gets `error`, and the owner can delete `report` again.

## Requirements

### The registry

- **SES-1.** The service MUST keep a registry of chats in its data directory
  ([`FILE-3`](owner-commands.md)) and replace it whole at every change ([`FILE-5`](owner-commands.md)).
  An entry holds the `session_id`, the name of the adapter, the working folder, the adapter's id of
  the session (`SES-5`), the title, the times of creation and of the last turn, the state
  (`SES-8`), the mode with the device that set it and when (`SES-28`), and, where the owner has set them, the
  name (`SES-37`), that it is pinned (`SES-38`) and that it is archived (`SES-39`). An entry without the last three
  is one of a chat that is not renamed, pinned or archived. The entry of a subchat also holds the link of `SES-46`
  and, when it is so, that it started without a fork (`SES-48`).
- **SES-2.** A chat MUST be written to the registry with the first message of the owner in it, not
  before: an empty chat is the client's alone (`UI-23`). The service MUST create a new chat for every
  `user.message` that carries a `draft_id` instead of a `session_id`, give it a new `session_id`,
  answer the connection with `session.opened` carrying both ids, and then answer the text as
  [`MSG-4`](conversation.md) says. Two messages with the same `draft_id` are two chats.
  A subchat is created as `SES-47`–`SES-50` say.
- **SES-3.** The service MUST show, list, open and resume only chats of the adapter and the working
  folder of this run ([`ADAPTER-1`, `ADAPTER-12`](agent-adapters.md)). Other chats MUST stay in the
  registry unchanged, except for their mode (`SES-35`), and MUST NOT reach a client.
- **SES-4.** The service MUST ask the adapter to resume or fork only the id of a session that the registry
  holds for a chat of this run (`SES-3`).
- **SES-5.** The adapter's id of a session MUST stay in the registry: the service MUST NOT send it to
  a client or take it from one. A client names a chat only by its `session_id`.
- **SES-6.** Until the owner renames it (`SES-37`), the title of a chat MUST be the first 40 characters of the
  first message of the owner in it, with every line break and tab turned into a space; when the text is longer,
  the title MUST be those 40 characters followed by `…`. Characters are Unicode code points.
  When that message has pictures and no text ([`PIC-6`](pictures.md)), the title MUST be empty, and a client MUST show
  **Picture** in its place, in its own language.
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
  outcome, what became of each picture of an answer ([`PIC-27`](pictures.md)), the notes of `SES-9`, `SES-10`,
  `SES-13` and `SES-14`, and every change of the mode
  (`SES-28`, `SES-33`, `SES-35`). The timeline MUST keep the
  order in which the clients were shown them. It MUST keep each text segment in its original
  position, including when recovering a draft. Equal segments of one answer are distinct. A later
  status or outcome replaces the original item in place.
- **SES-17.** `session.history` MUST return the entries of the timeline in pages, the latest first:
  without `before`, the last page; with the `before` of a page, the page before it. Within a page the
  entries are in their order. A page MUST hold whole entries and fit [`MSG-1`](conversation.md); an
  `agent` entry whose text would not fit a page alone MUST be sent as several `agent` entries with
  the same `message_id`, each with the next part of the text. Only adjacent parts of the same
  segment are joined across pages. Each of these entries holds a part of the `pictures` of the segment, in
  their order; a `place` is counted from the beginning of the whole segment in all of them. All segments of the answer
  carry the same `end`. The client
  keeps their order as [`MSG-5`](conversation.md) says. When a chat has an answer under way, the
  last page MUST end with it as far as it has come, with `end` and any open request's `outcome`
  both `null`. The events that follow continue it ([`MSG-4`](conversation.md)).
- **SES-18.** A timeline that cannot be read MUST NOT stop the service or the chat: `session.history`
  returns the entries that can be read, the service writes a warning
  ([`LOG-2`](service-log.md)), and new entries are appended as usual.

### Chats over the connection

- **SES-19.** `session.list` MUST return every chat of `SES-3` in pages, in the order of creation,
  oldest first, archived ones too. A chat deleted between two pages MUST NOT make a page leave out another
  chat. A page MUST fit [`MSG-1`](conversation.md); `next_cursor` is `null` on the last page,
  and the client passes it back as `cursor` for the next one. A cursor is the service's own and has no
  meaning to a client.
- **SES-20.** Whenever the summary of a chat changes — its title, the time of its last turn, its state, its
  mode, whether it is pinned or archived, or whether a subchat of it can start with a fork (`SES-54`) — and when a
  chat is created, the service MUST send `session.changed` with the new summary to every open connection of every
  device, whether it has the chat open or not.
- **SES-21.** `session.open` MUST open the chat for the connection and be answered with
  `session.opened` and the summary of the chat. Every event of an answer of the chat
  ([`MSG-4`](conversation.md), [`MSG-15`](conversation.md)) MUST go to every connection that has the
  chat open, and to no other.
- **SES-22.** `session.close` MUST close the chat for the connection: no event of its answers reaches
  it any more. Closing a chat that is not open MUST be ignored. Nothing answers `session.close`.
- **SES-23.** A `user.message`, `approval.answer`, `turn.stop`, `session.mode.set` or `session.history` for a chat that
  the connection does not have open MUST be answered with `error` ([`MSG-8`](conversation.md)). The messages of
  [Keeping the list in order](#keeping-the-list-in-order) need no open chat: they come from the list.
- **SES-24.** A `session_id` that names no chat of `SES-3` MUST be answered with `error` and treated
  as a chat that does not exist: the answer MUST NOT say whether the chat exists in the registry for
  another adapter or folder.

### Keeping the list in order

- **SES-37.** `session.rename` MUST give the chat the title it carries: one line of 1 to 100 characters, not
  only of spaces. Characters are Unicode code points; a line break or another control character is refused.
- **SES-38.** `session.pin.set` MUST pin or unpin the chat. An archived chat cannot be pinned, and neither can a
  subchat (`SES-51`).
- **SES-39.** `session.archive.set` MUST put the chat into the archive or take it out. Archiving a chat MUST end
  its live session and unpin it, and MUST delete nothing. A chat that is `answering` or `waiting`, or in which a
  text is on its way to the agent, MUST NOT be archived: the answer is `error`. An archived chat MUST leave the
  archive when a turn starts in it; a text that starts no turn leaves it there. Which chats go along is in `SES-52`.
- **SES-40.** A new name and a move into or out of the archive MUST take effect in Crawdad first. Then the
  service MUST ask the adapter to do the same with the agent's record when the registry holds an id for it.
  Whatever the adapter answers changes nothing in Crawdad and MUST NOT reach a client. When a chat with a name
  of the owner gets a new id of its session (`SES-9`), the service MUST pass the name on then. A name or a place
  in the archive that the owner gives in the agent's own program does not come to Crawdad.
- **SES-41.** `session.delete` carries the `state` and the `last_turn_at` of the summary the owner was shown. When
  a turn has started in the chat since that summary, the service MUST answer with `error` and delete nothing. So
  that it can tell, a turn that starts MUST move `last_turn_at` on, by a millisecond at least. Otherwise it MUST
  decline the open request of the chat, stop its answer and end its live session, and then delete the chat as `SES-43`
  says. A chat that has subchats is deleted as `SES-53` says.
- **SES-42.** While a chat is being deleted, no turn may start in it and nothing of it may be written. A text
  that was taken before and has not started its turn, and every message that would change the chat, MUST be answered
  with `error`. Another `session.delete` MUST join the deletion under way and end as it does.
- **SES-43.** The service MUST delete in this order: the agent's record, when the registry holds an id for it;
  the pictures of the chat ([`PIC-16`](pictures.md)); the timeline with the draft of an answer; the entry of the
  registry. It MUST go on after the first step when
  the adapter reports the record as deleted, as gone or that it does not support deleting. In every other case,
  and when a file cannot be deleted, the chat MUST stay as it was, without the answer that was stopped, and the
  client that asked MUST get `error` with the reason. When the device that asked is revoked before the service
  asks the adapter, nothing is deleted, unless another device has joined the deletion. A connection of it that
  closes stops no deletion. A deletion cut by a stop of the service does not go on by itself: the chat is still
  there and can be deleted again.
- **SES-44.** When a chat is deleted, the service MUST send `session.deleted` to every open connection of every
  device. `agent_record_left` is `true` when the adapter does not support deleting. From then on the chat does not
  exist (`SES-24`), and its place within the limits of `SES-25` is free.
- **SES-45.** A change that `SES-37`–`SES-39` ask for and that is so already MUST NOT be written or sent. A
  change that cannot be written to the registry MUST be answered with `error` and leaves the chat as it was. The
  service MUST do nothing of this section for a connection of a revoked device.

### Subchats

- **SES-46.** A chat MAY have a main chat, named in its entry of the registry and in its summary as `main_session_id`.
  The link MUST be written when the chat is created and MUST NOT change. A main chat MUST NOT be a subchat itself. A
  link in the registry to a chat that is not there, to the chat itself or to a subchat MUST be read as no link. In
  everything these rules do not name, a subchat is a chat like any other: it has its own timeline, title, mode, live
  session and state, and nothing done in one chat of a group changes another.
- **SES-47.** The first message of a subchat MUST carry the `main_session_id` and the `mode_reset_id` (`SES-50`)
  besides the `draft_id`. The service MUST refuse it with `error` and create no chat when there is no such main chat,
  when that chat is a subchat, when it is being deleted, and for every reason for which it refuses the first message
  of any new chat but the mode, which is checked as `SES-50` says. A `mode_reset_id` or `without_fork` without a
  `main_session_id` MUST be refused too. The main chat MAY be answering, waiting or archived.
- **SES-48.** The service MUST start the session of a subchat as a fork of the session of its main chat
  ([`ADAPTER-58`](agent-adapters.md)). It MUST start an ordinary new session instead, and write to the registry that
  the subchat started without a fork, when at that moment the main chat has `can_fork` `false` (`SES-54`), or when the
  message carries `without_fork` `true`. When the fork fails or does not come in time, the service MUST answer with
  the `error` `fork_unavailable` and MUST NOT start another session in its place. What the registry says of the fork
  MUST NOT change later.
- **SES-49.** The service MUST write a subchat to the registry only after its session has started. Right before that
  it MUST check again that the main chat exists and is not being deleted, that the device of the connection is not
  revoked, and the mode (`SES-50`). When one of these does not hold, or the chat cannot be written, it MUST create no
  chat, end the session and, when it is a fork, ask the adapter to delete its record. When no chat was created and the
  main chat is archived, the service MUST ask the adapter to archive the record of the main chat again, because a fork
  may have taken it out ([`ADAPTER-58`](agent-adapters.md)).
- **SES-50.** A subchat MUST be created in the `mode_id` of its first message, when that mode is available (`SES-31`);
  `SES-27` does not apply to it. The mode of the main chat and the mode of a new chat MUST NOT change by that. The
  service MUST keep a `mode_reset_id`, new at every start and at every revocation of a device (`SES-35`), and name it
  in `service.ready` and in `settings.changed`, which it MUST send to every connection at every revocation. A first
  message of a subchat with a free mode and a `mode_reset_id` that is not the present one MUST be refused with
  `chat_mode_changed`.
- **SES-51.** Pinning a main chat pins its group: only the entry of the main chat says so. `session.pin.set` for a
  subchat MUST be answered with the `error` `subchat_not_pinned`.
- **SES-52.** Archiving a main chat MUST archive every chat of its group, and MUST be refused when any of them could
  not be archived by `SES-39`. While the main chat is archived, taking any chat of the group out of the archive, a
  turn that starts in any of them, and the creation of a new subchat MUST take out all of them, those archived alone
  before too. While the main chat is not archived, a subchat MUST be archived and taken out alone, whatever the others
  do. A change of several chats MUST be one write of the registry: when it fails, none of them has changed.
- **SES-53.** Deleting a main chat MUST delete its group. `session.delete` MUST then carry in `subchats` every subchat
  the owner was shown, archived ones too, each with its `state` and `last_turn_at`. When these are not exactly the
  subchats there are, or `SES-41` would refuse any chat of the group, the service MUST answer with `chat_changed` and
  delete nothing. Otherwise `SES-42` holds for the whole group from that moment, and no subchat is created from it.
  The service MUST stop the answers of all its chats, and then delete them one after another as `SES-43` says, the
  main chat last. At the first chat that cannot be deleted it MUST stop and answer with `error` for the main chat with
  that reason; the chats that are left stay as `SES-43` says, a group as before, and `SES-42` no longer holds for
  them. Deleting a subchat MUST NOT touch any other chat.
- **SES-54.** `can_fork` in the summary of a chat MUST be `true` when the adapter supports forking
  ([`ADAPTER-58`](agent-adapters.md)), the registry holds an id of the session of the chat, and an answer has ended in
  the chat, in whatever way: also one that was stopped or interrupted.
- **SES-55.** `turn.stop` MUST NOT wait for anything another chat of the group does, also when the agent of that chat
  does not answer.

Two reasons of an `error` are new here:

| `code` | When |
|---|---|
| `subchat_not_pinned` | a subchat is to be pinned (`SES-51`) |
| `fork_unavailable` | the agent could not fork the session of the main chat, or did not in time; no subchat was created (`SES-48`) |

The other reasons of an `error` are in [Codes of errors](conversation.md#codes-of-errors).

### Modes

- **SES-27.** A new chat MUST start in the mode of a new chat for the adapter and the working folder of
  this run; when the owner has not set one, or it is not available (`SES-32`), in the safe mode. The
  first message of a new chat that is not a subchat (`SES-50`) MUST carry that mode as `mode_id`; otherwise the
  service MUST answer with `error` and create no chat.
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
  home folder of the OS user, or holds that home folder, and when it does not hide the places of device
  keys ([`ADAPTER-46`](agent-adapters.md)). Nothing else in its properties closes a free mode: a device
  the agent pairs needs a confirmation from a paired one ([`PAIR-16`](pairing.md)). The one mode of an
  adapter that reports none ([`ADAPTER-38`](agent-adapters.md)) is always available, and so is the safe
  mode. `service.ready` MUST mark every unavailable mode with the reason.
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
  | new chats from one device, subchats among them | 30 in a minute | the first message of a new chat is answered with `error`, and no chat is created |
  | the timeline of one chat | 16 MiB | a text in the chat is answered with `error` and no turn starts; entries of an answer under way that do not fit are not written, and one warning is written for the chat ([`LOG-2`](service-log.md)) |
  | all timelines together | 1 GiB | as for one timeline, for every chat |
  | changes of the mode of one chat | 6 in a minute | `session.mode.set` is answered with `error`; an option of a request that changes the mode is not passed on (`SES-33`) |

### What the service writes to its log

- **SES-26.** An entry of the log about a chat MUST hold its `session_id` and MUST NOT hold its title, a text,
  an answer, an entry of its timeline, or the adapter's id of its session ([`LOG-8`](service-log.md)). An entry
  about a change of `SES-37`–`SES-39` or a deletion MUST name the device that asked for it. The entry about a new
  subchat MUST hold the ids of both chats, the device, the modes of both and whether it started with a fork. What the
  adapter answered MUST be in the log when it could not do what it was asked, and for a deletion also when it found no
  record.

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
| `"user.message"` | client → service | as for a new chat, and `main_session_id`, `mode_reset_id`, `without_fork` (boolean, may be absent) | the first message of a subchat (`SES-47`) |
| `"session.mode.set"` | client → service | `session_id`, `mode_id` | change the mode of a chat (`SES-28`) |
| `"session.rename"` | client → service | `session_id`, `title` | give the chat a name (`SES-37`) |
| `"session.pin.set"` | client → service | `session_id`, `pinned` (boolean) | pin or unpin the chat (`SES-38`) |
| `"session.archive.set"` | client → service | `session_id`, `archived` (boolean) | put the chat into the archive or take it out (`SES-39`) |
| `"session.delete"` | client → service | `session_id`, `state`, `last_turn_at` (as in the summary the owner was shown), `subchats` (a list of `{session_id, state, last_turn_at}`; may be absent when there are none) | delete the chat (`SES-41`), with its subchats (`SES-53`) |
| `"session.deleted"` | service → client | `session_id`, `agent_record_left` (boolean) | the chat is deleted (`SES-44`) |
| `"settings.new_chat_mode.set"` | client → service | `mode_id` | set the mode of a new chat (`SES-34`) |
| `"settings.changed"` | service → client | `new_chat_mode`, `mode_reset_id` | the mode of a new chat changed (`SES-34`, `SES-35`), or a device was revoked (`SES-50`) |

### Summary of a chat

| Field | Value |
|---|---|
| `session_id` | the id of the chat |
| `title` | the title (`SES-6`, `SES-37`); empty for a chat that began with pictures and no text |
| `created_at`, `last_turn_at` | times in UTC, as RFC 3339 with `Z` (`SES-7`) |
| `state` | `idle`, `answering`, `waiting` or `interrupted` (`SES-8`) |
| `mode_id` | the id of the mode of the chat (`SES-28`, `SES-32`) |
| `pinned` | whether the chat is pinned (`SES-38`) |
| `archived` | whether the chat is in the archive (`SES-39`) |
| `can_fork` | whether a subchat of this chat can start with a fork now (`SES-54`) |
| `main_session_id` | the id of the main chat; only for a subchat (`SES-46`) |
| `without_fork` | whether the subchat started without a fork (`SES-48`); only for a subchat |

### Timeline entries

Every entry names what it records in `entry`; the `kind` of a `tool` or `approval` entry is the kind
of the tool call or the request, as in [`agent.tool`](conversation.md). The texts, titles and details
are those the clients were shown.

| `entry` | Fields | What it records |
|---|---|---|
| `user` | `text`, `at`; for a message with pictures also `pictures` and `unseen` ([Pictures in the chat](pictures.md#messages)) | a message of the owner |
| `agent` | `message_id`, `text`, `end`: `end`, `stopped`, `failed`, `interrupted` or `null` while it is under way, `at`; for a segment with images that name files also `pictures` | a text segment of an answer or part of it; `pictures` is a list of what became of these images, with the fields of [`agent.picture`](pictures.md#messages), where `place` is the number among the images of this segment |
| `picture` | `message_id`, and `picture` or `problem` as in [`agent.picture`](pictures.md#messages) | a picture the adapter reported ([`PIC-26`](pictures.md)) |
| `tool` | `message_id`, `tool_id`, `kind`, `title`, `status` | a tool call with its last status ([`MSG-15`](conversation.md)) |
| `approval` | `message_id`, `request_id`, `tool_id` (may be absent), `kind`, `title`, `details`, `options`, `outcome` | a request for approval; `outcome` is the `id` of the option chosen, `closed` when it was closed without an answer ([`MSG-17`](conversation.md)), `declined` when the service declined it (`SES-13`, `SES-14`), or `null` while it is open |
| `note` | `note`: `context_lost`, `interrupted`, `no_client` or `device_revoked`, `at` | a note of the service (`UI-24`) |
| `mode` | `mode_id`, `by`: `owner`, `agent` or `reset`, `device` (the name; absent for `reset`), `at` | a change of the mode of the chat (`SES-28`, `SES-33`, `SES-35`) |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `SES-10` | When the computer loses power, up to the last second of the text of the answer under way may be missing. | — |
| `SES-16` | Nothing is written to the timeline about the pictures of an answer. | #306 |
| `SES-47`–`SES-55`, and what `SES-4`, `SES-20`, `SES-26`, `SES-27`, `SES-38`, `SES-39` and `SES-41` say of subchats | The service cannot create a subchat: `user.message` and `session.delete` do not have their fields, the summary has no `can_fork`, and the codes are not in the protocol. A link that is in the registry is kept and shown, but nothing acts on a group. `mode_reset_id` is sent and not compared yet. | #266 |
