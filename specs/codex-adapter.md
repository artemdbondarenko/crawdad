# The codex adapter

The adapter `codex` lets the owner talk to their own Codex CLI from a client. It is a jar of this
repository that the owner puts into the folder of adapters ([Agent adapters](agent-adapters.md)) and
chooses with `--agent codex`. Why this agent and on what terms is in
[ADR-0008](../docs/adr/0008-codex-cli-adapter.md).

Area of this file: `CODEX`.

This is the first version of the adapter: Codex answers texts and may read the working folder, and
everything Codex asks the owner to approve is declined. How a text and its answer travel between a
client and the service is in [Conversation with the service](conversation.md); this file says how
the adapter turns them into the protocol of `codex app-server`.

## What this protects against

- **Changes the owner did not approve.** The adapter cannot yet carry a request for approval to a
  client. So Codex works in a sandbox that only reads, with a policy that asks before anything else,
  and the adapter declines every request (`CODEX-5`, `CODEX-8`). Codex cannot write a file or run a
  command that needs approval.
- **A service that starts but cannot answer.** A missing Codex CLI or a Codex CLI that is not signed
  in is found at start, and the service refuses to start with a line that says what to do
  (`CODEX-3`), instead of failing at the first text.
- **An answer that never ends.** A Codex CLI that keeps running but stops talking fails the text
  after a bounded wait, and the turn is stopped (`CODEX-11`), so the client gets an error instead of
  an answer that waits forever.
- **Reaching into Codex's own data.** The adapter uses only the documented protocol and never reads
  or writes Codex's files, sessions or credentials (`CODEX-9`).

Not protected against:

- **What Codex reads.** Codex reads the working folder ([`ADAPTER-12`](agent-adapters.md)) and the
  instructions, skills and hooks of the repository there (`CODEX-10`). The service does not yet ask
  the owner to trust that repository ([ADR-0002](../docs/adr/0002-service-and-thin-clients.md),
  decision 5): choosing the working folder is that decision for now.
- **What Codex sends to OpenAI.** Everything Codex reads may be sent to OpenAI under the owner's own
  agreement with OpenAI.

## Scenarios

### S-CODEX-1. A question answered by Codex

Covers: `CODEX-1`, `CODEX-2`, `CODEX-4`, `CODEX-6`, `ADAPTER-10`, `ADAPTER-12`.

1. Codex CLI is installed and on `PATH`, and signed in with an API key
   (`printenv OPENAI_API_KEY | codex login --with-api-key`). The owner has built
   `codex-adapter-0.1.0.jar` from this repository and copied it into
   `~/.local/share/crawdad/adapters/`.
2. The owner starts the service with `--agent codex --workdir ~/src/project`.
3. The service starts one `codex app-server`, and writes an INFO entry that the adapter is `codex`,
   from that jar, works in `/home/owner/src/project` and executes configuration found in the
   repository.
4. A paired client sends *What does this project do?*. The client gets `agent.message.start`, then
   the answer of Codex in parts as Codex writes it, then `agent.message.end` ([`S-MSG-1`](conversation.md)).

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Service and adapter
    participant X as codex app-server
    Note over S,X: at start
    S->>X: initialize, initialized
    S->>X: account/read
    X-->>S: account: apiKey
    Note over C,X: a connection
    S->>X: thread/start (cwd, read-only, on-request)
    X-->>S: thread.id
    S-->>C: session.started
    C->>S: user.message
    S->>X: turn/start (threadId, text)
    S-->>C: agent.message.start
    X-->>S: item/agentMessage/delta ×n
    S-->>C: agent.message.delta ×n
    X-->>S: turn/completed
    S-->>C: agent.message.end
