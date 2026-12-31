# Conversation with the service

The owner opens the client in a browser, sends a text and sees the agent's answer arrive part by
part, with the tools the agent calls on the way. When the agent asks to run a command or change
files, the owner allows or declines it from the client, and can stop an answer under way. When a new
device is being paired, the client of every paired device that is connected asks the owner to
confirm it ([Pairing](pairing.md)), and tells when a device was paired. The owner
keeps a list of chats, goes from one to another and starts a new one with **New chat**; how chats are
kept is in [Chats](sessions.md). The agent is the one the owner chose with `--agent`
([Agent adapters](agent-adapters.md)); the scenarios here use the **fake agent** built into the
service (see [Fake agent](#fake-agent)).

Areas of this file: `HTTP` (what a port serves), `WS` (the WebSocket handshake), `MSG` (the
messages of the conversation and the life of a connection), `UI` (what the client shows), `FAKE`
(the fake agent).

## What this protects against

The service runs an agent that changes code and runs programs, so a connection to it is a way to run
code on the owner's machine. The handshake rules (`WS-1`–`WS-4`) stop a web page from another
origin from talking to the service through the owner's browser, including a page that points its
own host name at the service's address (DNS rebinding). The device key (`WS-5`) keeps out everyone
who has not paired — another user of the same computer, another device in the network — and
revoking a device (`MSG-14`) cuts it off at once. A new device gets its key only when a connected
client of a paired device confirms it (`MSG-22`, `MSG-23`); the request shows the fields the new
device brought only as text, apart from the address the service saw (`UI-52`), so a crafted browser
cannot pass itself off as another device or address. The page itself is protected too: a strict
content security policy and other headers (`HTTP-3`) keep foreign scripts, frames and leaks of the
address out, and nothing the agent sends is ever read as HTML (`UI-11`), so an answer that contains
markup cannot run in the page that holds the owner's connection.

A request for approval is how a client lets the agent run code or change files on the owner's
machine ([ADR-0009](../docs/adr/0009-approvals-and-tool-events.md)). Only a connection that has the
chat open and was sent the request can answer it (`MSG-17`), and it is never allowed by the service on
its own: the agent waits for the owner as long as a client of the owner is connected (`MSG-19`). A request shows what it is
about as text (`UI-11`), and says when what it shows was cut (`MSG-16`), so the owner does not allow
more than they see. For the same reason the client shows all of the details before the buttons, with
their size first, and turns long runs of blank lines or blank characters and the characters that
change the direction of text into visible marks (`UI-12`): details cannot push part of a command out
of sight or show it in another order. The owner’s messages have a distinct border. Notices and errors have labels
outside the agent's text (`UI-19`), so an answer cannot pass itself off as the owner's message or a
notice of the client. Code the owner copies out of an answer is shown for what it is: invisible characters
are marks (`UI-46`), a block says how many lines it copies and a cut one that it is incomplete (`UI-47`), and
the work spent on showing code is bounded, so that code cannot keep the page from answering (`UI-45`).
When the last client of the owner is gone, nothing stays allowed: every open
request is declined and every answer stopped ([`SES-13`](sessions.md)).

A free mode, in which the agent does more without asking, is never chosen by a click alone: the client
shows what the mode lets go without asking and asks to confirm it with a warning (`UI-29`), also when
the agent proposes it in a request (`UI-31`).

Not protected against: a paired device is the owner's. Whoever holds its key can allow what the
agent asks, and choose a free mode without the confirmation of the client. The agent cannot read the key
from the places where clients on the machine of the service keep it
([`ADAPTER-46`](agent-adapters.md)), and the client says when the agent of a chat can (`UI-55`); a key
kept anywhere else, or carried away from there, is not protected. Code the owner copies and runs
is not checked by anyone: a terminal may run every line of a pasted text at once, before the owner has read it
there.

The agent does not work in a folder before the owner trusts it: the client asks first and shows what the
agent reads there (`UI-34`–`UI-36`, [Trust in the working folder](folder-trust.md)).

How a device is paired is in
[Pairing and the device key](pairing.md); where the service listens, and how the network address is
protected, is in [Addresses and TLS](network.md).

## Scenarios

### S-MSG-1. A conversation

Covers: `NET-1`, `NET-4`, `HTTP-1`, `WS-1`, `WS-2`, `WS-5`, `MSG-1`–`MSG-6`, `UI-1`–`UI-4`,
`FAKE-1`, `FAKE-2`.

1. The owner starts the service with `--agent fake`. It prints the address to open:
   `http://127.0.0.1:8460/`.
2. The owner opens that address in a browser paired there (see `S-PAIR-1` in
   [Pairing](pairing.md)). The service serves the client from the same port; the client connects to
   the service over WebSocket with its device key, shows that it is connected, and shows an empty
   chat.
3. The owner types `hello world` and sends it. Input is disabled until the answer is complete.
4. The answer appears under the sent text, growing as its parts arrive, and becomes one message:
   `You said: hello world`.
5. When the answer is complete, the client accepts input again.

Exchange over the WebSocket (asking for the list of chats is left out, see
[`S-SES-1`](sessions.md)):

```
service → {"type":"service.ready","can_stop":false,"markdown_version":"1.0","modes":[…],"new_chat_mode":"ask","folder_trusted":true}
client  → {"type":"user.message","draft_id":"5d0c41a7","text":"hello world","mode_id":"ask"}
service → {"type":"session.opened","session_id":"3f2b9c1e","draft_id":"5d0c41a7","summary":{…}}
service → {"type":"agent.message.start","session_id":"3f2b9c1e","message_id":"m1"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m1","text":"You"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m1","text":" said:"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m1","text":" hello"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m1","text":" world"}
service → {"type":"agent.message.end","session_id":"3f2b9c1e","message_id":"m1"}
```

### S-MSG-2. A message the service does not accept

Covers: `MSG-7`, `MSG-8`.

1. A client connected as in `S-MSG-1` sends a `user.message` with an empty `text`.
2. The service answers with `error` carrying the `session_id` of the chat. No agent answer
   starts.
3. The connection stays open: the next valid `user.message` gets an answer as in `S-MSG-1`.

### S-MSG-3. A long pause

Covers: `MSG-12`, `MSG-13`.

1. A client is connected as in `S-MSG-1`. The owner sends nothing for ten minutes.
2. The service pings the client every 30 seconds; the browser answers by itself. The connection
   stays open, and the next text gets an answer in the same chat.
3. The owner's phone leaves the network without closing the connection. About 90 seconds later the
   service closes that connection.

```
client  → {"type":"user.message","session_id":"3f2b9c1e","text":"","mode_id":"ask"}
service → {"type":"error","session_id":"3f2b9c1e","code":"invalid_message","message":"…"}
```

### S-WS-1. A page from another origin

Covers: `WS-1`–`WS-4`, `UI-1`.

1. The service runs on `127.0.0.1:8460`.
2. The owner opens `http://localhost:8460/` instead of the printed address. The page loads, but its
   WebSocket handshake carries `Origin: http://localhost:8460` and `Host: localhost:8460`.
3. The device check and the handshake are refused with `403`; the WebSocket gets no upgrade, no
   session is opened, and the refusal is written to the service log. The agent is not reached.
4. The client says that the page must be opened at the address the service prints, and does not
   retry.

### S-WS-2. A connection without a key

Covers: `WS-5`, `WS-6`.

1. A process of another OS user on the same computer opens a WebSocket to `127.0.0.1:8460` with the
   right `Origin` and `Host`, but without a device key — or with a made-up one, or with a key paired
   on the other address.
2. The service answers `401` without the upgrade, opens no session and writes the refusal, with the
   address it came from, to its log. The agent is not reached.

### S-WS-3. A foreign site in the owner's browser

Covers: `WS-1`–`WS-4`.

1. The owner's browser is paired on `http://127.0.0.1:8460/`, and the client is connected.
2. In another tab the owner opens a foreign site, `https://evil.example/`. Its script opens a
   WebSocket to `ws://127.0.0.1:8460/ws`. The handshake carries `Origin: https://evil.example`; the
   service answers `403` without the upgrade and writes the refusal to its log.
3. The site then points its own name, `evil.example`, at `127.0.0.1` and opens
   `ws://evil.example:8460/ws` from a page served under that name (DNS rebinding). Now `Origin` and
   `Host` agree with each other, but `Host: evil.example:8460` is not the site of the address; the
   handshake is refused with `403` the same way. The same holds for a name pointed at the network
   address.
4. The site never reaches the agent. The owner's client keeps working in its own tab.

### S-MSG-4. Revoking a device

Covers: `MSG-11`, `MSG-14`, `UI-8`.

1. A laptop is paired as `laptop`; its client is open in two tabs. A phone is connected too.
2. The owner revokes `laptop` on the service machine.
3. Both tabs of the laptop are closed at once with the code `4001`. Each shows
   **This device was unpaired** and the pairing screen, and makes no further attempts to connect.
4. The phone keeps working.
5. When the laptop's page is reloaded, `GET /device` answers `401`, and the pairing screen is shown.

### S-MSG-5. The owner allows a tool call

Covers: `MSG-15`–`MSG-17`, `UI-2`, `UI-12`–`UI-14`, `FAKE-5`, `FAKE-6`.

1. A client is connected as in `S-MSG-1`. The owner sends `approve: hello`.
2. An answer starts. The client shows the request with its title, details and two working buttons,
   **Allow** and **Decline**. Below it, expanding **Running a command** reveals `echo hello`
   and its status. Input stays disabled.
3. The owner presses **Allow**. The buttons of the request are disabled, and **Allow** is shown as
   chosen.
4. The command summary shows success, and the answer `You said: hello` arrives as in `S-MSG-1`.

```
client  → {"type":"user.message","session_id":"3f2b9c1e","text":"approve: hello","mode_id":"ask"}
service → {"type":"agent.message.start","session_id":"3f2b9c1e","message_id":"m2"}
service → {"type":"agent.tool","session_id":"3f2b9c1e","message_id":"m2","tool_id":"t1","kind":"execute","title":"echo hello","status":"running"}
service → {"type":"agent.approval.request","session_id":"3f2b9c1e","message_id":"m2","request_id":"r1","tool_id":"t1","kind":"execute","title":"Run echo hello","details":"The fake agent asks to run: echo hello","options":[{"id":"allow","label":"Allow","kind":"allow_once"},{"id":"decline","label":"Decline","kind":"reject_once"}]}
client  → {"type":"approval.answer","session_id":"3f2b9c1e","request_id":"r1","option_id":"allow"}
service → {"type":"agent.tool","session_id":"3f2b9c1e","message_id":"m2","tool_id":"t1","kind":"execute","title":"echo hello","status":"done"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m2","text":"You"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m2","text":" said:"}
service → {"type":"agent.message.delta","session_id":"3f2b9c1e","message_id":"m2","text":" hello"}
service → {"type":"agent.message.end","session_id":"3f2b9c1e","message_id":"m2"}
```

### S-MSG-6. The owner declines

Covers: `MSG-15`, `MSG-17`, `UI-13`, `FAKE-5`, `FAKE-6`.

1. A client is connected as in `S-MSG-1`. The owner sends `approve: rm -rf build`.
2. The request is shown as in `S-MSG-5`. The owner presses **Decline**.
3. The command summary shows a decline, and the answer is `Declined: rm -rf build`.

### S-MSG-7. The owner stops the answer

Covers: `MSG-18`, `MSG-20`, `UI-13`, `UI-15`, `FAKE-7`.

1. A client is connected as in `S-MSG-1`. Its `service.ready` said that the agent can stop an
   answer, so while an answer is under way the client shows **Stop**.
2. The owner sends `approve: hello`, and the request is shown as in `S-MSG-5`.
3. The owner presses **Stop** instead of an option. The request closes, its buttons are disabled,
   and the answer ends, marked **Stopped**. Input is accepted again.
4. The next text gets an answer in the same chat.

```
service → {"type":"service.ready","can_stop":true,"markdown_version":"1.0","modes":[…],"new_chat_mode":"ask","folder_trusted":true}
…
client  → {"type":"turn.stop","session_id":"3f2b9c1e"}
service → {"type":"agent.approval.closed","session_id":"3f2b9c1e","message_id":"m2","request_id":"r1"}
service → {"type":"agent.tool","session_id":"3f2b9c1e","message_id":"m2","tool_id":"t1","kind":"execute","title":"echo hello","status":"declined"}
service → {"type":"agent.message.stopped","session_id":"3f2b9c1e","message_id":"m2"}
```

### S-MSG-8. A tool call declined without asking

Covers: `MSG-15`, `MSG-21`, `UI-14`, `FAKE-8`, `LOG-8`.

1. A client is connected as in `S-MSG-1`. The owner sends `refuse: curl example.com`.
2. The owner expands the declined command summary and sees `curl example.com`, declined; no request is shown.
   The answer is `Declined: curl example.com`.
3. The service log gets an INFO entry that the agent declined a tool call of the kind `execute`
   without asking, with the session. It holds neither the command nor its title.

### S-MSG-9. An answer to a request that is gone

Covers: `MSG-8`, `MSG-17`.

1. A client is connected as in `S-MSG-1`. A request `r1` was shown and answered.
2. The client sends `approval.answer` for `r1` again. The service ignores it: nothing reaches the
   agent, and no `error` is sent.
3. The client sends `approval.answer` for `r9`, a request this connection was never sent. The
   service answers with `error`, and the connection stays open.

### S-MSG-10. Confirming a new device

Covers: `MSG-22`–`MSG-25`, `UI-52`–`UI-54`.

1. The owner's laptop and work computer are paired, and the client of each is open. A phone enters a
   code and waits for a confirmation ([`S-PAIR-7`](pairing.md)).
2. Both clients get `pairing.request` and show it: the name `phone`, the address the phone came
   from on a line of its own, the phone's `User-Agent`, the check value `KXRT` and the time left,
   with **Confirm** and **Decline**.
3. The owner compares `KXRT` with the phone's screen and presses **Confirm** on the laptop. The
   phone is paired.
4. Both clients get `pairing.closed` with `confirmed` and `laptop`; the work computer closes its
   request with **Confirmed on laptop**. Both then get `pairing.notice` and show that `phone` was
   paired from that address, and when.
5. A moment later the work computer sends `pairing.answer` for the same request, which the owner
   pressed before its request closed. The service answers with `error`; the client says that the
   request is closed already, and nothing changes.

```
service → client  {"type":"pairing.request","request_id":"p7Hk…","name":"phone","address":"100.101.102.104","user_agent":"Mozilla/5.0 (Linux; Android 15) …","check":"KXRT","expires_in":281}
client → service  {"type":"pairing.answer","request_id":"p7Hk…","confirm":true}
service → client  {"type":"pairing.closed","request_id":"p7Hk…","outcome":"confirmed","device":"laptop"}
service → client  {"type":"pairing.notice","name":"phone","address":"100.101.102.104","at":"2026-12-22T10:15:30Z"}
```

### S-MSG-11. Who gets a request

Covers: `MSG-22`, `MSG-24`, `UI-53`.

1. The laptop is paired, but its client is closed. A phone enters a code and waits.
2. The owner opens the client on the laptop. It gets no request: a request goes only to connections
   open when the wait started, also when a client only reconnects. The wait ends when the term is over
   ([`S-PAIR-9`](pairing.md)).
3. In another run the laptop's client is open and shows a request. The term ends; the client gets
   `pairing.closed` with `expired` and closes the request with **Time ran out**. When the phone's page
   is reloaded instead, it closes the request with **The new device left**.
4. In another run the laptop is the only active device and is revoked while the phone waits. Its
   connections are closed (`MSG-14`), and the wait ends at once: the phone gets
   `403 {"error":"not_confirmed"}`. An answer that the laptop sent at that moment does not count.

### S-UI-1. The service stops and comes back

Covers: `UI-5`, `UI-9`, `UI-24`, `MSG-11`, [`SES-10`](sessions.md).

1. A client is connected as in `S-MSG-1`; an answer is arriving.
2. The owner stops the service. The answer stops growing and is marked **Interrupted**.
3. The client shows that the connection is lost and no longer accepts input. It does not say that
   the device was unpaired.
4. The client keeps trying to reach the service, waiting longer between attempts.
5. The owner starts the service again. The client's next attempt finds its key still valid and
   connects; no code is asked.
6. The client asks for the list of chats again and opens the chat it showed. The chat is shown from
   its timeline: the answer as far as it had come, marked **Interrupted**, and below it the notice
   **The answer was interrupted when the service stopped.** The client accepts input again once the
   chat is open.

### S-UI-2. Spaces around the text

Covers: `UI-6`.

1. A client is connected as in `S-MSG-1`.
2. The owner types `   ` (only spaces) and presses Send. Nothing is sent; the field keeps its
   content.
3. The owner types `  hello  ` and sends it. The client sends `hello`, and the answer is
   `You said: hello`.

### S-UI-3. Markup in an answer

Covers: `UI-11`, `UI-17`, `UI-19`, `FAKE-5`.

1. A client is connected as in `S-MSG-1`.
2. The owner sends `<img src=x onerror=alert(1)>`.
3. The answer is shown literally as `You said: <img src=x onerror=alert(1)>`: no image is loaded
   and no script runs. The same holds for the `message` of an `error`.
4. The owner sends `approve: <b>x</b>`. The title of the tool call, the title and the details of the
   request and the labels of its buttons are shown literally too.
5. The owner sends a text of three lines: `x`, `You` and
   `The agent does not remember the messages above.` The answer is one
   entry with its lines as sent. No author label appears. No notice appears.

### S-UI-4. New chat during an answer

Covers: `UI-16`, `UI-18`, `UI-23`, [`SES-12`](sessions.md).

1. A client is connected as in `S-MSG-1`. The owner sends `approve: hello`; the request is shown as
   in `S-MSG-5`, and the owner has typed a new text that is not sent yet.
2. The owner presses **New chat**. Nothing is asked, and the page is not loaded again. The client
   shows an empty chat with an empty text field.
3. Nothing is stopped: the request stays open, and in the list the earlier chat is marked as waiting
   for the owner. The owner can go back to it and answer the request.
4. The owner presses **New chat** again. The empty chat stays as it is; no second one is added.
5. The owner sends `hello` in the empty chat. A new chat is created ([`S-SES-1`](sessions.md)); the
   agent does not remember the messages of the earlier chat.

```
client  → {"type":"user.message","session_id":"3f2b9c1e","text":"approve: hello","mode_id":"ask"}
service → {"type":"agent.message.start","session_id":"3f2b9c1e","message_id":"m2"}
service → {"type":"agent.approval.request","session_id":"3f2b9c1e","message_id":"m2","request_id":"r1",…}
service → {"type":"session.changed","summary":{"session_id":"3f2b9c1e",…,"state":"waiting"}}
          (New chat: nothing is sent)
client  → {"type":"user.message","draft_id":"77e0a2b4","text":"hello","mode_id":"ask"}
service → {"type":"session.opened","session_id":"9a41d7c0","draft_id":"77e0a2b4","summary":{…}}
```

### S-UI-5. Details that try to hide

Covers: `UI-12`, `FAKE-5`.

1. A client is connected as in `S-MSG-1`. The owner sends a text of `approve: ls`, 101 line breaks
   and `rm -rf ~`.
2. The request is shown inside the answer. Its first line, above the title, is
   **Details: 102 lines, 144 characters**. The details show
   `The fake agent asks to run: echo ls`, then one line with the mark `⏎ ×101`, then `rm -rf ~`.
   The buttons come after them.
3. Nothing in the details has to be scrolled to be seen.

### S-UI-6. A request at the end of a long answer

Covers: `UI-15`, `UI-38`, `UI-39`, `UI-41`.

1. The owner sends a text. The page goes to the end of the conversation and follows the answer; **Stop** is in the
   place of **Send**.
2. The agent asks to run a command. The request appears at the end, on a background of its own. The
   owner was about to click there: a click in the first moment does nothing.
3. The request is higher than the window. The owner scrolls up to its beginning, and the page stays where it is.
4. The owner reads the details, scrolls down and presses **Allow**. It is sent at once.
5. The owner scrolls up to read an earlier message while the answer goes on. The page does not move.

### S-UI-7. Code in an answer

Covers: `UI-43`–`UI-45`, `UI-47`–`UI-49`, `UI-51`.

1. A client is connected as in `S-MSG-1`. The owner sends a line `Look:` and, under it, a fenced block that names
   `java` and has 134 lines.
2. The owner's text and the answer each show the code in an area with the header **Java** and
   **Copy 134 lines**. The first 20 lines are in sight with their numbers, and under them
   **Show all 134 lines**.
3. The owner unfolds the block in the answer, scrolls down in it and presses the strip at its left edge. The block
   is folded again, and its beginning is in sight.
4. The owner chooses **Plain text** in the header: the colours go, the code stays.
5. The owner presses the button to copy. It says **Copied**, and the clipboard holds the 134 lines without the
   word `java` and without the numbers.

### S-UI-8. Code with invisible characters

Covers: `UI-44`, `UI-46`, `UI-47`.

1. The owner sends a line `Look:` and a fenced block that names `rust` and holds `let a` + U+200B + ` = 1;` and
   two blank lines.
2. The header shows `rust`, and the code has no colours. It reads `let a⟨U+200B⟩ = 1;`, with the mark in a colour of
   its own, and **⏎ ×2** under it. **Copy 1 line** carries a red exclamation mark.
3. The owner moves the pointer to the words of the button, and nothing appears. On the exclamation mark, an
   explanation says that the code has one invisible character.
4. The owner presses the button. The clipboard holds the line with U+200B in its place and no blank lines after it.

### S-UI-9. An answer longer than a page of the timeline

Covers: `UI-50`.

1. The last answer of a chat has 150 KB of text, so its timeline sends it in several parts.
2. The owner opens the chat. In place of the text it says **Loading the beginning of this answer…**; then the
   whole answer is shown at once, with its blocks of code in their right borders.

### S-UI-10. Reading a long answer

Covers: `UI-56`, `UI-57`, `UI-58`, `UI-59`.

1. The owner asks a question that takes three lines. As the answer grows, the question scrolls out of sight.
2. The first two lines of the question stay at the top of the conversation, with an ellipsis and **Expand**.
3. The owner presses **Expand**, reads the whole question and closes the window. The same part of the answer
   is still in sight.
4. The owner scrolls up through a request for approval. The request and its buttons scroll in the
   space below the pinned question.
5. The owner presses the pinned text. The conversation scrolls to the original question and the copy disappears.

### S-UI-11. Text between commands

Covers: `UI-3`, `UI-14`, `UI-33`, `UI-38`, `UI-39`.

1. The agent writes "Checking", runs a tool and writes "Done". A collapsed command list appears
   after both segments. The heading describes the current action.
2. A second command starts after the first finishes. The heading describes the new action.
   The owner expands the list to see the first command. The list stays open as the second finishes.
3. The agent asks to save a file. The owner can answer with the list closed. A mode change appears
   inline as a notice. The explanations keep their original appearance throughout.
4. The owner reopens the chat. The list starts closed and shows the count and outcome. Expanding
   it shows both commands in order.

### S-UI-12. A folded group

Covers: `UI-60`, `UI-66`–`UI-69`.

1. The chat `report` has two subchats: one is answering, one waits for the owner. The owner folds the group on the
   laptop. `report` shows **1 waiting for you** and **1 answering…**. On the phone the group stays unfolded.
2. The chat `letters` has a later turn than all of them. The list is sorted by the last turn, with **Waiting for me**
   on: the whole group stands above `letters`.
3. The owner chooses **New subchat** in the menu of `report` and sends a text. The group unfolds, and the new subchat
   is the first one in it.
4. In the subchat the owner presses the title of `report` above the conversation, and `report` is shown.

### S-HTTP-1. The page in a foreign frame

Covers: `HTTP-3`.

1. A foreign site embeds `http://127.0.0.1:8460/` in a frame.
2. The browser refuses to show the page in the frame; the foreign site cannot overlay it or make the
   owner click on it.

## Requirements

### What the port serves

- **HTTP-1.** Each address of the service ([`NET-1`, `NET-2`](network.md)) MUST serve everything on
  its one port:

  | Request | Answer |
  |---|---|
  | `GET /`, `GET /index.html` | the client page |
  | `GET /assets/<file>` | a file of the client, such as the CSS file of the page (`HTTP-4`) |
  | `GET /ui/<path>` | a file of the active UI package, see [`UIPKG-4`](client-ui.md) |
  | `GET /ws` with a WebSocket upgrade | the WebSocket of the conversation, see `WS-1`–`WS-6` |
  | `POST /pair`, `GET /device` | pairing and the device check, see [Pairing](pairing.md) |
  | `POST /speech`, `PUT /speech/<id>`, `DELETE /speech/<id>` | recognizing dictated text, see [Voice input](voice-input.md) |
  | `PUT /pictures/<id>`, `GET /pictures/<session_id>/<id>` | the pictures of messages, see [Pictures in the chat](pictures.md) |
  | anything else, including `GET /ws` without an upgrade | `404` |

- **HTTP-2.** A directory, such as `GET /assets/`, MUST be answered with `403` and no listing;
  `GET /assets` MUST redirect to `/assets/`.
- **HTTP-3.** Every HTTP answer of the service — the page, its files, `/pair`, `/device`, `/speech`,
  `/pictures` and errors such as `404` — MUST carry these headers; only the answer to a WebSocket handshake MAY
  lack them:

  | Header | Value |
  |---|---|
  | `Content-Security-Policy` | `default-src 'self'; script-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'` |
  | `X-Content-Type-Options` | `nosniff` |
  | `Referrer-Policy` | `no-referrer` |
  | `Cross-Origin-Opener-Policy` | `same-origin` |

- **HTTP-4.** The client page MUST work under that policy: it MUST have no inline script, inline
  style or event handler attribute, and MUST load nothing from another origin. Its styles MUST come
  in CSS files of the client under `/assets/` and of the UI package under `/ui/`
  ([Client page](client-ui.md)), served with `Content-Type: text/css`.
- **HTTP-5.** Every `GET` — the page, `/assets/`, `/ui/` and `/device` — MUST be answered with `403`
  when its `Host` does not match the site of the address as `WS-1` and `WS-3` say, or when it has an
  `Origin` that does not match as `WS-2` says; a request without `Origin` is not refused for that.
  The refusal MUST be written as a WARNING ([`LOG-5`](service-log.md)).

### Handshake

- **WS-1.** The `Host` header of the handshake MUST equal the `Host` of the site of the address
  the request arrived on ([`NET-9`](network.md)), such as `127.0.0.1:8460`.
- **WS-2.** The `Origin` header of the handshake MUST equal the `Origin` of that site, such as
  `http://127.0.0.1:8460`.
- **WS-3.** Letter case MUST be ignored when comparing these headers, and nothing else: other names
  of the same machine do not match. With the service on `127.0.0.1`, a page opened as
  `http://localhost:8460/` is refused; the owner opens the address the service prints.
- **WS-4.** When a header does not match, the service MUST answer `403` without the upgrade, MUST
  NOT open a session or reach the agent, and MUST write the refusal to its log, aggregated as
  [`LOG-5`](service-log.md) says.
- **WS-5.** After the headers, the handshake MUST carry a key of an active device paired on this
  address, in the key cookie ([`KEY-2`, `KEY-4`, `KEY-7`](pairing.md)). Otherwise the service MUST
  answer `401` without the upgrade, MUST NOT open a session or reach the agent, and MUST write the
  refusal to its log with the address it came from, but never the key, aggregated as
  [`LOG-5`](service-log.md) says.
- **WS-6.** A browser cannot see why a handshake was refused, so the client MUST NOT rely on the
  `401` or `403` of the handshake; it learns whether its key works from `GET /device`
  ([`KEY-6`](pairing.md)).

### Messages

- **MSG-1.** Every message MUST be one JSON object in one WebSocket text frame of at most
  **64 KiB** (65,536 bytes).
- **MSG-2.** The `type` field names the message; `session_id` names the chat it belongs to
  ([Chats](sessions.md)).
- **MSG-3.** One WebSocket connection MAY carry any number of chats; every message about a chat MUST
  name it by `session_id`, except the first message of a new chat, which carries a `draft_id`
  ([`SES-2`](sessions.md)). The service MUST send `service.ready` first. It MUST say in `can_stop`
  whether the agent can stop an answer (`MSG-18`), and in `markdown_version` the version of the
  Markdown dialect of the answers: the dialect of the contract version the adapter declares
  ([Contract versions](agent-adapters.md#contract-versions)); for a built-in adapter, the dialect of
  the contract version the service implements. Both hold for every chat of the connection, and the
  version MUST NOT change within the connection ([`MD-19`](markdown.md)). It MUST also list in
  `modes` the modes of the adapter ([`ADAPTER-30`](agent-adapters.md)) with whether each is available
  and why not ([`SES-31`](sessions.md)), name in `new_chat_mode` the mode of a new chat
  ([`SES-27`](sessions.md)), and say in `folder_trusted` whether the owner trusts the working folder
  ([`TRUST-2`](folder-trust.md)).
- **MSG-4.** An answer MUST be `agent.message.start`, any number of `agent.message.delta` and
  `agent.message.end`, all with the same `message_id`. Each answer MUST have its own `message_id`.
  An answer the owner stopped ends with `agent.message.stopped` instead of `agent.message.end`
  (`MSG-18`). An answer MAY have no `agent.message.delta`, such as one of tool calls only.
- **MSG-5.** The client MUST join the `text` of the deltas in the order they arrive; the result is
  the text of the answer. The client MUST keep the positions of intervening events (`UI-3`).
- **MSG-6.** Every event of an answer MUST carry the `session_id` of its chat, and goes to the
  connections that have that chat open ([`SES-21`](sessions.md)).
- **MSG-7.** A message the schema does not accept MUST be rejected, with no conversions: a number
  or `true` where the schema wants a string is rejected, and so is a field that appears twice.
- **MSG-8.** The service MUST answer with `error`, and keep the connection open, when the client
  sends:
  - a text that is not JSON, or not a message of the schema (unknown `type`, a missing, extra or
    repeated field, a field of the wrong type, an empty `text` in a message without
    pictures);
  - a `user.message` with a picture that is not there ([`PIC-13`](pictures.md));
  - a message only the service sends, such as `agent.message.end`;
  - a `session_id` that names no chat ([`SES-24`](sessions.md)), or a chat this connection does
    not have open where [`SES-23`](sessions.md) asks for one;
  - an `approval.answer` for a `request_id` this connection was never sent, or with an `option_id`
    that is not one of the options of that request (`MSG-17`);
  - a `user.message` while the working folder is not trusted ([`TRUST-4`](folder-trust.md));
  - a message past a limit of [`SES-25`](sessions.md);
  - a `user.message` while the agent has not let go of an answer the service stopped
    ([`SES-36`](sessions.md));
  - a `pairing.answer` for a request this connection was never sent, or for one that is closed
    already (`MSG-23`);
  - a `changes.list` or a `changes.file` that [`CHG-9`, `CHG-12`, `CHG-13`](changes.md) refuse.

  The `error` MUST carry the `session_id` or the `draft_id` of the message it answers, when that
  message had one.
- **MSG-9.** When the agent fails to answer a `user.message`, the service MUST answer with `error`
  and keep the connection open. The cause MUST stay in the service log; the client MUST NOT be told
  the details. An answer that had already started MAY stop without its `agent.message.end`. An
  answer the owner stopped (`MSG-18`) has not failed.
- **MSG-10.** Every `error` MUST carry a `code` of [Codes of errors](#codes-of-errors). The `message` is in English
  and for people to read; its wording is not part of the contract. A client shows the `error` by its code
  ([`LANG-12`](language.md)).
- **MSG-11.** The connection can end in these ways:

  | Close code | When | The client |
  |---|---|---|
  | `4001` `unpaired` | the device was revoked (`MSG-14`) | shows that the device was unpaired (`UI-8`) |
  | `1009` | the client sent a frame larger than 64 KiB | treats it as a lost connection (`UI-5`) |
  | `1011` | an unexpected failure inside the service | treats it as a lost connection |
  | any other code, or none | the service stopped, the connection broke or stopped answering (`MSG-13`) | treats it as a lost connection |

- **MSG-12.** The service MUST send a WebSocket ping on every open connection every 30 seconds. A
  connection MUST NOT be closed for lack of messages while the client answers the pings.
- **MSG-13.** The service MUST close a connection that has carried nothing — no message, ping or
  pong — for 90 seconds.
- **MSG-14.** When the owner revokes a device, the service MUST close all open connections of that
  device at once with the code `4001` and the reason `unpaired`, and MUST NOT touch the connections
  of other devices. A handshake that had passed the key check just before the revocation MUST be
  closed the same way; a handshake whose key is checked after the revocation MUST be refused as in
  `WS-5`. Once the revocation is done, the device MUST have no open connections.

#### Tool calls and requests for approval

- **MSG-15.** Between `agent.message.start` and the end of an answer, the service MAY send
  `agent.tool`, `agent.approval.request` and `agent.approval.closed` with the `message_id` of that
  answer. Each `agent.tool` reports one tool call of the agent, named by its `tool_id`: when it
  starts and every time its status changes. Its `kind` is one of `read`, `edit`, `delete`, `move`,
  `search`, `execute`, `think`, `fetch` and `other`; its `status` is `running`, `done`, `failed` or
  `declined`. In the same way the service sends `agent.picture` for the pictures of the answer
  ([`PIC-27`](pictures.md)).
- **MSG-16.** `agent.approval.request` asks the owner to allow something the agent wants to do. It
  carries a `title`, `details` and the `options` the agent gives, each with an `id`, a `label` and a
  `kind`: `allow_once`, `allow_always`, `reject_once` or `reject_always`. The service MUST pass on
  every option the agent gives, unchanged and in its order, and MUST NOT remember a choice. When
  `details` would not let the message fit `MSG-1`, the service MUST cut them and end them with a
  line saying that the rest was cut.
- **MSG-17.** A request is open from its `agent.approval.request` until the owner answers it, an
  `agent.approval.closed` closes it, or its answer ends. The service MUST pass the first
  `approval.answer` for an open request to the agent at once, also while the answer is under way,
  and the request is then closed. An `approval.answer` for a request of this session that is closed
  MUST be ignored. Only a connection that has the chat open and was sent the request can answer it
  ([`SES-11`](sessions.md), `MSG-8`).
- **MSG-18.** When `can_stop` is `true`, `turn.stop` MUST stop the answer under way: the service
  passes it to the agent at once, open requests of the answer are closed, and the answer ends with
  `agent.message.stopped`, or as [`PIC-25`](pictures.md) says when only its pictures are waited for. When no answer is
  under way, `turn.stop` MUST be ignored. When `can_stop`
  is `false`, `turn.stop` MUST be answered with `error`.
- **MSG-19.** The service MUST NOT put a time limit on the owner's answer to a request while a
  connection of the service is open ([`SES-13`](sessions.md)). An agent MAY close a request after a limit of its own, with
  `agent.approval.closed`.
- **MSG-20.** While an answer is under way, the client MAY send `approval.answer` and `turn.stop`,
  and the service MUST handle them then (`MSG-17`, `MSG-18`). A `user.message` sent then MUST wait
  until the answer has ended.
- **MSG-21.** When the agent declines a tool call by itself, without asking, the service MUST send
  `agent.tool` with the status `declined` and no request for it, and MUST write it to its log
  ([`LOG-8`](service-log.md)).

#### Confirming a new device

- **MSG-22.** When a wait for a confirmation of a new device opens ([`PAIR-17`](pairing.md)), the
  service MUST send `pairing.request` to every connection of an active device open at that moment,
  and to no connection that opens later, also when a client only reconnects. It carries a random
  `request_id` that cannot be guessed, the name the new device will get, the address it came from,
  its `User-Agent`, its check value ([`PAIR-20`](pairing.md)) and, in `expires_in`, the seconds left
  until the term of the code ends. The service MUST escape control characters, direction controls
  and line separators in the name and the `User-Agent` and cut each to at most 200 characters, as
  [`PAIRCMD-8`](owner-commands.md) says for the terminal.
- **MSG-23.** A client answers with `pairing.answer`: the `request_id` and `confirm`, `true` to
  confirm and `false` to decline. The answer MUST count only when the wait is open, the
  `request_id` is the one of this wait and was sent to this connection, and the device of the
  connection is active when the answer arrives. The first answer that counts MUST decide; any other
  MUST be answered with `error` (`MSG-8`) and MUST NOT change the wait.
- **MSG-24.** When the wait ends ([`PAIR-18`](pairing.md)), the service MUST send `pairing.closed`
  to every open connection it sent the request to, with the `outcome`: `confirmed` or `declined`,
  with the name of the device that answered in `device`; `expired` when the term ended; `left` when
  the request of the new device broke; `no_confirmer` when no active device was left; `failed` when
  the device could not be saved after a confirmation ([`PAIR-9`](pairing.md)).
- **MSG-25.** When a device is paired, the service MUST send `pairing.notice` with its name, its
  address and the time it was paired to every connection of an active device open at that moment,
  the one that confirmed included. The notice MUST NOT be kept or sent again later.

### Client

How the page is put together from widgets, and what a UI package may change, is in
[The client page](client-ui.md). The rules below about the look of the page — `UI-12`, `UI-17` and
`UI-19` — hold with the built-in package `default`; a package of the owner may change them.

- **UI-1.** The client MUST connect to the service that served the page, over WebSocket, and show
  whether it is connected. Before it connects, it MUST ask `GET /device`: on `200` it connects; on
  `401` it shows the pairing screen ([`SCREEN-1`](pairing.md)); on `403` it says that the page must
  be opened at the address the service prints, and does not retry. Any other answer, such as a
  `5xx`, or no answer at all, MUST be treated as a service that cannot be reached: the client tries
  again as in `UI-5`.
- **UI-2.** After the owner sends a text, input MUST be disabled until the answer is complete.
- **UI-3.** The answer MUST appear under the sent text and grow as its parts arrive, as one message.
  The client MUST keep text, requests and mode notices in order of first appearance, live and from
  history. Tool calls share one disclosure (`UI-14`). A new call, request, mode notice or picture
  without a place ([`PIC-26`](pictures.md)) ends a text segment. Updates MUST NOT split text. Each segment MUST render
  Markdown independently, subject
  to [`MD-15`](markdown.md) for the whole answer.
  A new call or request makes preceding text intermediate. A mode notice or a picture alone does not.
  Once the answer ends, the last non-blank segment is final even if a call or request followed it.
  The client MUST decide by order alone. The default style MUST keep the same ordinary appearance
  for all prose throughout streaming and on reopening. Only commands use muted italics.
- **UI-4.** When the answer is complete, the client MUST accept input again.
- **UI-5.** When the connection ends with any code but `4001`, the client MUST show that the
  connection is lost and stop accepting input. Then it MUST try again as in `UI-1`, starting with
  `GET /device`; while the service cannot be reached it MUST keep trying, first after 1 second and
  then twice as long each time, up to 30 seconds between attempts. Once connected again, the client
  MUST ask for the list of chats again, open the chat it showed and show it from the last page of its
  timeline ([`SES-17`](sessions.md)), and accept input only after that page has arrived. A chat the
  client showed but had not sent a text in yet stays as it was (`UI-23`).
- **UI-6.** The client MUST remove whitespace at both ends of the typed text before sending it. If
  nothing is left and there are no pictures ([`PIC-6`](pictures.md)), it MUST send nothing and keep the input as it is.
- **UI-7.** When the service answers with `error`, the client MUST show it in the conversation, as
  [`LANG-12`](language.md) says, and accept input again. A text that comes back because the folder is
  not trusted is the exception: the question is shown instead (`UI-34`). When a message with pictures comes back is
  in [`PIC-8`](pictures.md).
- **UI-8.** When the connection is closed with `4001`, the client MUST show
  **This device was unpaired** and the pairing screen, and MUST NOT try to connect again by itself.
- **UI-9.** When the connection ends, the messages already shown MUST stay on the page until the
  timeline of the chat replaces them (`UI-5`). An answer that had not ended MUST be marked
  **Interrupted** and MUST NOT grow any more.
- **UI-10.** Removed: a new connection is no longer a new session. When the agent does not remember a
  chat, its timeline says so (`UI-24`).
- **UI-11.** The client MUST show the `message` of errors, the title of a tool call, the title and the
  details of a request and the labels of its options only as text, never as markup; so are notices.
  The text of an answer and the owner's text are rendered by the dialect of
  [The Markdown of the chat](markdown.md) and by nothing else: the
  client builds the elements itself and never from a string of HTML ([`MD-16`](markdown.md)), and what
  the dialect does not hold is shown as text.
  In the title of a tool call, the label of a mode or of an option and the name of the adapter, characters that
  change the direction of text MUST be shown as the marks of `UI-12`.
- **UI-12.** The client MUST show a request inside its answer: its title, its details and one button
  per option, with the option's label, in the order given. Buttons of the kinds `allow_once` and
  `allow_always` MUST look different from those of `reject_once` and `reject_always`. While the
  answer is under way, input stays disabled (`UI-2`), but the buttons of an open request MUST work.

  Above the title, on a line of its own, the client MUST show the size of the details it shows, as
  `Details: N lines, M characters` (`1 line`, `1 character` for one); lines are the line breaks plus
  one, characters are Unicode code points. When the details end with the line
  `[The rest of the details was cut.]` that the service adds (`MSG-16`), the client MUST show that
  line as a mark, and the size, counted without it, as
  `Details shown: N lines, M characters — the rest was cut`. The same words anywhere else are the
  agent's text.

  In the details, a run of three or more line breaks with only blank characters between them MUST be
  shown as one line with the mark `⏎ ×N`, and a run of 32 or more blank characters within a line as
  the mark `␠ ×N`, where `N` is the length of the run. Blank characters are white space, invisible
  characters and letters that show as blank; every kind of line break counts, and CR LF is one. In
  the title and the details, every character that changes the direction of text MUST be shown as a
  mark with its name, such as `⟨RLO⟩`, and not applied. Marks MUST be elements of the page that look
  different from the text; the same signs sent by the agent stay text.

  The details MUST NOT be limited in height, the buttons come after all of them, and nothing drawn
  in a request may cover what is around it.
- **UI-13.** When the owner presses a button, the client MUST send `approval.answer` with its option
  and disable the buttons of that request, showing which one was chosen. When the request is closed
  otherwise (`MSG-17`), its buttons MUST be disabled.
- **UI-14.** Each answer with tools MUST have one initially collapsed disclosure at the end of
  the answer. Requests and notices MUST stay outside it. Updates MUST preserve its open state.
  A small decorative terminal icon precedes the heading text and is hidden from screen readers.
  The heading MUST describe the most recently started active command in the client language and
  pulse gently unless reduced motion is requested. Use the tool kind and familiar simple commands
  such as `ls` and `git log`, with a generic description for unknown commands. Titles appear only in the open
  disclosure in order of first appearance. Each call appears once. When none is active the heading
  MUST describe the outcome, including the count for multiple calls, giving priority to unfinished calls, failures and declines over
  success. A call still running when an answer ends or is interrupted MUST read as unfinished.
  Each line MUST show the title and a separate, visually distinct status in words. Updates with the
  same `tool_id` MUST replace the previous state. Unknown kinds MUST be shown as `other`.
- **UI-15.** When `can_stop` is `true`, the client MUST show **Stop** while an answer is under way, in the
  place of **Send**; pressing it sends `turn.stop`. An answer that ends with `agent.message.stopped` MUST be marked
  **Stopped**, and input is accepted again.
- **UI-16.** The client MUST show **New chat** in every state in which the
  conversation is shown, also while it connects, after the connection is lost and when the page must
  be opened at another address (`UI-1`); the pairing screen has none. Pressing it MUST ask nothing,
  also while an answer is under way or a request is open, MUST NOT load the page again, and MUST show
  an empty chat as `UI-23` says, never a subchat (`UI-66`). It stops nothing ([`SES-12`](sessions.md)).
- **UI-17.** The owner's texts, the answers and the details of a request MUST be shown with their
  line breaks and spaces as they are. Long lines MUST wrap, also in the code of an answer;
  nothing scrolls sideways.
- **UI-18.** The text field MUST take several lines: Enter inserts a line break, and Ctrl+Enter or
  the **Send** button sends the text as `UI-6` says. The browser MUST NOT keep what was typed or put
  it back after a reload. **New chat** and choosing another chat MUST leave the text field empty.
  Dictating into the field is in [Voice input](voice-input.md), pasting a picture in
  [Pictures in the chat](pictures.md).
- **UI-19.** Owner messages, notices and errors MUST have distinct borders. Agent answers MUST
  have no left border. Block quotes within an answer MUST keep their left border.
  The client's **Notice** and **Error**
  labels MUST appear in separate elements before the text of notices and errors. The client MUST
  omit author labels from both the owner's messages and agent answers, including in the
  accessibility tree. The message type determines the kind. Tool calls and
  requests belong to the answer they are in.
- **UI-38.** While the end of the conversation is in sight, the client MUST keep it in sight as an answer
  grows, also when a request is added to it. After the owner sends a text, the client MUST show the end. The
  client MUST NOT move the conversation by itself when the owner has scrolled away from the end, nor while a
  request that is already shown is open, so that its buttons stay where they are.
- **UI-39.** A button that allows something, sends or stops — every option of a request, **Trust**, the
  confirmation of a free mode, the menu of a chat with its entries (`UI-60`), the confirmation of a deletion
  (`UI-63`), **Send**, **Stop**, and ending or cancelling a recording ([`VOICE-4`](voice-input.md)) — MUST do
  nothing for about 500 milliseconds after it has appeared, has taken the place of another one or was moved by
  anything but the owner's own scrolling, and MUST look inactive meanwhile. This holds for the mouse, touch and
  the keys that press a button; Ctrl+Enter or Cmd+Enter in the text field (`UI-18`) is not held back. Drawing
  the same request again as its answer grows MUST NOT start the time anew. The client MUST NOT move the focus to
  a button that allows something.
- **UI-40.** Above the conversation the client MUST show the title of the chat, only as text (`UI-11`) and on one
  line, or **New chat** for an empty chat. For a subchat it MUST show the title of the main chat before that, as a
  button that shows the main chat, and **New subchat** for an empty one; on a narrow page the title of the main chat
  MUST stay in sight. It MUST look different from the state of the connection (`UI-1`), so that a title cannot pass
  for it. The pairing screen MUST NOT show the title of a chat.
- **UI-41.** A request, the question about trust in the folder (`UI-35`) and the warning before a free mode
  (`UI-29`) MUST each stand out with a background different from that of the page, and so MUST the owner's
  texts. The line of a tool call (`UI-14`) MUST look different from the text of the answer and from a request. Buttons that allow something MUST look
  different from those that decline it, also **Trust** and **Don't trust**.
- **UI-42.** The text field and its buttons MUST always be in sight at the bottom of the page of a chat, and nothing
  may cover them. The one exception is a chat the owner folded ([`LAYOUT-7`](client-ui.md)): its strip says when the chat waits for the owner. While the field is empty and disabled, it MUST say **The agent is answering…** when an answer
  is under way, and **Answer the question above first** when the folder is not trusted.

#### A new device

- **UI-52.** On `pairing.request` the client MUST show the request to confirm a new device: the name,
  the `User-Agent` and the check value as text (`UI-11`), with the characters the service escaped
  shown as escaped; the address on a line of its own, apart from the fields the new device brought;
  the time left, counting down from `expires_in`; the buttons **Confirm** and **Decline**; and that
  the owner should confirm only when the check value is the one on the screen of the device in their
  hands. The request MUST be shown whichever chat is open, and MUST stand out as `UI-41` says.
- **UI-53.** **Confirm** and **Decline** MUST send `pairing.answer` and then be disabled. When the
  time left runs out, the buttons MUST be disabled. On `pairing.closed` the client MUST close the
  request and show for a moment how it ended: **Confirmed on <device>**, **Declined on <device>**,
  **Time ran out**, **The new device left**, **No paired device is left to confirm** or **Pairing
  failed**. When its answer is rejected with `error`, it MUST say that the request is closed
  already. The device name is text (`UI-11`).
- **UI-54.** On `pairing.notice` the client MUST show that a device was paired: its name and address
  as text (`UI-11`) and the time. The notice is not part of any chat and is not shown again after the
  page is reloaded.

#### Modes

These rules say what the client does with the modes of [Chats](sessions.md#modes); where it shows them
is the layout's ([The client page](client-ui.md)).

- **UI-27.** The client MUST show, next to the input of a chat, the label of the mode of the chat, and
  for an empty chat the label of the mode of a new chat, or of an empty subchat its own (`UI-66`), before its first
  text. It MUST send that mode as `mode_id` with every text ([`SES-30`](sessions.md)).
- **UI-28.** The owner MUST be able to change the mode of a chat from a list of the modes in the order
  of `service.ready`. Before a mode is chosen, the client MUST show in words what goes without asking, naming
  reading only when it is all, and who decides the rest when it is not the owner. For every mode the owner MUST
  be able to unfold its description and all its properties without choosing it: what goes without asking, who
  decides the rest, what confines the agent. The only mode of an agent has nothing to choose, only these details.
  Opening the list MUST NOT move the conversation or the text field. Escape, a press outside the list and the
  focus going elsewhere MUST close it and change nothing; Escape gives the focus back to what opened it. A mode
  that is not available MUST be shown disabled, with the reason. A mode whose properties are not known
  ([`ADAPTER-38`](agent-adapters.md)) MUST be shown as one that may do anything without asking, and
  without a way to change it. A mode unavailable with the reason `keys_unprotected` MUST be shown with
  **Not available: this agent could read the device keys of browsers on this computer.**
- **UI-29.** Before the client sends a free mode ([`ADAPTER-31`](agent-adapters.md)) — for a chat, a new
  chat, or as an option of a request — it MUST ask the owner to confirm, with a warning that holds
  every line of this table that applies, and send nothing when the owner does not confirm. The mode an empty subchat
  takes over from its main chat (`UI-66`) needs no confirmation. In the list of modes
  the warning takes the place of the list, and declining it brings the list back. The lines are:

  | When | Line |
  |---|---|
  | always | **Files the agent changes, and the hooks of the repository, may run without asking.** |
  | always | **The agent goes on working while any client is open.** |
  | `edit` goes without asking | **The agent changes the files of its own instructions without asking.** |
  | `bounded_by` is not `os_sandbox`, and `change_command` goes without asking or `decides` is `model` | **A command of the agent may pair a new device and change the files of Crawdad.** |
  | always | **The agent cannot read the device keys of the browsers and of the app Crawdad knows; other browsers, copies of a profile, servers of tools and what you approve or run yourself are not covered.** |
- **UI-30.** When the mode of a chat changes while an answer is under way, the client MUST show
  **Now: <label of the old mode>. From the next message: <label of the new mode>.** until the answer
  ends.
- **UI-31.** An option of a request that carries a `mode_id` MUST show, besides its label, the label and
  the properties of that mode, and MUST ask as `UI-29` says before it sends a free one.
- **UI-32.** The owner MUST be able to set the mode of a new chat, as `UI-28` and `UI-29` say for a
  chat, and the client MUST say that it holds for this agent and this folder. The mode chosen in an empty subchat is
  only its own.
- **UI-33.** A `mode` entry of the timeline MUST be shown as a **Notice** entry (`UI-19`):
  **Mode: <label>, set from <device>.** for `owner`, **Mode: <label>, as the owner chose in the request
  above.** for `agent`, and **Mode: <label>: free modes were reset when a device was unpaired.** for
  `reset`. The label and the device name are text (`UI-11`).

- **UI-55.** While the mode of the open chat has `hides_paths` `false`
  ([`ADAPTER-46`](agent-adapters.md)), the client MUST show, next to the mode,
  **This agent can read the device keys of browsers on this computer.**

#### Trust in the folder

These rules say how the client asks what [Trust in the working folder](folder-trust.md) is about.

- **UI-34.** While the working folder is not trusted, the client MUST show the question of `UI-35` above
  the text field, in an empty chat and in every other one, disable the field and send no text. What was typed MUST stay in
  the field, and a text that was answered with `error` because the trust was lost MUST be put back into it. The list of
  chats, their timelines, the buttons of an open request and **Stop** MUST work.
- **UI-35.** The question MUST be **Do you trust this folder?** with the name of the adapter and the path of the
  folder, and, below it:
  - the items of every page of `folder.trust.page`, in two groups: **Can run or allow commands** for the kinds
    `hook`, `mcp_server`, `rule`, `environment` and `settings`, then **Instructions and skills**; each with its path,
    kind, name and change, and **→ outside the repository** when it leads there, and **Not checked** when it is not;
  - the changed lines of instructions; the line `[The rest of the changes was cut.]` that the service adds at their
    end ([`TRUST-7`](folder-trust.md)) is shown as a mark;
  - the number of unchanged items, or, when there are no items at all, **The agent found no configuration here.**;
  - always: **Not checked: scripts, imports and files that these refer to, instructions in subfolders, Git
    hooks and build scripts. The agent may run them.**

  Paths, names and lines are text (`UI-11`) and are shown with the marks of `UI-12`. The buttons come after
  all of it, and nothing in it is left out or cut. When the question is higher than the room it has, it scrolls on
  its own (`STYLE-7`).
- **UI-36.** The question MUST have the buttons **Trust** and **Don't trust**. **Trust** MUST be enabled only when
  every page has arrived and all carried the same fingerprint; it sends `folder.trust.give` with the adapter, the
  folder and the fingerprint shown. **Don't trust** MUST send nothing and show **The agent does not run in a folder
  you do not trust.** with a button that shows the question again.
- **UI-37.** When `folder.trust.give` is answered with `error`, or `folder.trust.changed` says that the folder is
  not trusted, the client MUST read the question anew. When it says that the folder is trusted, the
  client MUST close the question, whichever device answered it. When `folder.trust.get` is answered with
  `error`, the client MUST show it in the question, as [`LANG-12` and `LANG-13`](language.md) say, with a
  button to try again instead of **Trust**.

#### Blocks of code

These rules say how the client shows a fenced block of code ([`MD-7`](markdown.md)) of an answer or of
the owner's text. What a block consists of for a style is in [The client page](client-ui.md).

- **UI-43.** The client MUST show every fenced block of code as an area of its own inside its entry, with a
  visible border and a header, scrolling together with the conversation. The header holds the language
  (`UI-44`) and **Copy** (`UI-47`). When a text has more than 200 blocks, the client MUST show those after
  the 200th as code without a header, highlighting and folding, but with the marks of `UI-46`.
- **UI-44.** The header MUST have a list with **Plain text** and every language of
  [Languages of code](#languages-of-code), in which the owner can choose. Until the owner chooses, the
  language is:
  1. the one the info string names, by the names of that table, without regard to case;
  2. when the info string names another word of at most 20 characters, all of them ASCII letters, digits,
     `+`, `#`, `.`, `-` or `_`: that word, shown as it is as one more entry of the list, and the code is not
     highlighted;
  3. when it names a word that is longer or has other characters: **Plain text**;
  4. when it names nothing: a guess by signs of the languages in the code, made once the block has
     ended (`UI-49`), or **Plain text** when the signs do not decide.

  The language MUST change only the colours, never the code or what is copied. The choice of the owner
  MUST hold as long as the client shows the chat, and MUST NOT be stored. The agent's word MUST NOT be
  shown anywhere but in this list.
- **UI-45.** The client MUST highlight code by the rules of its language, and MUST show it as plain code when it
  has no language, when highlighting fails, and beyond these limits:

  | What | Limit |
  |---|---|
  | the code of one block | 20,000 characters, no line longer than 1,000 |
  | highlighting the blocks of one text | no new block after 500 milliseconds of work in all |
  | highlighting a block that still grows | not sooner than 250 milliseconds, and ten times what the last time took, after the last time |
  | the code read for a guess | 100 lines, 4,000 characters, 200 of each line; code that may be JSON is read whole up to the limit of one block |

  Highlighting MUST NOT hold back showing the text: the code is shown first and gets its colours after, one
  block at a time, with room for the owner's input in between. It MUST NOT change the text, and in the
  built-in package not its size either, so that nothing moves. A language the owner chose is applied whatever
  time was spent before.
- **UI-46.** In a block of code, the client MUST show every invisible character as a mark in a colour of its own, not
  as itself: a character that changes the direction of text by its name, such as `⟨RLO⟩`, any other by its code,
  such as `⟨U+200B⟩`, and a run of the same one with its length, such as `⟨U+3164 ×20⟩`. Invisible are:
  - the characters of Unicode that are ignored by default, change the direction of text or show as blank, and
    every white space but the space, the tab and the line break;
  - control characters but the tab and the line break.

  When a block has any, **Copy** MUST carry a red exclamation mark after its words. While the pointer is on
  the mark, or the button has the focus of the keyboard, the client MUST explain it: how many invisible
  characters the code has, that they are shown in it in a colour of their own, and how many of them are
  control characters, which are not copied. The pointer on the words of the button, or a press with it there,
  MUST NOT show the explanation. A press on the mark copies like one on the words. The explanation MUST NOT
  take the pointer or cover the text field. The colour of the button itself does not change.
- **UI-47.** **Copy** MUST put the code of the whole block on the clipboard as the agent or the owner wrote it, with its
  indentation and line breaks, also what is folded, and nothing else of the page. Two things are left out:
  control characters (`UI-46`), and the blank lines at the end, which the client shows as one mark `⏎ ×N`
  once the block has ended.

  The button MUST say beforehand how many lines it takes, folded or not: **Copy N lines**, for a single line
  **Copy 1 line**; **Copy N lines of incomplete code** when the answer was stopped or interrupted inside the
  block. Until the block has ended (`UI-49`) it MUST be disabled and say **Copy**. After a press it MUST
  say **Copied**, or **Copied, N invisible** when the code has invisible characters and the device has no
  pointer that hovers, and **Not copied** when the clipboard refused; after about two seconds it says again
  what it said before.
- **UI-48.** A block of more than 25 lines MUST be folded at first: it shows its first 20 lines and, under them, the
  button **Show all N lines**; unfolded, the button says **Show less**. Such a block MUST also have a narrow
  button along its left edge, as high as the code, that does the same from any place of it, with an arrow that
  stays in sight while the code scrolls. A shorter block has neither. A growing block is folded as soon as it has
  more than 25 lines, unless the owner has unfolded it. The blank lines at the end are not counted once the block
  has ended.

  Unfolding MUST leave what is above it where it is, and the client MUST NOT follow the end of the conversation
  (`UI-38`) again until the owner is there. After folding, the beginning of the block MUST be in sight. The rule of
  `UI-39` holds for the buttons of a request that this moves.
- **UI-49.** A block has ended when its closing fence has arrived with its line break, when something else of the text
  follows it, or when the answer has ended. While an answer grows, and while other entries change, the client
  MUST keep the language the owner chose, whether the block is folded, the open list, the focus and the text the
  owner has selected in every block that did not change; in the block that grows it MUST keep all of these but the
  selection. The state of a block MUST NOT pass to another block.
- **UI-50.** When the page of the timeline that the client shows begins in the middle of the text of an answer
  ([`SES-17`](sessions.md)), the client MUST ask for earlier pages at once, even when a tool call,
  a request or one or more mode notices come first. It MUST NOT wait for the owner to scroll.
  It MUST show **Loading the beginning of this answer…** in place of the text until all of it is
  here. The tool calls and requests of the answer are shown meanwhile. Text that is longer than
  [`MD-15`](markdown.md) allows is shown as text at once, and the client asks for no more by itself.
- **UI-51.** A block of more than 25 lines, counted as `UI-48` says, MUST show the number of each line at the left of
  the code, from 1, folded or not. A line that wraps has one number, at its beginning. A shorter block has no
  numbers. The numbers are not a part of the code: they MUST NOT be in what **Copy** takes or in text the owner
  selects and copies, which keeps its line breaks, and a screen reader MUST NOT read them.

- **UI-56.** When the owner's message is entirely above the conversation and its answer is still in view,
  the client MUST show the question on the right in a separate row above the scrolling history.
  When the history exceeds the full height of the conversation, the client MUST reserve the same
  two-line height whether the preview is absent, short or long. If the history fits, the row MUST
  take no space.
  This applies in either direction of scrolling and while the answer grows. The client MUST remove the copy
  when any of the original is visible, the answer leaves the view or the owner switches chats. If the
  question has not loaded yet, the client MUST wait for normal history loading without asking for extra pages.
- **UI-57.** The pinned question MUST show plain text without Markdown formatting, at most two lines.
  If the text would take more than two lines at the current width without a button, the client MUST end
  the preview with an ellipsis and show **Expand**. Otherwise it MUST show neither.
- **UI-58.** Pressing the pinned text MUST scroll to that occurrence of the question, even if another has
  the same text. **Expand** MUST instead show the whole question in a window that scrolls when needed.
  Closing it MUST preserve the reading position. Changing chats MUST dismiss it.
- **UI-59.** The pinned question and its button MUST NOT cover messages, code or approval requests.
  The history MUST keep its reading position relative to the top of its own viewport, follow the end
  as in `UI-38` and leave the start of a folded code block in sight (`UI-48`).

#### The list of chats

These rules say what the client does with the chats of [Chats](sessions.md); where the list is on the
page and how it looks is the layout's ([The client page](client-ui.md)).

- **UI-20.** The client MUST keep the list of every chat it was told of — every page of
  `session.list` and every `session.changed` — and show for each its title, only as text (`UI-11`),
  and the time of its last turn. A chat that is `answering`, `waiting` or `interrupted` MUST carry a
  mark of its state; the mark of `waiting` MUST be visible wherever the list is shown.
  The chat the microphone listens for carries one more mark ([`VOICE-6`](voice-input.md)).
- **UI-21.** The list MUST be sorted by the time of the last turn, newest first, unless the owner chooses to
  sort by the time of creation, newest first, or by title. A switch **Waiting for me**, on when the page loads,
  MUST put the chats that are `waiting` above the others, sorted the same way among themselves. Pinned chats
  MUST stand above all others but those, whatever the sort, and are sorted the same way among themselves; a
  pinned chat MUST carry a mark. Sorting and the switch are the client's: they change no message.
  A main chat and its subchats are sorted as `UI-69` says.
- **UI-22.** Choosing a chat in the list MUST show it: the client sends `session.open` and
  `session.history`, and shows the entries of the timeline as it shows live ones (`UI-3`,
  `UI-11`–`UI-14`, `UI-17`, `UI-19`); a request whose `outcome` is not `null` is shown with its
  buttons disabled and the chosen option marked. Input follows the state of the chat (`UI-2`,
  `UI-4`). It MUST begin with the open request of the chat in sight, from its size line on, so that the
  buttons are not seen before the details; without one, with the end of the chat. The client SHOULD
  close a chat it no longer shows (`session.close`).
- **UI-23.** An empty chat is the client's alone until its first text: it is not in the list and has
  no `session_id`. The first text MUST be sent with a new `draft_id`, and the chat takes the
  `session_id` of the `session.opened` that answers it ([`SES-2`](sessions.md)). While the client
  shows an empty chat, **New chat** MUST keep it and add no other; an empty subchat (`UI-66`) it MUST leave for an
  ordinary empty chat.
- **UI-24.** A `note` of the timeline MUST be shown as a **Notice** entry (`UI-19`) with this text:

  | `note` | Text |
  |---|---|
  | `context_lost` | **The agent does not remember the messages above.** |
  | `interrupted` | **The answer was interrupted when the service stopped.** |
  | `no_client` | **Stopped: no client was connected.** |
  | `device_revoked` | **Stopped: the device that started it was unpaired.** |

  An `agent` entry that ended `interrupted` or `failed` MUST be marked **Interrupted**, one that
  ended `stopped` **Stopped** (`UI-15`).
- **UI-25.** When the owner scrolls to the top of a chat and the last page of its timeline had a
  `before` that is not `null`, the client MUST ask for the page before it and show its entries above
  the others, without moving what the owner sees.
- **UI-26.** When the service answers a text with `session.busy`, the client MUST say in the chat
  that the chat is open elsewhere and the text was not sent, MUST keep the text in the field, and
  accept input again.

- **UI-60.** Every chat in the list and in the archive MUST have a button **⋯** that opens a menu; a right click
  on the chat opens the same menu. The button MUST be visible for the chat under the pointer, the one with the
  focus and the one that is shown, and for every chat on a device without a pointer that hovers. The menu holds,
  in this order, **New subchat**, **Rename**, **Pin** or **Unpin**, **Archive** or **Unarchive**, and **Delete…** set
  apart from the others; an archived chat has no **Pin**, a subchat neither **New subchat** nor **Pin**, and
  **Archive** is disabled while the chat is `answering` or `waiting`. The menu MUST work with the mouse, touch and the
  keyboard, and Esc closes it. It MUST act on the chat it was opened on, also when the list moves under it, and MUST
  close when that chat is deleted.
- **UI-61.** **Rename** MUST turn the title in the row into a field with the title in it. Enter sends
  `session.rename` with the whitespace at both ends removed; Esc leaves the title as it was, and so does an
  empty field. A change of the chat or of the list MUST NOT disturb what the owner types. A title too long for
  its row MUST be cut there and shown whole on hovering.
- **UI-62.** Archived chats MUST NOT be in the list. They are in a block of their own under it, **Archived
  (N)**, where N is their number, subchats among them. It is folded when the page loads and unfolds in place, with the
  list still on the page; its heading MUST be in sight without scrolling the list. It is sorted as the list is.
  Without archived chats there is no block. Choosing a chat in it shows the chat (`UI-22`) and leaves it in the
  archive.
- **UI-63.** **Delete…** MUST ask before anything is sent: **Delete "{title}"?**, that this cannot be undone,
  and that the agent deletes its own record of the chat too, if it can, with whatever was done there outside
  Crawdad. While the chat is `answering` or `waiting`, it MUST also say that the answer is stopped and an open
  request declined. For a main chat it MUST say how many subchats are deleted with it, archived ones too, and speak of
  the answers when any chat of the group is `answering` or `waiting`. The buttons are **Cancel** and **Delete**; Esc
  cancels. **Delete** sends `session.delete` with the `state` and `last_turn_at` the question was asked for, for a
  main chat also those of its subchats. When the service answers that the chat has changed ([`SES-41`](sessions.md)),
  the client MUST ask again with what the chat is now.
- **UI-64.** When a chat could not be renamed, pinned, archived or deleted, the client MUST show the reason
  ([`LANG-12`](language.md)) at the list, whether the chat is shown or not. When the reason is that the agent
  did not answer in time, it MUST say that the agent may not remember the chat any more and that deleting can be
  tried again. After a deletion the owner asked for on this device, it MUST say when the agent's record is left
  (`agent_record_left`), once for a group that was deleted together.
- **UI-65.** On `session.deleted` the client MUST take the chat out of the list, and a page of the list that was
  on its way MUST NOT bring it back. When it shows that chat, it MUST leave it for an empty one (`UI-23`) and
  say that the chat was deleted; a text typed in the field stays there. The same holds when the client connects
  again and the chat it showed is not there any more.

#### Subchats

- **UI-66.** **New subchat** MUST show an empty subchat of the chat whose menu it was chosen in, and send nothing. It
  is an empty chat (`UI-23`) in the mode its main chat has at that moment, or in the safe mode when that one is not
  available ([`SES-31`](sessions.md)). A later change of the mode of the main chat MUST NOT change it; the owner may,
  as `UI-28` and `UI-29` say. When it is in a free mode and the client is told another `mode_reset_id`
  ([`SES-50`](sessions.md)), the client MUST put it into the safe mode at once and say so: **Free modes have to
  be chosen again. This subchat is now in "{mode}".** What was typed and pasted MUST stay.
- **UI-67.** A subchat MUST begin, before its first message and also while it is empty, with one line that holds the
  present title of its main chat as a button that shows that chat:

  | When | Line |
  |---|---|
  | the subchat started with a fork; while it is empty, `can_fork` of the main chat is `true` ([`SES-54`](sessions.md)) | **The agent remembers the chat "{title}" up to this point.** |
  | otherwise | **This is just a new chat: the agent does not know the chat "{title}".** |

  The second line MUST be in the colour of an error, and the two MUST NOT differ by the colour alone. While the
  subchat is empty the line MUST follow `can_fork`; after a fork that failed (`UI-70`) it MUST stay the second one. Of
  a subchat that is created, it MUST say what `without_fork` says. The line is not an entry of the timeline.
- **UI-68.** In the list, subchats MUST stand under their main chat, indented and joined to it by a line, also in the
  archive when the main chat is archived. The group MUST fold and unfold in place; it is unfolded when the page loads,
  and showing a subchat of it unfolds it. Only the page remembers this. A folded group MUST show how many of its
  subchats are `waiting` and how many are `answering`, as two different marks, **{n} waiting for you** and
  **{n} answering…**, each only when there are any; the first MUST be visible wherever the list is shown (`UI-20`). A
  subchat archived alone MUST stand in the archive in a row of its own that names its main chat. A subchat whose main
  chat the client does not know MUST be shown as an ordinary chat.
- **UI-69.** A group MUST keep together. Sorted by the last turn it stands by the latest one among its chats that are
  shown with it; by creation or by title, where its main chat would. It is pinned when its main chat is. With
  **Waiting for me** it stands above when any of these chats is `waiting`. Its subchats are sorted among themselves by
  the same choice, which **Waiting for me** does not change.
- **UI-70.** When the first message of a subchat is refused, the client MUST show the reason and put the text and the
  pictures back into the field; the subchat stays empty. After `fork_unavailable` it MUST show the second line of
  `UI-67`, and send the next message with `without_fork` `true` ([`SES-48`](sessions.md)); **New subchat** chosen
  again MUST ask for a fork again. After `mode_unavailable` or `chat_mode_changed` it MUST show the subchat in the
  safe mode. When the main chat of an empty subchat is deleted, or `unknown_chat` answers the first message, the
  subchat MUST become an ordinary empty chat in the mode of a new chat, keep what was typed and pasted, and say **The
  chat "{title}" was deleted. This is now an ordinary new chat.** When the connection is lost before the answer,
  `UI-5` holds: the client MUST NOT send the message again by itself.

### Fake agent

The fake agent is built into the service under the name `fake`
([Agent adapters](agent-adapters.md), `ADAPTER-2`). It stands in for a real agent in tests and while
the service is being built.

- **FAKE-1.** The fake agent MUST answer every text with exactly `You said: <text>`, except a text
  that starts with `approve: `, `refuse: `, `plan: ` (`FAKE-5`, `FAKE-8`, `FAKE-10`), `recall: ` (`FAKE-15`),
  `draw: ` or `draw badly: ` (`FAKE-14`), and a message with pictures (`FAKE-13`).
- **FAKE-2.** The answer MUST be split into parts before each whitespace character (space, tab, line
  feed, carriage return, vertical tab, form feed), so there are always at least two parts and the
  parts joined give the answer back unchanged.
- **FAKE-3.** The fake agent MUST NOT start a process, use a key or make network calls.
- **FAKE-4.** The fake agent MUST be chosen with `--agent fake`, and MUST report that it does not
  execute configuration found in the repository ([`ADAPTER-9`](agent-adapters.md)).
- **FAKE-5.** For a text `approve: <rest>`, the fake agent MUST start an answer, report a tool call
  of the kind `execute` titled `echo <rest>` as `running`, and ask for approval with the title
  `Run echo <rest>`, the details `The fake agent asks to run: echo <rest>` and two options: `allow`
  (**Allow**, `allow_once`) and `decline` (**Decline**, `reject_once`). It MUST wait for the answer
  without a time limit.
- **FAKE-6.** When the owner allows, the fake agent MUST report the tool call as `done` and answer
  `You said: <rest>`; when the owner declines, it MUST report it as `declined` and answer
  `Declined: <rest>`. The answer is split as in `FAKE-2`.
- **FAKE-7.** The fake agent MUST report that it can stop an answer. Stopped while it waits for the
  owner, it MUST close the request, report the tool call as `declined` and end the answer as
  stopped.
- **FAKE-8.** For a text `refuse: <rest>`, the fake agent MUST report a tool call of the kind
  `execute` titled `<rest>` as `declined` without asking, and answer `Declined: <rest>`, split as in
  `FAKE-2`.
- **FAKE-9.** The fake agent MUST report two modes: `ask`, labelled **Ask**, safe, in which
  `read_command` goes without asking; and `sandbox`, labelled **Sandbox**, in which `read_command` and
  `change_command` go without asking. In both the owner decides the rest and `bounded_by` is
  `os_sandbox`. Both hide the places of device keys ([`ADAPTER-46`](agent-adapters.md)): the fake agent
  reads no file. It does nothing either way, and the modes change none of its answers.
- **FAKE-10.** For a text `plan: <rest>`, the fake agent MUST ask for approval with the title
  `Go on in Sandbox`, empty details and two options: `sandbox` (**Go on in Sandbox**, `allow_once`,
  mode `sandbox`) and `keep` (**Keep the mode**, `reject_once`). When the owner chooses `sandbox`, it
  MUST report the change of mode to `sandbox`; either way it then answers `You said: <rest>`.
- **FAKE-11.** The fake agent MUST list as its configuration ([`ADAPTER-41`](agent-adapters.md)) two files
  of the working folder, when they exist: `FAKE.md`, as `instructions`, and `fake-hooks.txt`, each line
  `<name>: <command>` of it as a `hook` with that name, and all other lines that are not blank together as one item
  of the kind `settings`. It MUST NOT run the commands, and the files change none of its answers.
- **FAKE-12.** The fake agent MUST act as if it kept a record of every session until the service stops, and give it
  an external id; it still resumes none ([`ADAPTER-23`](agent-adapters.md)). A record can be renamed, archived,
  unarchived and deleted, and is gone after that. For a text `record: <outcome>`, where the outcome is
  `deleted`, `gone`, `unsupported`, `busy`, `failed` or `unknown`, deleting the record of that session MUST
  answer so from then on ([`ADAPTER-49`](agent-adapters.md)). Renaming and archiving it are then done for
  `deleted`, not supported for `unsupported`, and fail for the others. The text is answered as `FAKE-1` says.
- **FAKE-13.** The fake agent MUST take pictures ([`ADAPTER-52`](agent-adapters.md)). It MUST answer a message with
  pictures, whatever its text starts with, with `You said: <text>`, a line break and `Pictures: ` followed by
  `<type> <N> bytes` for each picture in their order, joined by `, `, such as `Pictures: image/png 20480 bytes`.
- **FAKE-14.** For a text `draw: <rest>`, the fake agent MUST report a small PNG as a picture it has made
  ([`ADAPTER-56`](agent-adapters.md)), with the path `/fake/picture.png`, and answer `You said: <rest>`. For
  `draw badly: <rest>` it does the same with a content that is not a picture. It writes no file.

- **FAKE-15.** The fake agent MUST support forking a session whose record it keeps
  ([`ADAPTER-58`](agent-adapters.md)). For a text `recall: <rest>` it MUST answer `I remember: ` and the earlier texts
  of the session whose answers have ended, joined by `, `; those of the session it was forked from come first. For a
  text `fork: fails`, forking that session MUST fail from then on; the text is answered as `FAKE-1` says.

## Messages

The exact format of each message is the JSON Schema
[`protocol/schema/crawdad-protocol.schema.json`](../protocol/schema/crawdad-protocol.schema.json).

| `type` | Direction | Fields besides `type` | Meaning |
|---|---|---|---|
| `"service.ready"` | service → client | `can_stop` (boolean), `markdown_version` (`MAJOR.MINOR`), `modes` (at least one [mode](#mode)), `new_chat_mode` (the id of a mode), `mode_reset_id` ([`SES-50`](sessions.md)), `folder_trusted` (boolean) | sent right after the connection opens; whether `turn.stop` works; the version of the Markdown dialect of the answers ([`MD-19`](markdown.md)); the modes and the mode of a new chat; whether the folder is trusted (`MSG-3`) |
| `"user.message"` | client → service | `session_id` or, for the first text of a new chat, `draft_id`; `text` (not empty, unless there are `pictures`); `mode_id`; `pictures` (may be absent, [Pictures in the chat](pictures.md#messages)); for the first text of a subchat also the fields of [Chats](sessions.md#messages) | a text for the agent, in the mode the client showed ([`SES-30`](sessions.md)) |
| `"approval.answer"` | client → service | `session_id`, `request_id`, `option_id` | the owner's choice for an open request |
| `"turn.stop"` | client → service | `session_id` | stop the answer under way |
| `"agent.message.start"` | service → client | `session_id`, `message_id` | the agent starts an answer |
| `"agent.message.delta"` | service → client | `session_id`, `message_id`, `text` (may be empty) | the next part of the answer |
| `"agent.message.end"` | service → client | `session_id`, `message_id` | the answer is complete |
| `"agent.message.stopped"` | service → client | `session_id`, `message_id` | the answer was stopped by the owner |
| `"agent.tool"` | service → client | `session_id`, `message_id`, `tool_id`, `kind`, `title`, `status` | a tool call of the agent starts or changes its status |
| `"agent.approval.request"` | service → client | `session_id`, `message_id`, `request_id`, `tool_id` (may be absent), `kind`, `title`, `details` (may be empty), `options` (at least one `{id, label, kind}`, with `mode_id` when the option changes the mode, [`SES-33`](sessions.md)) | the agent asks the owner |
| `"agent.approval.closed"` | service → client | `session_id`, `message_id`, `request_id` | a request was closed without the owner's answer |
| `"error"` | service → client | `session_id` or `draft_id` (may be absent, `MSG-8`), `code` ([Codes of errors](#codes-of-errors)), `item_kind` (only for `configuration_item_too_long`), `message` | the last message from the client was rejected |
| `"pairing.request"` | service → client | `request_id`, `name`, `address`, `user_agent` (may be `null`), `check`, `expires_in` (seconds) | a new device waits for a confirmation (`MSG-22`) |
| `"pairing.answer"` | client → service | `request_id`, `confirm` (boolean) | the owner confirms or declines the new device (`MSG-23`) |
| `"pairing.closed"` | service → client | `request_id`, `outcome` (`confirmed`, `declined`, `expired`, `left`, `no_confirmer`, `failed`), `device` (only for `confirmed` and `declined`) | the wait ended (`MSG-24`) |
| `"pairing.notice"` | service → client | `name`, `address`, `at` (time, RFC 3339) | a device was paired (`MSG-25`) |

The messages of the list of chats, of the timeline and of the mode of a chat are in
[Chats](sessions.md#messages); those of trust in the folder are in
[Trust in the working folder](folder-trust.md#messages); those of the changed files are in
[The changes in the working folder](changes.md#messages); those of pictures, `agent.picture` among them, are
in [Pictures in the chat](pictures.md#messages).

### Mode

| Field | Value |
|---|---|
| `id`, `label`, `description` | as the adapter gives them ([`ADAPTER-30`](agent-adapters.md)) |
| `unasked` | an array of `edit`, `read_command`, `change_command`, `outside`; `null` when not known |
| `decides` | `owner`, `model`, `nobody`; `null` when not known |
| `bounded_by` | `os_sandbox`, `agent_rules`, `none`; `null` when not known |
| `safe` | boolean |
| `hides_paths` | boolean ([`ADAPTER-46`](agent-adapters.md)) |
| `available` | boolean ([`SES-31`](sessions.md)) |
| `unavailable_because` | when `available` is `false`: `data_directory`, `home_folder` or `keys_unprotected` |

### Codes of errors

| `code` | When |
|---|---|
| `invalid_message` | the text is not a message a client may send |
| `unknown_cursor` | the cursor of a list, a timeline, the question about trust or the changes is not one the service gave |
| `unknown_chat` | no chat has this `session_id` |
| `chat_not_open` | this connection does not have the chat open |
| `unknown_request` | the request was never sent to this connection, or is closed |
| `unknown_option` | the option is not one of the request |
| `cannot_stop` | the agent cannot stop an answer |
| `folder_untrusted` | the owner has not trusted the working folder |
| `new_chat_mode_changed` | the mode of new chats is not the one the client showed |
| `chat_mode_changed` | the mode of the chat is not the one the client showed, or it showed an empty subchat in a free mode with an old `mode_reset_id` ([`SES-50`](sessions.md)) |
| `too_many_new_chats` | the limit of new chats from one device |
| `too_many_answers` | every live session is busy |
| `chat_not_created` | the chat could not be written |
| `fork_unavailable` | the agent could not fork the session of the main chat, or did not in time; no subchat was created ([`SES-48`](sessions.md)) |
| `timeline_unreadable` | the timeline of the chat could not be read |
| `text_not_kept` | the text could not be written to the timeline, or its chat could not leave the archive, and it was not sent to the agent |
| `picture_gone` | a picture of the message is not there for this device; the message was not sent to the agent |
| `agent_not_released` | the agent has not let go of an answer that was stopped |
| `agent_failed` | the agent could not answer |
| `agent_mode_not_changed` | the agent could not change its mode for this text |
| `mode_unavailable` | the mode is unknown or not available |
| `mode_changes_too_often` | the limit of changes of the mode of a chat |
| `mode_not_saved` | the mode of the chat could not be written |
| `new_chat_mode_not_saved` | the mode of new chats could not be written |
| `chat_not_saved` | the name of the chat, or that it is pinned or archived, could not be written |
| `chat_busy` | the chat is to be archived while an answer is under way in it, or in a subchat that goes with it |
| `chat_archived` | an archived chat is to be pinned |
| `subchat_not_pinned` | a subchat is to be pinned ([`SES-51`](sessions.md)) |
| `chat_changed` | a turn has started since the owner was shown the chat that is to be deleted, or its subchats are not those the owner was shown |
| `chat_deleting` | the chat is being deleted |
| `agent_record_busy` | another program holds the agent's record of the chat, which was not deleted |
| `agent_delete_failed` | the agent could not delete its record of the chat |
| `agent_delete_unknown` | the agent did not say in time whether it deleted its record of the chat |
| `chat_not_deleted` | a file of the chat could not be deleted |
| `device_unpaired` | the device was unpaired meanwhile |
| `folder_changed` | what is trusted is not what the folder holds now |
| `folder_replaced` | the working folder became another one while it was read |
| `folder_unreadable` | the working folder cannot be read |
| `trust_not_saved` | the trust could not be written |
| `configuration_unlisted` | the adapter failed to list the configuration and gave no reason |
| `configuration_item_too_long` | an item does not fit a page; `item_kind` is its kind ([Item](folder-trust.md#item)) |
| `adapter_message` | the adapter gave the reason, and `message` holds it ([`LANG-13`](language.md)) |
| `pairing_request_closed` | the request to confirm a new device was never sent to this connection, or is closed (`MSG-23`) |
| `unknown_revision` | the service does not have this revision of the changes, or no such file in it ([`CHG-12`](changes.md)) |
| `change_unavailable` | the lines of this changed file cannot be given ([Entry](changes.md#entry), `CHG-9`) |

A code MUST NOT be reused with another meaning. A new kind of failure gets a new code in the same pull request.

### Languages of code

The languages of `UI-44`, in the order of the list, after **Plain text**. A language is added by a row here and
an entry in the client's table of languages.

| Shown as | Names in the info string |
|---|---|
| **Plain text** | `text`, `txt`, `plain`, `plaintext` |
| **Bash** | `bash`, `sh`, `shell`, `zsh` |
| **Diff** | `diff`, `patch` |
| **Java** | `java` |
| **JavaScript** | `javascript`, `js`, `jsx`, `mjs`, `cjs` |
| **JSON** | `json`, `jsonc` |
| **Python** | `python`, `py`, `python3` |
| **TypeScript** | `typescript`, `ts`, `tsx`, `mts`, `cts` |
| **YAML** | `yaml`, `yml` |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `UI-66`, `UI-67`, `UI-70`, and what `UI-16`, `UI-23`, `UI-27`, `UI-29`, `UI-32`, `UI-40`, `UI-60`, `UI-63` and `UI-64` say of subchats | The client shows subchats in the list and cannot start one: the menu has no **New subchat**. Above the conversation and in it nothing tells a subchat from another chat, and the question before a deletion does not speak of subchats. | #266 |
