# ADR-0009: The owner answers the agent's requests for approval from the client

- **Status:** Accepted; decisions 1, 6 and 7 refined by [ADR-0012](0012-session-registry.md),
  decision 4 by [ADR-0013](0013-approval-modes.md)
- **Date:** 2026-12-02
- **Refines:** decisions 2 and 6 of [ADR-0002](0002-service-and-thin-clients.md), decision 4 of
  [ADR-0008](0008-codex-cli-adapter.md)

## Context

Decision 2 of [ADR-0002](0002-service-and-thin-clients.md) says the adapter interface answers
permission requests, and decision 6 says the owner allows or denies each of them in a client. The
interface cannot do this yet: an answer is `Start`, `Delta` and `End`, and nothing travels back but
the next text ([Agent adapters](../specs/agent-adapters.md), Adapter interface). So the adapter
`codex` declines every request of Codex by itself ([ADR-0008](0008-codex-cli-adapter.md), decision 4;
`CODEX-8`), and Codex can read but not change anything. While Codex works, the client sees nothing
but the text of its answer.

ADR-0008 promised to add requests for approval, tool events and interruption "for every adapter at
once, and shaped so that agents with different mechanisms fit them".
[Issue #70](https://github.com/artemdbondarenko/crawdad/issues/70) is that step. Three mechanisms
were compared:

- **Codex `app-server`** sends a separate request for a command, a change of files and more
  permissions. The answers are fixed: `accept`, `acceptForSession`, `decline`, `cancel` (decline and
  interrupt the turn), and for commands also two answers that leave a rule behind for later
  commands or network hosts. Tool activity is `item/started` and `item/completed`; a turn is
  stopped with `turn/interrupt`.
- **The [Agent Client Protocol](https://agentclientprotocol.com/)** (ACP) has one request,
  `session/request_permission`, whose options the agent gives, each of a kind `allow_once`,
  `allow_always`, `reject_once` or `reject_always`; "the Agent owns remembered decisions". Tool
  activity is `tool_call` and `tool_call_update` with a `kind` (`read`, `edit`, `delete`, `move`,
  `search`, `execute`, `think`, `fetch`, `other`) and a `status`. A turn is stopped with
  `session/cancel`, and that is up to the agent.
- **Claude Code** allows or denies a tool call (ADR-0002, decision 6), or, run without a way to ask,
  denies it without asking.

What all three share: a request belongs to one tool call; the owner can at least allow it once or
decline it; remembering "always" is the agent's business; and stopping a turn is not something
every agent can do.

Facts about Crawdad that shape the answer:

- One WebSocket connection is one session (`MSG-3`), and a session of `codex` is one thread of Codex.
  A request of an agent belongs to exactly one connection; a reconnected client has a new session in
  which the agent remembers nothing above (`UI-10`).
- The service handles the messages of a connection one at a time, and the text being answered keeps
  that line busy until its answer ends. The owner's answer to a request arrives in the middle of
  that answer.
- The adapter `codex` stops a turn that has sent nothing for five minutes (`CODEX-11`). Codex sends
  nothing while it waits for the owner.
- Until the first release, the adapter interface may change while its version stays `1`.

## Decision

1. **A request goes to the client of its session, and only there.** When the agent asks for
   approval, the adapter sends an event to the session, and the service passes it to that session's
   connection. Only that connection may answer. An answer for a request the session never had gets
   `error`; an answer for a request that has already closed, by an earlier answer or a stop, is
   ignored, since the owner may press a button just as it closes.

2. **The adapter names the options.** A request carries what it is about and a list of options,
   each with an id, a label and a kind: `allow_once`, `allow_always`, `reject_once` or
   `reject_always`, as in ACP. The owner picks one; the adapter turns the id into the agent's own
   answer. The client shows every option the adapter gives, as text, and marks them by kind. The
   service neither filters the options nor remembers any choice: what "always" covers and how long
   is the agent's to keep.

3. **A refusal without asking is shown too.** An agent that decides a call by itself and refuses it
   tells the client so with an event, so the owner sees what was not done even when nobody was asked.

4. **The adapter never approves by itself.** Decision 4 of ADR-0008 stands for every adapter: an
   adapter does not allow a call on its own, by a list or otherwise. Fewer questions come from a mode
   of the agent that the owner chooses — the adapter names the modes of its agent, and the owner
   picks one. Those modes are a later step; until then the adapter `codex` keeps its sandbox
   `read-only` and asks before anything else (`CODEX-4`, `CODEX-5`).

5. **`codex` offers only what ends with the session.** The adapter `codex` turns the requests of
   Codex for a command, a change of files and more permissions into requests of the interface. For a
   command or a change of files the options are `accept` (`allow_once`), `acceptForSession`
   (`allow_always`), `decline` (`reject_once`) and `cancel` (decline and stop the turn); for more
   permissions, allowing them for the turn or for the session, or declining. It does not offer the
   answers that leave a rule behind for later commands or network hosts, even when Codex proposes
   them: such rules are made in Codex CLI itself. A request to change files shows the change. Every
   other request of Codex is answered as today (`CODEX-8`).

6. **The agent waits as long as the connection is open.** No limit is put on the owner. While a
   request is open, the adapter `codex` does not count the silence of Codex against the turn. An
   adapter may put a limit of its own on its wait and decline when it runs out.

7. **A closed connection ends the session.** When the connection of a session closes, the service
   tells the adapter that the session has ended. The adapter declines an open request and stops the
   turn, and frees what the session held; for `codex`, the thread. The service does this outside
   the line of messages of the connection, so a running answer does not hold it up.

8. **The owner can stop a turn, where the agent can.** The client can ask to stop the answer under
   way. The adapter says whether it can stop a turn; if it cannot, the client offers no stop. A
   turn the owner stopped ends as stopped, not as a failure. The owner's answers and the stop are
   handled outside the line of messages of the connection, as in decision 7.

9. **Tool activity is shown as it happens.** An agent reports a tool call when it starts and when it
   ends: an id, a kind from the list of ACP, a title the adapter writes (a command, a path) and a
   status (running, done, failed, declined). A kind the client does not know is shown as `other`.
   The output of a command and the change made to a file are not sent; the change of files is shown
   in the request that asks for it. For `codex`, a command is `execute`, a change of files is
   `edit`, a request for more permissions is `other`.

10. **The service log records decisions, not content.** Every answer of the owner and every refusal
    without asking is an INFO entry with the session, the kind of the request and the option chosen.
    The command, the paths and the labels are not written: they are content of the repository, and a
    command line may hold a secret.

11. **While a request is open, the client takes no text.** Text input stays disabled, as it is while
    an answer arrives (`UI-2`); the options of the request and the stop work. To have the agent do
    something else, the owner declines or stops, and then sends a new text.

12. **The fake agent plays requests.** A text that starts with a fixed prefix makes the fake agent
    report a tool call and ask for approval; its answer depends on the option the owner picks.
    Another prefix makes it decline a tool call without asking. Every other text is answered as
    today (`FAKE-1`). Tests cover requests, tool activity and stopping
    without a real agent.

## Consequences

- Codex can change files and run commands, each time the owner allows it from a client. A client
  can now allow code to run on the owner's machine: what stood between a client and that was a
  refusal in the adapter; now it is the device key (`WS-5`) and what the owner sees in the request.
  How the request is shown so that it cannot mislead the owner is reviewed in the design.
- The adapter interface gets new events (a request, a refusal without asking, tool activity), a way
  to answer a request, an end of a session and an optional stop. Adapters built outside this
  repository are rebuilt against the new `adapter-api`; its version stays `1` until the first
  release. The `codex` adapter answers the requests of Codex later and from another thread than
  the one that reads them.
- The client protocol gets new messages both ways; `MSG-8`, which lets a client send only texts,
  changes. The client shows a request with its options and the tool calls inside the answer.
- `CODEX-8` changes; `CODEX-4` and `CODEX-5` do not. The service log gets two INFO entries.
- A session no longer outlives its connection inside the adapter: closing a tab stops the agent's
  work in it.
- Two things are checked against Codex CLI when the code is written: that Codex does not give up on
  a request the owner has not answered, and that the older requests `execCommandApproval` and
  `applyPatchApproval` do not arrive in a thread started with `thread/start`.

## Alternatives considered

- **A fixed set of answers defined by Crawdad.** Not chosen: an agent with more or other answers
  loses them, or every new agent changes the protocol.
- **Showing a request to every client of the owner, first answer wins.** Not chosen: a request
  belongs to one session, and sessions are not shared between connections. Shared sessions come with
  resuming a session, which is out of scope.
- **Keeping the request open after the client leaves, and showing it again on reconnecting.** Not
  chosen: a reconnected client has a new session; the request has no one to answer it.
- **A limit on the owner's answer, then a refusal.** Not chosen: the owner who steps away from the
  phone loses the turn. The closed connection already bounds the wait.
- **Offering every answer Codex proposes, including the ones that leave a rule behind.** Not chosen:
  one tap on a phone would leave a rule that outlives the session and the service, kept by Codex
  where Crawdad does not see it.
- **The adapter approving by a list the owner sets.** Rejected: the owner approves, never the
  adapter (ADR-0008, decision 4).
- **Codex in `workspace-write`, so that work inside the folder needs no approval.** Not chosen now:
  it lets commands and hooks of the repository change the folder without a question, which is the
  repository trust of ADR-0002, decision 5. It comes back with the modes of decision 4.
- **Tool activity as lines in the text of the answer.** Not chosen: a client could not tell the
  agent's words from its actions, and a status could only be told by more text.
- **The output of commands and the changes of files in tool events.** Not chosen now: more data in
  the protocol and the client, and a size limit to decide. A field can be added later without
  breaking clients.
- **Kinds of tool calls made for Codex: command, files, permissions.** Not chosen: the tools of
  other agents do not fit them.
- **A separate built-in adapter that plays requests.** Not chosen: tests would need another start
  of the service; a prefix keeps one fake agent.
- **Answering a request with text instead of an option.** Not chosen: Codex has no way to take text
  as an answer to a request.
- **Stopping a turn in a later step.** Not chosen: ending a session already needs a way to stop a
  turn, and without it the owner cannot stop an agent that, declined once, tries the next command.

## Sources

Checked on 2026-12-01 and 2026-12-02; each link is followed by a copy in the Internet Archive's
Wayback Machine:

- [Codex App Server](https://learn.chatgpt.com/docs/app-server.md) ([archived](https://web.archive.org/web/20261128152504/https://learn.chatgpt.com/docs/app-server.md)): requests for approval,
  their decisions, items and `turn/interrupt`. The details are those of the schema printed by
  `codex app-server generate-json-schema` of Codex CLI `0.172.0`.
- [ACP: Tool Calls](https://agentclientprotocol.com/protocol/tool-calls) ([archived](https://web.archive.org/web/20260520010114/https://agentclientprotocol.com/protocol/tool-calls)): `tool_call`,
  `tool_call_update`, the kinds and statuses of a tool call, `session/request_permission` and the
  kinds of its options.
- [ACP: Prompt Turn](https://agentclientprotocol.com/protocol/prompt-turn) ([archived](https://web.archive.org/web/20260520010741/https://agentclientprotocol.com/protocol/prompt-turn)): `session/cancel` and
  the stop reason `cancelled`.