```

### S-CODEX-2. Codex wants to change a file

Covers: `CODEX-5`, `CODEX-6`, `CODEX-8`.

1. A client connected as in `S-CODEX-1` sends *Create hello.txt with the word hello*.
2. Codex answers that it will create the file, and asks for approval to run a command. The adapter
   declines.
3. Codex answers that it could not create the file. The client gets both messages of Codex in one
   answer, separated by an empty line, and then `agent.message.end`. No file has been created.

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

## Requirements

### The jar

- **CODEX-1.** The module `codex-adapter` of this repository MUST build one jar, named
  `codex-adapter-<version>.jar`, that names its adapter `codex` and is built for the version of the
  adapter interface of the same build ([Adapter jar](agent-adapters.md#adapter-jar)). It MUST depend
  on nothing of the service but the adapter interface, and hold every library it needs
  ([`ADAPTER-11`](agent-adapters.md)). It is not built into the service.

### Starting and stopping Codex

- **CODEX-2.** When the service creates the adapter, the adapter MUST start the `codex` found on the
  `PATH` of the service as `codex app-server`, talking over its standard input and output, in the
  working folder ([`ADAPTER-12`](agent-adapters.md)). It MUST send `initialize`, then `initialized`,
  then `account/read`. It MUST start one such process for the whole life of the service, and MUST
  stop it when the service stops.
- **CODEX-3.** The adapter MUST refuse to start ([`ADAPTER-13`](agent-adapters.md)) when no `codex`
  is on `PATH`; when the process ends, or does not answer `initialize` or `account/read` in time
  (`CODEX-11`), or answers either with an error; or when `account/read` reports no account. The
  line MUST say which of these it is and what fixes it: installing Codex CLI, signing in with
  `codex login --with-api-key`, or, when Codex CLI fails, checking that `codex app-server` runs.
  Before it refuses, the adapter MUST stop the process it started.

### Sessions and texts

- **CODEX-4.** A session MUST be one thread of Codex, started with `thread/start` with the working
  folder as `cwd`, `sandbox` `read-only`, `approvalPolicy` `on-request` and `ephemeral` `true`.
- **CODEX-5.** The adapter MUST NOT start a thread or a turn with `approvalPolicy` `never`, or with a
  sandbox other than `read-only`.
- **CODEX-6.** A text MUST be sent as `turn/start` with one input of type `text`. The answer starts
  when Codex accepts the turn. Every `item/agentMessage/delta` of the turn MUST become one part of
  the answer, in the order Codex sends them. When a turn has more than one agent message, the part
  that starts the next message MUST be preceded by a part `"\n\n"`. `turn/completed` with the status
  `completed` ends the answer.
- **CODEX-7.** The answer to a text fails ([`MSG-9`](conversation.md)) when `turn/start` is answered
  with an error, when the turn completes with another status than `completed`, or when the process
  ends. Once the process has ended, the adapter MUST fail every later text and every new session
  without starting Codex again.

- **CODEX-11.** The adapter MUST NOT wait for Codex without a time limit. The answer to a text MUST
  also fail ([`MSG-9`](conversation.md)) when Codex does not answer `turn/start` in time, or sends
  no notification about the turn for too long. When a turn Codex has accepted goes silent, the
  adapter MUST ask Codex to stop it with `turn/interrupt`. Whatever Codex sends later about a turn
  whose text has failed MUST NOT become part of another answer. When Codex does not answer
  `thread/start` in time, the session has no thread, and its texts fail. The limits are not part of
  the contract.

### What Codex asks

- **CODEX-8.** The adapter MUST refuse every request of Codex for approval: a command or a change of
  files with `decline`, more permissions by granting none (`permissions: {}`), the older
  `execCommandApproval` and `applyPatchApproval` with `denied`. Every other request of Codex MUST get
  a JSON-RPC error. The adapter MUST NOT approve anything.
- **CODEX-9.** The adapter MUST NOT ask for the experimental API in `initialize`, MUST NOT call a
  method or send a field that needs it, and MUST NOT read or write the files of Codex CLI (its home
  folder, sessions, configuration or credentials). Notifications it does not use MUST be ignored.
  What Codex writes to its error output MUST NOT become part of an answer.

### What the adapter tells the service

- **CODEX-10.** The adapter MUST report that it executes configuration found in the repository it
  works in ([`ADAPTER-9`](agent-adapters.md)).

## Messages

The adapter speaks the JSON-RPC protocol of `codex app-server`, one JSON object per line. Its schema
for the installed Codex CLI is printed by `codex app-server generate-json-schema`. The adapter was
checked against Codex CLI `0.172.0`; it does not check the version.

| Crawdad | `codex app-server` |
|---|---|
| the service creates the adapter | `initialize` `{clientInfo}`, `initialized`, `account/read` |
| not signed in | `account/read` → `account: null` |
| a session starts | `thread/start` `{cwd, sandbox: "read-only", approvalPolicy: "on-request", ephemeral: true}` → `thread.id` |
| a text | `turn/start` `{threadId, input: [{type: "text", text}]}` |
| a part of the answer | `item/agentMessage/delta` `{turnId, itemId, delta}` |
| the answer ends | `turn/completed` `{turn: {id, status}}` with the status `completed` |
| a turn that has gone silent | `turn/interrupt` `{threadId, turnId}` |
| a request for approval of a command or a change of files | `item/commandExecution/requestApproval`, `item/fileChange/requestApproval` → `{decision: "decline"}` |
| a request for more permissions | `item/permissions/requestApproval` → `{permissions: {}}` |
| an older request for approval | `execCommandApproval`, `applyPatchApproval` → `{decision: "denied"}` |
| any other request of Codex | a JSON-RPC error |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
