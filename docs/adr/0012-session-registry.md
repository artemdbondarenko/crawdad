# ADR-0012: A chat is an entry of the service's session registry, not a connection

- **Status:** Accepted; decision 7 refined by [ADR-0013](0013-approval-modes.md), decisions 1 and 7 by
  [ADR-0021](0021-session-actions.md), decision 4 by [ADR-0024](0024-answer-order.md), decisions 1 and 3 by
  [ADR-0027](0027-subchats.md)
- **Date:** 2026-12-12
- **Refines:** decisions 1, 6 and 7 of [ADR-0009](0009-approvals-and-tool-events.md) and its consequence
  "a session no longer outlives its connection"

## Context

[Issue #91](https://github.com/artemdbondarenko/crawdad/issues/91) asks for a list of the owner's chats
that survives a reload of the page, a lost connection, a restart of the service and a reboot, where the
agent keeps the context of each chat. Today one WebSocket connection is one session (`MSG-3`), a closed
connection ends it (`ADAPTER-14`, ADR-0009 decision 7), and nothing about a conversation is kept: the
service keeps devices and TLS (`FILE-3`), and the adapter interface has no way to come back to a session
once it has ended.

What the answer has to allow for:

- An adapter may or may not be able to give the agent back the context of an earlier session. One that
  can needs an id of its own for it — an external id — to keep in the service.
- An adapter that can resume a session may find it held by another writer, or gone.
- What an adapter can hand back about an earlier session need not be what the owner was shown: requests
  for approval, the owner's choices and declined actions may be missing.
- Whatever an adapter keeps on disk to resume a session holds the owner's conversation.
- The service has one owner, one adapter and one working folder per run (`InstanceLock`, `--agent`,
  `--workdir`).

How each adapter meets this is recorded with that adapter, not here.

## Decision

1. **A chat lives in the service's registry.** The registry is a file in the data directory, replaced
   atomically (`FILE-5`), behind a storage interface so the format can change. An entry holds the
   Crawdad id, the adapter, the working folder, the adapter's external id, the title, the times of
   creation and of the last turn, and the state. An entry is written with the first message, not with
   **New chat**. Only entries of the adapter and folder of this run are shown.
2. **One connection, many chats.** A client opens any chat of the registry over one connection and names
   it by `session_id` in every message; `MSG-3` "one connection is one session" goes. Every paired device
   sees every chat. Changes of a chat's summary go to every connection.
3. **A chat outlives its connection; a live session does not have to.** The adapter's session is raised
   under a chat when the owner writes to it (`resumeSession` by external id, or a new session with a note
   that the agent does not remember) and released when the chat is idle and nobody has it open, or when
   the adapter holds too many. `ADAPTER-14` becomes "release", not "end".
4. **The service keeps the timeline of a chat.** The service appends what the client was shown — the
   owner's texts, answers, tool calls, requests for approval with their outcomes, and notes — to a file
   per chat in the data directory, and a client that opens a chat reads its timeline in pages from the
   service. The timeline is the same for every adapter, and the adapter is asked only to give the agent
   its context back (decision 7).
5. **Who may answer a request.** Only a connection that has the chat open and was sent that request
   (live, or in a page of history while it is open). Replaces ADR-0009 decision 1 "only the connection
   of the session".
6. **Nothing stays allowed without a client.** When the last connection of the service closes, every open
   request is declined and every turn stopped; chats stay. Revoking a device stops the turns it started
   and declines their requests. Switching chats stops nothing. Replaces ADR-0009 decisions 6 and 7.
7. **An adapter that resumes sessions does it on Crawdad's terms.** Such an adapter:
   - returns an external id with every new session and keeps what it needs to resume that session;
   - resumes only external ids the service gives it from the registry of its own adapter and folder;
   - applies the working folder, sandbox and approval policy of the current run on every resume and on
     every turn, never ones kept with the session (`ADAPTER-15` holds after a resume as before);
   - reports a session held by another writer as busy and a session it cannot find as gone, and resumes
     nothing else in their place;
   - keeps whatever it writes to resume a session readable by the owner only;
   - never lets its external id reach the protocol.

   An adapter that cannot resume returns no external id, and its chat goes on in a new session with a
   note. Each adapter's spec says how it meets these rules.
8. **Limits.** Chats open per connection, live sessions per adapter, new chats per device per minute, size
   of one timeline and of all timelines (values in the spec).
9. **The timeline is shown in today's dialect.** No Markdown version is stored with the timeline; an old
   answer may look different after an update of the client.

## Consequences

- Crawdad keeps conversation content on disk for the first time (decision 4): `0600`, never in the log,
  part of the owner's backups. The registry grows until deleting chats exists (#114);
  how a chat is deleted is in [ADR-0021](0021-session-actions.md).
- An adapter that resumes sessions keeps a second copy of the conversation in its own storage, under the
  owner's account; what that means for the owner is stated in that adapter's spec.
- The protocol changes incompatibly (`MSG-2`, `MSG-3`, `MSG-6`, `MSG-8`, `MSG-17`, `MSG-19`, `UI-5`,
  `UI-10`, `UI-16`); client and service ship in one jar. The adapter interface gains resume and an
  external id while its version stays `1.0` (before the first release); built-in adapters that kept
  sessions only for one connection change their own specs to meet decision 7.
- `FILE-3` gains the registry and the timelines; the service log gains events of a chat's life without
  title or content.
- Grouping, actions on chats, filters and autostart are separate features (#113–#116).

## Alternatives considered

- **Client only: one connection per chat while the page is open.** Nothing on the service changes; chats
  are lost on reload, closed tab and lost connection.
- **Timeline in the browser** (`localStorage`). Survives a reload, not a restart of the agent's context;
  each browser profile has its own list.
- **Sessions outlive connections in memory only.** Survives reloads, not a restart of the service.
- **The adapter as the registry** (the adapter lists the sessions it keeps). Works only for adapters that
  keep sessions, and only as far as each one can list them; new and empty chats may be missing.
- **Timeline from the adapter.** The adapter would hand back the timeline of a chat from what it keeps
  to resume it. Rejected: what an adapter keeps need not hold the requests for approval, the owner's
  choices and the declined calls, so the timeline would show less than the owner saw and decided; an
  adapter that cannot resume would have no timeline after a restart; and every adapter would have to
  translate its own records into the protocol.
- **Timeline from the adapter, plus what it loses kept by the service.** Both a translation in every
  adapter and storage in the service: the most work, for a timeline no better than decision 4.
- **An embedded database** for the registry: a new dependency and license check (ADR-0005); one JSON file
  is enough for one owner, behind an interface.
- **Requests stay open without a client, with or without a time limit.** Leaves an action of the agent
  waiting with nobody to answer; a separate decision if ever wanted.

## Sources

- [Issue #91](https://github.com/artemdbondarenko/crawdad/issues/91) and sub-issues #107–#112
- [ADR-0009](0009-approvals-and-tool-events.md), [ADR-0007](0007-agent-adapter-plugins.md),
  [ADR-0005](0005-license-policy.md)
- [Chats](../../specs/sessions.md), [Agent adapters](../../specs/agent-adapters.md) (resuming
  sessions), [Conversation with the service](../../specs/conversation.md)
