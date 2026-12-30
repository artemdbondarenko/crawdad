# Writing an agent adapter

This page is the starting point for someone who writes a new agent adapter: a jar that lets the
service talk to one coding agent. It says what an adapter is, how it is built and tested, and where
each rule it must follow is written. It sets no rules of its own: every rule lives in
[`specs/`](../specs/), and this page only points to it. When the two disagree, the specification
wins.

## What an adapter is

The service talks to a coding agent through an adapter
([ADR-0007](adr/0007-agent-adapter-plugins.md)). An adapter is either built into the service, as the
fake agent `fake` is, or one jar in the folder of adapters, chosen by the owner with `--agent <name>`
([specs/agent-adapters.md](../specs/agent-adapters.md)). Its code runs inside the service, with the
rights of the owner's OS user.

The adapter implements the module `adapter-api`
([Adapter interface](../specs/agent-adapters.md#adapter-interface)): `AgentAdapterProvider` creates
it, `AgentAdapter` holds its sessions, and `AgentEvent` is what it reports while an answer is under
way. The service turns these events into the messages of the protocol
([specs/conversation.md](../specs/conversation.md)); the adapter never sees a client.

The adapter `codex` of this repository is a complete example: its specification is
[specs/codex-adapter.md](../specs/codex-adapter.md), its code is in `codex-adapter/`.

## Lifecycle

1. **Start.** The service finds the jar, checks it and the folder (`ADAPTER-3`–`ADAPTER-8`), and calls
   `AgentAdapterProvider.create(AdapterContext)` with the working folder (`ADAPTER-12`). An adapter
   whose agent cannot run throws `AdapterStartException` with one line for the owner
   (`ADAPTER-13`). The service then asks `executesRepositoryConfiguration()` (`ADAPTER-9`) and
   `modes()` (`ADAPTER-30`, `ADAPTER-31`), and writes the adapter to its log (`ADAPTER-10`). Nothing may
   run in the working folder yet (`ADAPTER-40`): the owner is asked to trust it first, and is shown what
   `repositoryConfiguration()` lists (`ADAPTER-41`–`ADAPTER-44`,
   [Trust in the working folder](../specs/folder-trust.md)). The service asks for the list again before and
   after every turn, so it has to be quick.
2. **Session.** A chat of the owner gets a live session of the adapter when the owner writes to it
   ([Chats](../specs/sessions.md)). `startSession(modeId)` returns the id of a new session and, for an
   adapter that resumes sessions, its external id (`ADAPTER-23`); `resumeSession(externalId, modeId)` gives the
   agent the context of an earlier session back, or reports it busy or gone (`ADAPTER-24`–`ADAPTER-29`).
   `canStop()` says whether answers can be stopped (`ADAPTER-18`), and the client is told, with the
   version of the Markdown dialect of the adapter's contract (`MSG-3`).
3. **Answer.** `sendMessage(sessionId, text, modeId, listener)` starts an answer in the mode of the chat,
   which the adapter checks the agent took (`ADAPTER-35`); the adapter reports it
   through the listener as `Start`, any number of `Delta` and `End` (`MSG-4`, `MSG-5`), or fails it
   (`MSG-9`). Tool calls of the agent are `ToolCall` events (`MSG-15`, `MSG-21`). A picture the agent has made and
   reports apart from its text, such as a generated one, may go to the service as `PictureMade` (`ADAPTER-56`); the event
   is optional. The pictures that the text names the service finds by itself (`ADAPTER-57`). A message of the owner may hold
   pictures ([Pictures in the chat](../specs/pictures.md)). The service gives them to the adapter just before the text,
   with `givePictures(sessionId, pictures)`, and the adapter answers `TAKEN` or `NOT_SUPPORTED`
   (`ADAPTER-52`–`ADAPTER-54`). Pictures that are taken go to the agent with that text. By default they are not supported,
   and the service puts a line about them into the text.
4. **Request for approval.** Whatever the agent asks to do goes to the owner as an
   `ApprovalRequest` with the agent's options (`ADAPTER-15`, `ADAPTER-16`, `MSG-16`). The owner's
   choice comes back through `answer(sessionId, requestId, optionId)` while the answer is under way
   (`ADAPTER-17`, `MSG-17`); a request the adapter closes by itself ends with `ApprovalClosed`
   (`MSG-19`).
5. **Stopping an answer.** `stop(sessionId)` stops the answer under way when the owner presses
   **Stop**; the answer ends with `Stopped` (`ADAPTER-17`, `ADAPTER-18`, `MSG-18`).
6. **End of session.** When the service lets go of a live session — the chat is idle and nobody has
   it open, too many sessions are live, or no client is connected — it calls `endSession(sessionId)`;
   the adapter declines open requests, stops the answer and frees what the session holds in memory
   (`ADAPTER-14`). The chat stays, and an adapter that resumes sessions can resume it later.

7. **The agent's record of a session.** When the owner renames, archives or deletes a chat, the service asks for
   the same with `renameSession`, `archiveSession`, `unarchiveSession` and `deleteSession`, by the external id
   (`ADAPTER-48`–`ADAPTER-50`). All of them are optional: by default they answer that the adapter does not
   support them. The chat is then renamed, archived or deleted in Crawdad all the same, and the agent's own
   list keeps showing the session as before. An adapter whose agent has an archive also takes a session out of it
   before resuming it (`ADAPTER-51`).
8. **Fork of a session.** When the owner starts a subchat, the service asks the adapter for a new session that
   remembers what the session of the main chat does (`ADAPTER-58`, `ADAPTER-59`). `forkSession(externalId, modeId)`
   returns it as `startSession` does; the other session goes on untouched, also with an answer under way, of which the
   fork knows nothing. When there is no fork, or not in time, the adapter throws `SessionForkException` and starts
   nothing instead. Forking is optional: by default `canForkSessions()` is `false`, and a subchat then begins with an
   agent that does not know the main chat.

The adapter interface has no call for when the service itself stops.

## Building the jar

- Build against the module `adapter-api`. Outside this repository, get it with `./mvnw install`,
  which puts `io.github.artemdbondarenko.crawdad:crawdad-adapter-api` into the local Maven
  repository.
- The manifest names the adapter and the version of the adapter contract it is built for:
  `Crawdad-Adapter-Name: <name>` and `Crawdad-Adapter-API-Version: 1.0`
  ([Adapter jar](../specs/agent-adapters.md#adapter-jar), `ADAPTER-7`, `ADAPTER-8`). Until the first
  release the contract may change without a new version: rebuild the adapter against the
  `adapter-api` of the service it runs with.
- Name one implementation of `AgentAdapterProvider` in
  `META-INF/services/io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider`
  (`ADAPTER-8`).
- Put the libraries the adapter needs inside its jar: it sees only the Java platform, `adapter-api`
  and itself (`ADAPTER-11`). Their licences follow
  [ADR-0005](adr/0005-license-policy.md).
- Install the jar into `$XDG_DATA_HOME/crawdad/adapters/` (by default
  `~/.local/share/crawdad/adapters/`). The service does not create this folder (`ADAPTER-3`). The
  folder and the jar must be the owner's and not writable by group or others (`ADAPTER-4`).

How the adapter `codex` is built and installed:
[development.md](development.md#the-codex-adapter).

## Versions

An adapter declares one version, in its manifest: the version of the adapter contract
(`Crawdad-Adapter-API-Version`, `ADAPTER-7`). The contract is the adapter interface, the rules an
adapter follows and the Markdown dialect of the answer, and its table says what each version holds
([Contract versions](../specs/agent-adapters.md#contract-versions)). The service runs an adapter whose
contract has its own major version and no later minor version, and tells the client the dialect of
that contract. An adapter declares no other version. This page describes contract `1.0`.

## Checklist

Every rule an adapter has to meet, with the file it is written in. The gist is a reminder, not the
rule: read the rule itself before relying on it. A change of a rule updates its row here.

| Rule | Gist (not normative) | File |
|---|---|---|
| `ADAPTER-1` | the owner names the adapter with `--agent`; there is no default | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-2` | built-in adapters need no jar | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-3` | one jar in `adapters/` of the data directory ([`FILE-1`](../specs/owner-commands.md)) is one adapter; the service never changes the folder | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-4` | the folder and the chosen jar belong to the owner and are not writable by others | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-5` | an unknown name is refused | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-6` | two adapters with the chosen name are refused | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-7` | the contract version in the manifest has the service's major version and no later minor version | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-8` | name and version come from the manifest; exactly one provider; a failing provider is a failure of [`START-8`](../specs/service-start.md) | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-9` | the adapter reports whether it executes repository configuration | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-10` | the service logs the adapter, where it comes from and its working folder | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-11` | the adapter sees only the platform, `adapter-api` and its own jar | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-12` | the working folder is given to the adapter at creation | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-13` | `AdapterStartException` carries one line that says what fixes it ([`START-1`](../specs/service-start.md)) | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-14` | ending a session declines open requests, stops the answer and frees the session; what it needs to resume stays | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-15` | the adapter never allows a tool call by itself; every request goes to the owner | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-16` | the options of a request are the adapter's; `allow_always` does not outlive the session, nor comes back with a resume | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-17` | the owner's answer and a stop are taken while the answer is under way | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-18` | the adapter says whether it can stop an answer; a stopped answer is not a failure | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-19` | the text of answers is in the dialect of the contract; forms of the agent that lose their meaning as text are converted | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-20` | conversion is for the look; the client holds safety; no text dropped or hidden | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-21` | a string goes into a code span as [`MD-12`](../specs/markdown.md) says, or its form stays unconverted | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-22` | a form split between parts is held back within a limit and never past the end of a message | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-23` | a new session comes with an external id if the adapter resumes or forks sessions or changes their records, with none if not | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-24` | what is needed to resume a session is kept after it ends and after the service stops | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-25` | only external ids the service gives are resumed, forked or changed; no other session of the agent is listed or opened | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-26` | every resume and every turn get the folder of the current run and the mode of the chat | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-27` | a session held elsewhere is busy, a missing one is gone; nothing is resumed in their place | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-28` | what is written to resume a session is open to the owner only | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-29` | the external id never reaches a client | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-30` | modes: 0 to 8, each with an id, a label, a description and its properties | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-31` | exactly one safe mode, and it is not free | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-32` | the description names what goes without asking unseen, and instructions changed without asking | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-34` | the agent's rules of permissions in the working folder change only on a request; if not, no modes | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-35` | the mode is given on start, resume and every text, and checked; another mode fails or stops the turn | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-36` | dropping grants forgets every "for the session" answer before it returns, or throws | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-37` | an option that changes the mode names it; the agent changes mode only after the owner chose it | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-38` | no modes means one mode of unknown properties that the owner cannot change | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-39` | a new meaning of a mode gets a new id | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-40` | nothing is started in the working folder, and the agent is not pointed at it, outside a session | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-41` | the adapter lists what its agent reads by itself from the repository when a session starts | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-42` | every item has a fingerprint of its content; links are not entered, and those leading out are named | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-43` | limits of the list; past them an exception, never a part of the list | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-44` | names of items hold no values and no commands; only instructions carry text | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-48` | deleting, renaming and archiving the agent's record are optional; the answer is an outcome, within a limit of time | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-49` | deleted means erased, not hidden; gone, busy and unknown are told apart | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-50` | a record that is as asked already is done; archiving deletes nothing | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-51` | an archived session is taken out of the archive before it is resumed | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-52` | the adapter answers at once whether it takes the pictures of the next text; "not supported" by default | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-53` | the agent gets all pictures taken, in their order, with the next text only, or the text fails | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-54` | no picture is written to a disk or to the log of the adapter | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-56` | a picture the agent has made itself may be reported with its content and path, never one it only looked at or failed to make | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-57` | an image in the text of an answer is passed on as the agent wrote it | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-58` | forking a session is optional; a fork remembers up to the last answer that has ended, takes over neither mode nor grants, and leaves the other session alone | [agent-adapters.md](../specs/agent-adapters.md) |
| `ADAPTER-59` | no fork, or none in time, is a failure; nothing is started instead, and a late fork is let go of | [agent-adapters.md](../specs/agent-adapters.md) |
| `MD-8`, `MD-9` | which links are links, with test vectors | [markdown.md](../specs/markdown.md) |
| `MD-12` | writing a string into a code span, with test vectors | [markdown.md](../specs/markdown.md) |
| `MSG-3` | `can_stop` and `modes` in `service.ready` come from the adapter; `markdown_version` from its contract | [conversation.md](../specs/conversation.md) |
| `MSG-4` | an answer is start, any number of parts and end, or stopped | [conversation.md](../specs/conversation.md) |
| `MSG-5` | the parts joined in order are the whole answer | [conversation.md](../specs/conversation.md) |
| `MSG-9` | a failed answer reaches the client as `error`; the cause stays in the log | [conversation.md](../specs/conversation.md) |
| `MSG-15` | tool calls: their kinds and statuses | [conversation.md](../specs/conversation.md) |
| `MSG-16` | a request for approval: title, details, the agent's options | [conversation.md](../specs/conversation.md) |
| `MSG-17` | a request is open until answered, closed or its answer ends | [conversation.md](../specs/conversation.md) |
| `MSG-18` | stopping an answer | [conversation.md](../specs/conversation.md) |
| `MSG-19` | no time limit on the owner; the agent may close a request after its own | [conversation.md](../specs/conversation.md) |
| `MSG-20` | answers and stops arrive while the answer is under way | [conversation.md](../specs/conversation.md) |
| `MSG-21` | a call the agent declines by itself is reported as declined ([`LOG-8`](../specs/service-log.md)) | [conversation.md](../specs/conversation.md) |

## Requirements on the answer

The text of an answer is governed in three places:

- **The format of the text** — one Markdown dialect for the answers of every agent:
  [The Markdown of the chat](../specs/markdown.md), in the version of the adapter's contract.
- **What every adapter does when it forms the text of an answer** —
  [The answer](../specs/agent-adapters.md#the-answer) in `specs/agent-adapters.md`.
- **The specifics of one agent** — which forms of that agent its adapter changes, and into what — in
  the specification of that adapter, such as [specs/codex-adapter.md](../specs/codex-adapter.md).

## Testing

- **A stand-in for the agent.** Test the adapter against a program that speaks the agent's protocol,
  so that the tests need neither the agent nor a key. The adapter `codex` is tested against
  `StandInCodex`, which speaks the protocol of `codex app-server`.
- **Requirement tags.** A test names the requirements it checks, `@Tag("ADAPTER-15")`, so that a
  requirement can be followed to its tests and back
  ([development.md](development.md#tests-and-requirements)).
- **The real agent, optionally.** One test may run against the real agent, only when an environment
  variable asks for it, as `RealCodexTest` does with `CRAWDAD_REAL_CODEX=1`. It is not part of the
  usual build: it needs the agent installed and signed in, and may cost money.

## Template for the spec of one agent

An adapter of this repository has its own specification, `specs/<agent>-adapter.md`, modelled on
[specs/codex-adapter.md](../specs/codex-adapter.md) and laid out as every specification is
([specs/README.md](../specs/README.md#structure-of-a-specification-file)). Its requirements cover at
least:

- **Starting and stopping the agent** — what the adapter starts, how it finds the agent, and when it
  refuses to start (`ADAPTER-13`).
- **Sessions and texts** — what a session and a text are in the agent's terms, and when an answer
  fails; whether the adapter resumes sessions, and how it meets `ADAPTER-23`–`ADAPTER-29`: its external
  id, the settings it gives on every resume and turn, what busy and gone are, and where the agent
  keeps a session and with which permissions; whether it forks sessions, and how it finds the last answer that has
  ended (`ADAPTER-58`, `ADAPTER-59`); which changes of the agent's record it supports
  (`ADAPTER-48`–`ADAPTER-51`).
- **Modes** — the modes of the agent with their properties and descriptions, how each maps onto the
  agent's own settings, how the adapter checks that the agent took one and drops the grants of a
  session, and which rules of the agent's own settings are stronger than a mode (`ADAPTER-30`–`ADAPTER-39`).
- **The configuration of the repository** — which files the agent reads by itself, from which folders, and
  the items they become; where the agent's process runs before a session (`ADAPTER-40`–`ADAPTER-44`).
- **What the agent asks** — how the agent's requests become requests for approval and their
  options, and which tool calls are reported (`ADAPTER-15`, `ADAPTER-16`).
- **The answer of `<agent>`** — which forms of the agent's answers the adapter changes, and into
  what, under the rules of [The answer](../specs/agent-adapters.md#the-answer).
- **What the adapter tells the service** — whether it executes repository configuration
  (`ADAPTER-9`) and whether it can stop an answer (`ADAPTER-18`).

## Decisions behind adapters

- [ADR-0002](adr/0002-service-and-thin-clients.md), decision 5, and
  [ADR-0014](adr/0014-folder-trust.md) — trusting the working folder (`ADAPTER-40`–`ADAPTER-44`).
- [ADR-0005](adr/0005-license-policy.md) — the licences of libraries.
- [ADR-0007](adr/0007-agent-adapter-plugins.md) — adapters as plugins.
- [ADR-0008](adr/0008-codex-cli-adapter.md) — the adapter `codex`, an example of one agent.
- [ADR-0009](adr/0009-approvals-and-tool-events.md) — requests for approval and tool calls.
- [ADR-0012](adr/0012-session-registry.md) — chats in the service's registry; resuming sessions.
- [ADR-0011](adr/0011-one-markdown-dialect.md) — one Markdown dialect, and one version of the adapter
  contract.
- [ADR-0013](adr/0013-approval-modes.md) — approval modes: named by the adapter, kept per chat.
