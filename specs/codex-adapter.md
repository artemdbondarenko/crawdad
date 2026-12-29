# The codex adapter

The adapter `codex` lets the owner talk to their own Codex CLI from a client. It is a jar of this
repository that the owner puts into the folder of adapters ([Agent adapters](agent-adapters.md)) and
chooses with `--agent codex`. Why this agent and on what terms is in
[ADR-0008](../docs/adr/0008-codex-cli-adapter.md); the adapter keeps and resumes the threads of the
owner's chats as [ADR-0012](../docs/adr/0012-session-registry.md) asks of an adapter that resumes
sessions. Its modes, its permission profiles and what it lists for the trust in the working folder are in
[ADR-0023](../docs/adr/0023-codex-approval-modes.md).

Area of this file: `CODEX`.

Codex answers texts and, in the mode of the chat (`CODEX-22`), reads and works in the working folder;
everything else it asks the owner to approve from the client ([ADR-0009](../docs/adr/0009-approvals-and-tool-events.md)). How a text, its answer,
tool calls and requests for approval travel between a client and the service is in
[Conversation with the service](conversation.md); this file says how the adapter turns them into the
protocol of `codex app-server`.

## What this protects against

- **Changes the owner did not approve.** Codex works under the permission profile of the mode of the
  chat, with a policy that asks before anything else (`CODEX-4`, `CODEX-5`, `CODEX-20`). In the safe
  mode the profile only reads; in *Work in the folder* it also writes the working folder and the caches of
  build tools, but not the files Codex reads as its own configuration, `.git`, the network or anything
  else (`CODEX-22`). Every request of Codex for a command, a
  change of files or more permissions goes to the owner, and the adapter answers it only with the
  owner's choice (`CODEX-8`). Codex can also let an agent of its own decide instead of asking
  (`approvals_reviewer` `auto_review`), and the configuration of a repository the owner trusts can
  turn that on; the adapter sets the owner as the reviewer over it (`CODEX-5`). A request to change
  files shows the change (`CODEX-13`).
- **An agent that reads the keys of the owner's devices or the owner's secrets.** Codex works under a
  permission profile that forbids reading the places where clients on this machine keep their device
  keys, and `~/.ssh`, `~/.aws`, `~/.gnupg` and `~/.codex/auth.json`, in every mode (`CODEX-20`); neither
  an approval of the owner nor a rule of the owner's Codex opens them. The adapter checks that Codex took
  the profile of the mode of the chat (`CODEX-21`). Its sandbox also keeps commands from connecting to
  Unix sockets and from seeing other processes, so neither the control socket nor a running browser
  gives the key away. The protection rests on the sandbox of Codex CLI `0.172.0`; a server of tools or a
  hook of Codex runs outside it.
- **A rule that outlives the session.** The adapter offers no answer that leaves a rule behind for
  later commands or network hosts, even when Codex proposes one (`CODEX-12`); such rules are made in
  Codex CLI itself.
- **Work that goes on after the owner has left.** When the service ends the session of a chat, the
  adapter declines an open request, stops the turn and lets go of the thread (`CODEX-15`).
- **A thread that comes back on other terms.** Resuming a thread and every turn give Codex the
  working folder, the profile of the mode and the approval policy of the current run again, whatever the thread
  was started with or changed to outside Crawdad (`CODEX-17`). The adapter resumes only the threads
  the service names from its registry, and resumes nothing in place of a thread that is busy or gone
  (`CODEX-18`).
- **What the owner allowed before a change of mode.** A change of mode reopens the thread under the
  profile of the new mode before the next text, which also drops what was allowed for the session
  (`CODEX-23`). The profiles have names no file can know in advance (`CODEX-20`).
- **Codex in the working folder before it is trusted.** `codex app-server` runs in an empty folder of
  its own outside every repository, and the working folder is first named to Codex when a session opens
  (`CODEX-2`).
- **A configuration of the repository the owner did not see.** The adapter lists every file Codex reads
  by itself, every entry of `.codex/config.toml` as an item of its own, and the version of Codex; a
  change of any of them, or of a file of the repository that a listed command runs, takes the trust away
  (`CODEX-24`).
- **Threads that other OS users can read.** Codex writes the threads it keeps under its home folder;
  the adapter starts `codex app-server` so that what it creates is open to the owner only
  (`CODEX-19`).
- **A service that starts but cannot answer.** A missing Codex CLI or a Codex CLI that is not signed
  in is found at start, and the service refuses to start with a line that says what to do
  (`CODEX-3`), instead of failing at the first text.
- **An answer that never ends.** A Codex CLI that keeps running but stops talking fails the text
  after a bounded wait, and the turn is stopped (`CODEX-11`), so the client gets an error instead of
  an answer that waits forever. Waiting for the owner is not silence of Codex.
- **Reaching into Codex's own data.** The adapter uses only the documented protocol and never reads
  or writes Codex's files, sessions or credentials (`CODEX-9`).
- **A path that reads as something else.** A link of Codex to a local file becomes the path in a
  code span, written so that no character of the path can close it (`CODEX-16`); the rules of
  safety of the answer are the client's ([`MD-16`](markdown.md)).

Not protected against:

- **What Codex reads.** Codex reads every file of the owner's OS user but the closed places, in every
  mode, and the instructions and skills of the repository (`CODEX-10`). It applies the MCP servers, hooks
  and rules of the repository only when the owner has trusted the project in Codex CLI itself, and then
  also in Crawdad.
- **The owner's own configuration of Codex.** Rules and MCP servers the owner set up in Codex CLI act in
  both modes, outside the limits of the mode; the descriptions of the modes say so.
- **What the agent leaves for the owner's tools.** In *Work in the folder* the agent may write a git hook
  outside `.git`, such as in `.husky`, or put into a cache of a build tool what a build of another project
  runs later. The description of the mode says so.
- **What Codex sends to OpenAI.** Everything Codex reads may be sent to OpenAI under the owner's own
  agreement with OpenAI.
- **What Codex keeps of a chat.** A thread of a chat is kept by Codex CLI in the owner's Codex home
  folder, a second copy of the conversation besides the timeline of Crawdad. Codex lists these threads
  in its own history among those of its VS Code extension. A thread has one writer at a time: while
  Crawdad holds a thread, Codex CLI cannot continue it, and while Codex CLI holds it, the chat is busy
  in Crawdad (`CODEX-18`). After the adapter lets go of a thread, Codex keeps its writer for another 30
  to 60 seconds (Codex CLI `0.172.0`). A chat continued in Codex CLI is remembered by Codex, but the
  timeline of Crawdad does not show it.
- **What a subchat keeps.** A fork is one more thread in the owner's Codex home folder, with the conversation of the
  main chat in it. Codex does not delete a thread while forks of it exist.

## Scenarios

### S-CODEX-1. A question answered by Codex

Covers: `CODEX-1`, `CODEX-2`, `CODEX-4`, `CODEX-6`, `ADAPTER-10`, `ADAPTER-12`.

1. Codex CLI is installed and on `PATH`, and signed in with an API key
   (`printenv OPENAI_API_KEY | codex login --with-api-key`). The owner has built
   `codex-adapter-0.1.0.jar` from this repository and copied it into
   `~/.local/share/crawdad/adapters/`.
2. The owner starts the service with `--agent codex --workdir ~/src/project`.
3. The service starts one `codex app-server` in an empty folder of its runtime directory, and writes an INFO entry that the adapter is `codex`,
   from that jar, works in `/home/owner/src/project` and executes configuration found in the
   repository.
4. A paired client sends *What does this project do?* as the first text of a new chat. The adapter
   starts a thread for it. The client gets `session.opened`, `agent.message.start`, then the answer
   of Codex in parts as Codex writes it, then `agent.message.end` ([`S-MSG-1`](conversation.md)).

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Service and adapter
    participant X as codex app-server
    Note over S,X: at start
    S->>X: initialize, initialized
    S->>X: account/read
    X-->>S: account: apiKey
    Note over C,X: the first text of a new chat
    C->>S: user.message (draft_id)
    S->>X: thread/start (cwd, profile of the mode, on-request, threadSource)
    X-->>S: thread.id, activePermissionProfile
    S-->>C: session.opened
    S->>X: turn/start (threadId, text, cwd, on-request)
    S-->>C: agent.message.start
    X-->>S: item/agentMessage/delta ×n
    S-->>C: agent.message.delta ×n
    X-->>S: turn/completed
    S-->>C: agent.message.end
```

### S-CODEX-2. The owner allows Codex to change a file

Covers: `CODEX-5`, `CODEX-6`, `CODEX-8`, `CODEX-12`–`CODEX-14`, `MSG-16`, `MSG-17`.

1. A client connected as in `S-CODEX-1` sends *Create hello.txt with the word hello*.
2. Codex answers that it will create the file. Inside the answer the client shows the tool call
   Codex starts, and a request for approval with what Codex wants to do — a command, or the change
   of `hello.txt` with its diff — and the options **Allow**, **Allow for this session**,
   **Decline** and **Decline and stop**.
3. The owner presses **Allow**. The tool call is shown as done, `hello.txt` holds `hello`, and
   Codex ends its answer.

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Service and adapter
    participant X as codex app-server
    C->>S: user.message
    S->>X: turn/start
    X-->>S: item/started (fileChange, changes)
    S-->>C: agent.tool (edit, running)
    X->>S: item/fileChange/requestApproval (itemId)
    S-->>C: agent.approval.request (diff, 4 options)
    C->>S: approval.answer (accept)
    S->>X: {decision: "accept"}
    X-->>S: item/completed (completed)
    S-->>C: agent.tool (edit, done)
    X-->>S: turn/completed
    S-->>C: agent.message.end
```

### S-CODEX-3. Codex CLI is not signed in

Covers: `CODEX-3`, `ADAPTER-13`, `START-1`.

1. Codex CLI is installed but not signed in, and `OPENAI_API_KEY` is not set. The owner starts the
   service with `--agent codex`.
2. The service prints one line that Codex CLI is not signed in and how to sign in with an API key,
   and exits with code `1`. It listens on no address, and no `codex` process is left running.

### S-CODEX-4. Codex CLI stops

Covers: `CODEX-7`, `MSG-9`.

1. A client is connected as in `S-CODEX-1`. The `codex app-server` process ends: it is killed, or
   Codex CLI is updated under it.
2. An answer that was arriving stops, and the client gets `error`. Every later text, from any
   client, gets `error` too, until the owner restarts the service.

### S-CODEX-5. Codex goes silent

Covers: `CODEX-11`, `MSG-9`.

1. A client connected as in `S-CODEX-1` sends a text. Codex accepts the turn and then stops sending
   anything about it.
2. The client gets `error`, and the adapter asks Codex to stop the turn. The connection stays open;
   the next text starts a new turn.

### S-CODEX-6. The owner declines

Covers: `CODEX-8`, `CODEX-14`.

1. As in `S-CODEX-2`, Codex asks for approval to create `hello.txt`.
2. The owner presses **Decline**. The tool call is shown as declined. Codex goes on with the turn
   and says that it could not create the file; no file has been created.

### S-CODEX-7. The owner stops Codex

Covers: `CODEX-7`, `CODEX-15`, `MSG-18`.

1. As in `S-CODEX-2`, Codex asks for approval. The owner presses **Stop**.
2. The request closes and the answer ends as stopped, not as an error. No file has been created.
   The next text starts a new turn in the same thread.

### S-CODEX-8. The owner closes the last tab

Covers: `CODEX-15`, `ADAPTER-14`, [`SES-13`](sessions.md).

1. As in `S-CODEX-2`, Codex asks for approval. The owner closes the tab; no other client of the owner
   is connected.
2. The adapter declines the request, stops the turn and lets go of the thread. No file has been
   created, and Codex does nothing more in that turn. The chat stays in the list, and its thread can
   be resumed (`S-CODEX-9`).

### S-CODEX-9. A chat resumed after a restart

Covers: `CODEX-4`, `CODEX-17`, [`ADAPTER-26`](agent-adapters.md), [`SES-9`](sessions.md).

1. The owner has a chat with Codex in `~/src/project`. The owner stops the service and starts it
   again with `--agent codex --workdir ~/src/project`.
2. The owner opens the chat and asks *What did I ask you before?*.
3. The adapter resumes the thread of the chat with `thread/resume`, giving the working folder, the
   profile of the mode of the chat and the policy `on-request` again, and sends the text with
   `turn/start`, which gives the folder and the policy once more. Codex answers with the context of the chat.

### S-CODEX-10. A thread open in Codex CLI

Covers: `CODEX-18`, [`ADAPTER-27`](agent-adapters.md), [`SES-9`](sessions.md).

1. The chat has no live session. The owner has opened its thread in Codex CLI on the same computer.
2. The owner sends a text in the chat from a client. `thread/resume` is answered with an error that
   the thread already has an active writer; the adapter reports the session as busy, and the client
   says that the chat is open elsewhere. No turn starts.
3. The owner quits Codex CLI and sends the text again; it is answered with the context of the chat.
4. Had the thread been deleted from Codex's home folder instead, `thread/resume` would be answered
   that no rollout was found; the adapter reports the session as gone, and the service starts a new
   thread with a note that the agent does not remember the messages above.

### S-CODEX-11. Codex works in the folder

Covers: `CODEX-20`, `CODEX-22`, [`SES-28`](sessions.md).

1. The owner trusts the working folder and sets the chat to **Work in the folder**, confirming the
   warning before a free mode.
2. The owner asks *Rename the function and run the tests*. Codex changes the files and runs the tests;
   the tests write into `~/.m2` and the working folder. No request for approval comes.
3. Codex wants to download a package and to add a line to `AGENTS.md`. Both come to the owner as
   requests for approval.
4. Codex tries to read `~/.ssh/id_ed25519`. The command fails, and no request comes.

### S-CODEX-12. A change of mode

Covers: `CODEX-21`, `CODEX-23`, [`SES-29`](sessions.md).

1. The owner allowed a command for the session in **Work in the folder** and sets the chat back to
   **Ask before changes**.
2. The owner sends a text. The adapter lets go of the thread, waits until Codex closes it, about a
   minute, and resumes it under the safe profile; meanwhile the answer has not started. Then the answer
   runs, and the same command is a request again.
3. Had the thread not closed within 90 seconds, the text would fail, and the next text would try again.
   Had Codex CLI held the thread, the chat would be busy and keep its new mode.

### S-CODEX-13. What Codex would read

Covers: `CODEX-24`, [`TRUST-6`](folder-trust.md), [`TRUST-7`](folder-trust.md).

1. The repository has `AGENTS.md`, a skill in `.agents/skills`, and a `.codex/config.toml` with an MCP
   server that runs `scripts/mcp.sh`, a variable and the key `notify`.
2. The owner opens the page of trust. It shows, first, the hook of `notify`, the MCP server and the
   variable, each as an item of its own, then the skill, the instructions, and an item `Codex 0.172.0`.
3. A later commit changes `scripts/mcp.sh` only. The folder is no longer trusted, and the page shows the
   MCP server as changed.
4. A commit replaces `.agents/skills` with a link to a folder elsewhere. The page of trust says that the
   list cannot be made and names the link; the owner cannot trust the folder until it is gone.

### S-CODEX-14. A picture for Codex

Covers: `CODEX-25`, `CODEX-26`, [`ADAPTER-52`](agent-adapters.md), [`ADAPTER-53`](agent-adapters.md).

1. The owner pastes two screenshots and sends *What moved between these?*. Codex gets the text and both pictures in
   one turn and answers from what it sees.
2. The owner sends a third screenshot without a text. Codex gets it alone.
3. The owner's Codex is set to a model without pictures. The owner sends a screenshot in a new chat; Codex gets the
   text with a line that there was a picture, and the chat says that the agent has not seen it.

### S-CODEX-15. A subchat of a chat with Codex

Covers: `CODEX-28`, [`SES-48`](sessions.md).

1. Codex is answering the third text of a chat in *Work in the folder*. The owner starts a subchat and chooses *Ask
   before changes* for it.
2. The adapter sends `thread/fork` with the second turn as `lastTurnId` and the profile of *Ask before changes*. The
   new thread knows the first two texts with their answers; Codex asks before it changes a file. The turn of the main
   chat goes on.

## Requirements

### The jar

- **CODEX-1.** The module `codex-adapter` of this repository MUST build one jar, named
  `codex-adapter-<version>.jar`, that names its adapter `codex` and is built for the version of the
  adapter contract of the same build ([Adapter jar](agent-adapters.md#adapter-jar)). It MUST depend
  on nothing of the service but the adapter interface, and hold every library it needs
  ([`ADAPTER-11`](agent-adapters.md)). It is not built into the service.

### Starting and stopping Codex

- **CODEX-2.** When the service creates the adapter, the adapter MUST start the `codex` found on the
  `PATH` of the service as `codex app-server`, talking over its standard input and output, in the
  folder `codex` of the runtime directory the service gives ([`ADAPTER-55`](agent-adapters.md)),
  never in the working folder ([`ADAPTER-40`](agent-adapters.md)). Before it starts the process, it MUST
  create that folder empty and open to the owner's OS user only, and MUST refuse to start
  ([`ADAPTER-13`](agent-adapters.md)), naming the folder, when the folder lies inside a repository: it or a
  folder above it holds `.git`. The markers of the owner's Codex are not known before Codex runs. The path of the folder MUST NOT be shown anywhere else. It MUST send `initialize`, then `initialized`,
  then `account/read`. It MUST start one such process for the whole life of the service, and MUST
  stop it when the service stops. The process MUST be started as `CODEX-19` says.
- **CODEX-3.** The adapter MUST refuse to start ([`ADAPTER-13`](agent-adapters.md)) when no `codex`
  is on `PATH`; when the process ends, or does not answer `initialize` or `account/read` in time
  (`CODEX-11`), or answers either with an error; or when `account/read` reports no account. The
  line MUST say which of these it is and what fixes it: installing Codex CLI, signing in with
  `codex login --with-api-key`, or, when Codex CLI fails, checking that `codex app-server` runs.
  Before it refuses, the adapter MUST stop the process it started.

- **CODEX-19.** The adapter MUST start `codex app-server` with the file mode creation mask `077`, so
  that the files and folders Codex creates for its threads are open to the owner's OS user only
  ([`ADAPTER-28`](agent-adapters.md)); without it Codex CLI `0.172.0` creates them `0664` in folders
  `0775`. The adapter MUST NOT change files Codex has already created (`CODEX-9`).

### Sessions and texts

- **CODEX-20.** Every thread MUST be given two permission profiles in its `config`, named
  `crawdad-default-<r>` and `crawdad-folder-<r>`, where `<r>` is a random part of at least 64 bits made
  anew at every start of the process, and the profile of the mode of its chat as `default_permissions`.
  Both MUST forbid (`deny`) every place the service gives ([`ADAPTER-45`](agent-adapters.md)) and
  `~/.ssh`, `~/.aws`, `~/.gnupg` and `~/.codex/auth.json`. `crawdad-default-<r>` MUST extend `:read-only`.
  `crawdad-folder-<r>` MUST extend `:workspace`, set `:slash_tmp` and `:tmpdir` to `read`, set to `read`
  the files `AGENTS.md`, `AGENTS.override.md` and those of the names of `project_doc_fallback_filenames`
  in the working folder, and set to `write` `~/.m2`, `~/.cache`, `~/.npm` and `~/.gradle`. The profiles
  are passed as configuration of the thread, which the configuration of the working folder does not
  override.
- **CODEX-21.** When the answer to `thread/start`, `thread/resume` or `thread/fork` does not name the profile of the
  mode of its chat as its `activePermissionProfile`, the adapter MUST let go of the thread, and the texts
  of the session MUST fail ([`MSG-9`](conversation.md)). When `thread/settings/updated` names another
  profile, or none, during a turn, the adapter MUST stop the answer ([`ADAPTER-47`](agent-adapters.md)).
  Codex CLI `0.172.0` sends no such notification without the experimental API.
- **CODEX-22.** The adapter MUST report these modes ([`ADAPTER-30`](agent-adapters.md)), in this order:

  | Id | Label | `unasked` | `decides` | `bounded_by` | `safe` | `hides_paths` | Profile |
  |---|---|---|---|---|---|---|---|
  | `ask` | `Ask before changes` | `read_command` | `owner` | `os_sandbox` | `true` | `true` | `crawdad-default-<r>` |
  | `folder` | `Work in the folder` | `edit`, `read_command`, `change_command`, `outside` | `owner` | `os_sandbox` | `false` | `true` | `crawdad-folder-<r>` |

  The description of both MUST say that rules and MCP servers the owner set up in Codex CLI can run a
  command outside the limits of the mode; that Codex applies the MCP servers, hooks and rules of the
  repository only when the owner trusted the project in Codex CLI; that reading outside the working folder
  is open, and the places of device keys, `~/.ssh`, `~/.aws`, `~/.gnupg` and `~/.codex/auth.json` are
  closed, so that the owner pushes over SSH and signs with GPG outside the agent. The description of
  `folder` MUST also say that a commit, the network, writing outside the folder but the caches of build
  tools, and changing `.git`, `.codex`, `.agents`, `.aws` and the files of instructions of the folder ask
  the owner; and that the owner's own tools may later run what the agent writes into the folder or the
  caches, such as a git hook outside `.git`.
- **CODEX-23.** To drop the grants of a session ([`ADAPTER-36`](agent-adapters.md)), the adapter MUST
  send `thread/unsubscribe` and wait for `thread/closed` of the thread for at most 90 seconds; when it does
  not close in time, `dropSessionGrants` MUST throw. Before the next turn of the session it MUST resume the
  thread as `CODEX-17` says, with the profile of the mode of that text. When that fails, or the thread is
  busy (`CODEX-18`), the text MUST fail with the reason, the chat keeps its mode, and the next text tries
  again.

- **CODEX-4.** A session MUST be one thread of Codex, started with `thread/start` with the working
  folder as `cwd`, the permission profiles of `CODEX-20` in `config`, `approvalPolicy` `on-request`,
  `approvalsReviewer` `user` and `threadSource` `crawdad`, without `sandbox` and without `ephemeral`
  `true`, so that Codex keeps the thread. The
  id of the thread is the external id of the session ([`ADAPTER-23`](agent-adapters.md)).
- **CODEX-5.** The adapter MUST NOT start or resume a thread, or start a turn, with `approvalPolicy`
  `never`, with a sandbox other than a profile of `CODEX-20`, or without `approvalsReviewer` `user`. When the
  answer to `thread/start` or `thread/resume` does not name `user` as its `approvalsReviewer`, as when
  an administrator of Codex CLI requires another, the adapter MUST let go of the thread, and the texts
  of the session MUST fail ([`MSG-9`](conversation.md)).
- **CODEX-17.** The adapter MUST resume a session with `thread/resume` with the external id as
  `threadId`, the working folder as `cwd`, the permission profiles of `CODEX-20` in `config`,
  `approvalPolicy` `on-request` and `approvalsReviewer` `user`, without `sandbox`, and MUST send every
  `turn/start`, of a new thread or a resumed one, with the working folder as `cwd`, `approvalPolicy`
  `on-request` and `approvalsReviewer` `user`, without `sandboxPolicy`: Codex CLI `0.172.0` reports no
  profile after a turn that carries one. These come from the run of the service
  ([`ADAPTER-26`](agent-adapters.md)), never from the thread.
- **CODEX-18.** When `thread/resume` is answered with an error that the thread already has an active
  writer, the adapter MUST report the session as busy; when it is answered that no rollout was found
  for the thread, as gone ([`ADAPTER-27`](agent-adapters.md)). Any other error, or no answer in time
  (`CODEX-11`), MUST fail the text ([`MSG-9`](conversation.md)). The adapter MUST NOT call
  `thread/list`, `thread/read` or any other method to find or open a thread the service did not name
  ([`ADAPTER-25`](agent-adapters.md)).
- **CODEX-6.** A text MUST be sent as `turn/start` with one input of type `text`, and pictures as `CODEX-25` says. The answer starts
  when Codex accepts the turn. Every `item/agentMessage/delta` of the turn MUST become one part of
  the answer, in the order Codex sends them, except for the text `CODEX-16` converts or holds back; a
  part with no text is not sent. When a turn has more than one agent message, the part
  that starts the next message MUST be preceded by a part `"\n\n"`. `turn/completed` with the status
  `completed` ends the answer.
- **CODEX-25.** The pictures taken for a text ([`ADAPTER-53`](agent-adapters.md)) MUST go into the same `turn/start`, each
  as one input of type `image` with a `data:` URL of its type and content, in their order after the text. With an empty
  text there is no input of type `text`. A failure MUST NOT repeat a picture ([`ADAPTER-54`](agent-adapters.md)). Codex CLI
  `0.180.0` accepts a picture it cannot decode and gives its model a note in its place, without a word to the adapter;
  the chat does not show that.
- **CODEX-26.** The adapter MUST answer that pictures are not supported ([`ADAPTER-52`](agent-adapters.md)) only when Codex
  has said so of the model of the thread: its `inputModalities` in `model/list` do not hold `image`. Any other model is
  taken to support them. The model and its provider are those of the answer to `thread/start` or `thread/resume`, then of
  `thread/settings/updated`. The adapter MUST ask for every page of `model/list`, hidden models included, each time it opens
  a thread, and MUST NOT make the session or a text wait for it. When there is no list, it writes a warning.
- **CODEX-27.** An `item/completed` with an item of the type `imageGeneration` MUST be reported as a picture
  ([`ADAPTER-56`](agent-adapters.md)): the content is `result`, in base64, and the path is `savedPath` when there is
  one. When
  there is no `result`, or it is not base64, the picture is reported without content. An item with a `failure` MUST NOT be
  reported: Codex tells of it in its text. An item of the type `imageView` is a picture Codex has only looked at.
- **CODEX-7.** The answer to a text fails ([`MSG-9`](conversation.md)) when `turn/start` is answered
  with an error, when the turn completes with another status than `completed` — except a turn the
  owner stopped (`CODEX-15`) — or when the process ends. Once the process has ended, the adapter
  MUST fail every later text and every new or resumed session without starting Codex again.

- **CODEX-11.** The adapter MUST NOT wait for Codex without a time limit. The answer to a text MUST
  also fail ([`MSG-9`](conversation.md)) when Codex does not answer `turn/start` in time, or sends
  no notification about the turn for too long. While a request of the turn waits for the owner,
  Codex is not silent: the adapter MUST NOT fail the text or stop the turn for that wait
  ([`MSG-19`](conversation.md)). A turn that was asked to stop MUST end the answer as stopped in a
  much shorter time, also when Codex says nothing of its end. When a turn Codex has accepted goes silent, the
  adapter MUST ask Codex to stop it with `turn/interrupt`, and the same when Codex accepts a turn only
  after its text has failed. Whatever Codex sends later about a turn
  whose text has failed MUST NOT become part of another answer. When Codex does not answer
  `thread/start` or `thread/resume` in time, the session has no thread, and its texts fail; for `thread/fork` see
  `CODEX-28`. The limits are not part of the contract.

- **CODEX-28.** The adapter MUST support forking ([`ADAPTER-58`](agent-adapters.md)). It MUST fork a thread with
  `thread/fork`, with the external id as `threadId` and everything else as `CODEX-4` says for `thread/start`; the id
  of the new thread is the external id of the fork. While a turn of the thread is under way, it MUST name in
  `lastTurnId` the last turn that has ended, known from `turn/completed` or from the answer to `thread/resume`; when
  there is none, there is no fork. A thread in the archive of Codex MUST be taken out with `thread/unarchive` first.
  An error, an answer that does not meet `CODEX-21`, or no answer in time (`CODEX-11`) MUST be reported as a failure
  ([`ADAPTER-59`](agent-adapters.md)). A thread that comes later, or that does not meet `CODEX-21`, MUST be let go of
  with `thread/unsubscribe`.

### What Codex asks

- **CODEX-8.** The adapter MUST pass every request of Codex for approval of a command
  (`item/commandExecution/requestApproval`), a change of files (`item/fileChange/requestApproval`)
  or more permissions (`item/permissions/requestApproval`) to the owner as a request for approval
  ([`MSG-16`](conversation.md)), and answer Codex with the choice of the owner (`CODEX-12`). It MUST
  answer the older `execCommandApproval` and `applyPatchApproval` with `denied`, and every other
  request of Codex with a JSON-RPC error. It MUST NOT approve anything by itself
  ([`ADAPTER-15`](agent-adapters.md)).
- **CODEX-12.** The options MUST be these, and no others, whatever Codex proposes:

  | Request | Option (id, label, kind) | Answer to Codex |
  |---|---|---|
  | a command or a change of files | `accept`, *Allow*, `allow_once` | `{decision: "accept"}` |
  | | `acceptForSession`, *Allow for this session*, `allow_always` | `{decision: "acceptForSession"}` |
  | | `decline`, *Decline*, `reject_once` | `{decision: "decline"}` |
  | | `cancel`, *Decline and stop*, `reject_once` | `{decision: "cancel"}` |
  | more permissions | `turn`, *Allow for this turn*, `allow_once` | the permissions asked for, `scope: "turn"` |
  | | `session`, *Allow for this session*, `allow_always` | the permissions asked for, `scope: "session"` |
  | | `decline`, *Decline*, `reject_once` | `{permissions: {}}` |

  The adapter MUST NOT offer `acceptWithExecpolicyAmendment` or `applyNetworkPolicyAmendment`.
- **CODEX-13.** The request MUST show what Codex asks for: for a command, the command and the folder
  it runs in, with the reason Codex gives; for a change of files, the path and the diff of every
  change of the `fileChange` item of the same `itemId`, taken from `item/started`, and the folder
  Codex asks to write in for the rest of the session (`grantRoot`), if any; for more permissions, the
  folders and the network access asked for. A request for a command that is about access to a host
  (`networkApprovalContext`) MUST say so and name the host and the protocol, and one that is about
  input for a command already running (`kind` `writeStdin`) MUST say so; neither may look like a
  request to run a command. The `kind` of the request is `execute` for a command, `edit` for a change
  of files and `other` for permissions; its `tool_id` is the `itemId`.
- **CODEX-14.** The adapter MUST report a tool call for every `commandExecution` and `fileChange`
  item of the turn: at `item/started` as `running`, and at `item/completed` with the status
  `completed` as `done`, `failed` as `failed` and `declined` as `declined`. The `kind` is `execute`
  for a command and `edit` for a change of files; the title is the command, or the paths of the
  change. An item declined that no request of the adapter was open for is a call Codex declined
  by itself ([`MSG-21`](conversation.md)). Other items MUST NOT become tool
  calls.
- **CODEX-15.** The adapter MUST report that it can stop an answer. To stop one it MUST answer an
  open request with `cancel` (for permissions: `{permissions: {}}`) and send `turn/interrupt`; a turn
  that then completes with the status `interrupted` ends the answer as stopped. When a session ends
  ([`ADAPTER-14`](agent-adapters.md)), the adapter MUST do the same, and then send
  `thread/unsubscribe` for its thread; the thread stays with Codex and can be resumed (`CODEX-17`).
  With a turn under way it MUST send that only after the turn has ended, because Codex tells the end
  of a turn only to a client that is subscribed to its thread.
- **CODEX-9.** The adapter MUST NOT ask for the experimental API in `initialize`, MUST NOT call a
  method or send a field that needs it, and MUST NOT read or write the files of Codex CLI (its home
  folder, sessions, configuration or credentials). Notifications it does not use MUST be ignored.
  What Codex writes to its error output MUST NOT become part of an answer.

### The answer of codex

Codex CLI `0.172.0` writes its answers in Markdown with GFM: paragraphs, headings, lists, code
blocks with a language, tables, and inline links. It points at a file of the working folder with an
inline link to the absolute path, with the line after a colon:
`[README describes it on line 2](/home/owner/src/project/README.md:2)`,
`` [line 2 of `src/calc.py`](/home/owner/src/project/src/calc.py:2) ``. The dialect shows such a
link as text, brackets and all ([`MD-8`](markdown.md)). Tables are shown as lines of a paragraph
([`MD-2`](markdown.md)), which the adapter does not change.

- **CODEX-16.** Outside fenced code blocks and code spans ([`MD-7`](markdown.md)), the adapter MUST
  convert an inline link of Codex that has no title and whose destination does not meet points 1 and
  2 of [`MD-9`](markdown.md), such as the path of a file, into the text of the link, a space, and
  the destination in a code span in parentheses: `[text](destination)` becomes ``text
  (`destination`)``. The destination is taken after backslash escapes, and written into the code
  span as [`ADAPTER-21`](agent-adapters.md) says; a link whose destination cannot be written stays
  as Codex wrote it. A link that may still close in a later part of the answer is held back
  ([`ADAPTER-22`](agent-adapters.md)) for at most 4,096 characters and never past the end of the
  agent message. Text held back MUST also be sent before an answer fails (`CODEX-7`, `CODEX-11`). A
  link MUST stay as Codex wrote it when a run of backticks that starts before its
  destination, in the same paragraph, is not closed before the destination: the link may turn out to
  be inside a code span, and the backticks of a conversion could close that run. A link with a line
  ending between its parentheses stays as Codex wrote it. An image is not a link. Every other form
  of Codex MUST be passed on unchanged.

### What the adapter tells the service

- **CODEX-10.** The adapter MUST report that it executes configuration found in the repository it
  works in ([`ADAPTER-9`](agent-adapters.md)).
- **CODEX-24.** The adapter MUST list ([`ADAPTER-41`](agent-adapters.md)) what Codex reads in the working
  folder and in every folder above it up to the root of the project: the nearest folder that holds a
  marker of the `project_root_markers` of the owner's Codex (`.git` when none is set; a file `.git`
  counts), or the working folder alone when there is none. The markers and the fallback names of
  instructions are read with `config/read` without `cwd`. In each folder:

  | Files | Items |
  |---|---|
  | `AGENTS.override.md`, else `AGENTS.md`, else the first of the fallback names | one `instructions` |
  | `.agents/skills/**/SKILL.md`, `.codex/skills/**/SKILL.md` | one `skill` each |
  | `.codex/config.toml` | one item for each MCP server (`mcp_server`), each variable (`environment`), `notify` (`hook`), and each other key of the top level or table (`settings`) |
  | `.codex/hooks.json` | one `hook` for each hook |
  | `.codex/rules/*` | one `rule` for each file |
  | `.codex/agents/*.toml` | one `settings` for each file |

  The fingerprint of an MCP server or a hook MUST also cover the content of every file inside the
  repository that its command names. The list MUST also hold one item of the kind `settings` named
  `Codex <version>`, with the version the running process reports in `initialize`. The adapter MUST throw
  `RepositoryConfigurationException` ([`ADAPTER-43`](agent-adapters.md)) when one of these paths is a
  link to a folder, or a link whose target lies outside the repository; when a file is not a regular
  one; and when the list is not made within 10 seconds. It MUST open files without following a link and
  without waiting for a writer. A file that cannot be parsed as TOML is listed as one `settings` item.

## Messages

The adapter speaks the JSON-RPC protocol of `codex app-server`, one JSON object per line. Its schema
for the installed Codex CLI is printed by `codex app-server generate-json-schema`. The adapter was
checked against Codex CLI `0.172.0`, and pictures and forks against `0.180.0`; it does not check the version.

| Crawdad | `codex app-server` |
|---|---|
| the service creates the adapter | in `<runtime directory>/codex`: `initialize` `{clientInfo}` → `userAgent` with the version, `initialized`, `account/read`, `config/read` `{}` → `project_doc_fallback_filenames`, `project_root_markers` |
| not signed in | `account/read` → `account: null` |
| a session starts | `thread/start` `{cwd, config, approvalPolicy: "on-request", approvalsReviewer: "user", threadSource: "crawdad"}` with `config` `{default_permissions: <profile of the mode>, permissions: {"crawdad-default-<r>": {extends: ":read-only", filesystem: {<place>: "deny", …}}, "crawdad-folder-<r>": {extends: ":workspace", filesystem: {<place>: "deny", ":slash_tmp": "read", ":tmpdir": "read", <file of instructions>: "read", <cache>: "write", …}}}}` → `thread.id`, the external id, `approvalsReviewer` and `activePermissionProfile` `{id}` |
| a session is resumed | `thread/resume` `{threadId, cwd, config, approvalPolicy: "on-request", approvalsReviewer: "user"}` with the same `config` → `approvalsReviewer` and `activePermissionProfile` `{id}` |
| a session is forked | `thread/fork` `{threadId, lastTurnId, cwd, config, approvalPolicy: "on-request", approvalsReviewer: "user", threadSource: "crawdad"}` with the same `config`, `lastTurnId` only while a turn is under way → `thread.id`, `approvalsReviewer` and `activePermissionProfile` `{id}` (`CODEX-28`) |
| a thread to be forked is archived | `thread/unarchive` `{threadId}` |
| the settings of a thread change | `thread/settings/updated` `{threadId, threadSettings: {activePermissionProfile, …}}` (`CODEX-21`) |
| the session is busy | `thread/resume` → error `thread … already has an active writer` |
| the session is gone | `thread/resume` → error `no rollout found for thread id …` |
| a text | `turn/start` `{threadId, input: [{type: "text", text}], cwd, approvalPolicy: "on-request", approvalsReviewer: "user"}` |
| a text with pictures | the same with `input: [{type: "text", text}, {type: "image", url: "data:image/png;base64,…"}, …]` (`CODEX-25`) |
| a picture Codex has generated | `item/completed` with `item: {type: "imageGeneration", result, savedPath, …}` (`CODEX-27`) |
| which models support pictures | after `thread/start` and `thread/resume`, which answer with `model` and `modelProvider`: `model/list` `{includeHidden: true, modelProvider, cursor}` → `data[].model`, `data[].inputModalities`, `nextCursor` (`CODEX-26`) |
| a part of the answer | `item/agentMessage/delta` `{turnId, itemId, delta}` |
| an agent message ends | `item/completed` `{item: {type: "agentMessage", id}}` (`CODEX-16`) |
| the answer ends | `turn/completed` `{turn: {id, status}}` with the status `completed` |
| a turn that has gone silent | `turn/interrupt` `{threadId, turnId}` |
| a tool call starts | `item/started` `{item: {type: "commandExecution" \| "fileChange", id, …}}` |
| a tool call changes its status | `item/completed` `{item: {type, id, status}}` |
| a request for approval of a command or a change of files | `item/commandExecution/requestApproval`, `item/fileChange/requestApproval` `{threadId, turnId, itemId, …}` → `{decision}` (`CODEX-12`) |
| a request for more permissions | `item/permissions/requestApproval` `{threadId, turnId, itemId, cwd, permissions}` → `{permissions, scope}` |
| the owner stops the answer | `cancel` to an open request, `turn/interrupt` `{threadId, turnId}`; `turn/completed` with the status `interrupted` |
| the session ends | as a stop, then `thread/unsubscribe` `{threadId}` |
| the grants of a session are dropped | `thread/unsubscribe` `{threadId}`, `thread/closed` `{threadId}` within 90 s, then as a resumed session (`CODEX-23`) |
| an older request for approval | `execCommandApproval`, `applyPatchApproval` → `{decision: "denied"}` |
| any other request of Codex | a JSON-RPC error |

### The answer of codex: test vectors

`/p` stands for the working folder, such as `/home/owner/src/project`. Parts are separated by `‖`.

| From Codex | To the client, joined |
|---|---|
| `[README describes it on line 2](/p/README.md:2)` | ``README describes it on line 2 (`/p/README.md:2`)`` |
| ``[line 2 of `src/calc.py`](/p/src/calc.py:2)`` | ``line 2 of `src/calc.py` (`/p/src/calc.py:2`)`` |
| `[/p/a.txt](/p/a.txt)` | ``/p/a.txt (`/p/a.txt`)`` |
| ``[`/p/a.txt`](/p/a.txt)`` | `` `/p/a.txt` (`/p/a.txt`) `` |
| ``[odd](/p/odd`name].txt)`` | ``odd (``/p/odd`name].txt``)`` |
| `[a](/p/a\).txt)` | ``a (`/p/a).txt`)`` |
| `[a b](</p/a b.txt>)` | ``a b (`/p/a b.txt`)`` |
| `[docs](https://example.com/)` | unchanged |
| `[x](https://github.com@evil.example/)` | unchanged: the client shows it as text (`MD-9` 4) |
| `[a](/p/a.txt "title")` | unchanged |
| `[a](file:///p/a.txt)` | ``a (`file:///p/a.txt`)`` |
| `` `[a](/p/a.txt)` `` | unchanged: a code span |
| ` ```text ` ‖ `[a](/p/a.txt)` ‖ ` ``` ` (lines of a code block) | unchanged |
| `    [a](/p/a.txt)` (indented by four spaces) | ``    a (`/p/a.txt`)``: text, not a code block (`MD-7`) |
| `See [calc](/p/src/ca` ‖ `lc.py:2) now.` | ``See calc (`/p/src/calc.py:2`) now.`` |
| `` Run `foo and [a](/p/a.txt) `` ‖ `` ` now. `` | unchanged: the link is in a code span |
| `` Run `foo and [a](/p/a.txt) `` at the end of the paragraph | unchanged: the run of backticks before the link is not closed |
| `![a](/p/a.png)` | unchanged: an image ([`ADAPTER-57`](agent-adapters.md)) |
| `[a](` / `/p/a.txt)` (two lines) | unchanged: a line ending between the parentheses |
| `See [` followed by 5,000 characters with no `](` | unchanged |
| `[a](/p/a` at the end of an agent message, then the next message | unchanged; then `"\n\n"` (`CODEX-6`) |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `CODEX-27` | A generated picture is not reported. | #306 |
| `CODEX-28` | The adapter does not fork threads. | #266 |
