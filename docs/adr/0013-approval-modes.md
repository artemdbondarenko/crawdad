# ADR-0013: The owner chooses an approval mode of the agent for each chat

- **Status:** Accepted; decision 1 refined for Codex by [ADR-0023](0023-codex-approval-modes.md), decision 3
  by [ADR-0027](0027-subchats.md)
- **Date:** 2026-12-18
- **Refines:** decision 4 of [ADR-0009](0009-approvals-and-tool-events.md), decision 7 of
  [ADR-0012](0012-session-registry.md)

## Context

[Issue #128](https://github.com/artemdbondarenko/crawdad/issues/128) asks that the owner choose, from a
client, how much the agent may do without asking: its approval mode. Decision 4 of ADR-0009 left this
for later: the adapter names the modes of its agent, and the owner picks one. Until now each adapter fixes one mode of
its agent, and the adapter interface and the protocol have no notion of a mode.

What the answer has to allow for:

- Agents mean different things by a mode. One sets a boundary enforced by the operating system — read
  only, or writing in the working folder — acts inside it without asking and asks beyond it; who answers
  is a separate setting, the owner or a model of the agent. Another sets kinds of actions that go without
  asking, such as edits or commands, and decides the rest by asking the owner, by a model, or by refusing,
  with no sandbox of the operating system behind it. A third, a protocol for agents, gives a mode only an
  id, a name and a description. So no single ladder of modes fits every agent, and a name alone does not
  tell a client which mode is safe.
- A mode may be a stage of work that the agent leaves by itself, such as planning, which ends when the
  owner approves a plan and may name the mode to go on in.
- An agent may take a new mode between two turns of a session without losing the conversation.
- What the owner allowed "for this session" may outlive a change to a stricter mode, and may be dropped
  only by unloading the session and resuming it.
- An agent that runs commands without a sandbox can reach the control socket of the service, and the
  control socket gives a pairing code to any process of the owner's OS user.
- The service has one adapter and one working folder per run; all paired devices are equal
  ([ADR-0002](0002-service-and-thin-clients.md), decision 5).

How each adapter maps its agent onto the decision is recorded with that adapter, not here. Three threat
reviews of the scheme preceded this decision; their measures are decisions 5 to 9.

## Decision

1. **The adapter names the modes of its agent and describes each by common properties.** A mode has an
   id, a label, a description, and three properties: what goes without asking (edits in the working
   folder, commands that only read, commands that change something, actions outside the folder and on
   the network), who decides the rest (the owner, a model, nobody), and what confines the agent (a
   sandbox of the operating system, the agent's own rules, nothing). The adapter marks one mode as safe:
   nothing but reading goes without asking, and the owner decides the rest. A mode whose properties
   are not given counts as the most dangerous. Crawdad draws every rule below from these properties and
   knows no agent by name.

2. **A mode belongs to a chat.** Every chat keeps its mode in the registry, through closing it and
   restarting the service; changing it in one chat changes no other. The mode in force is the one in
   the registry: an adapter applies it on starting and resuming a session and on every turn, never one
   from the agent's own settings or kept with its session. This replaces "the approval policy of the
   current run" in decision 7 of ADR-0012.

3. **New chats start in a mode the owner sets for an adapter and a working folder.** A mode chosen for
   one project never applies by itself in another. Until the owner sets it, a new chat starts in the
   safe mode. Changing the setting changes no existing chat.

4. **A change applies from the next message.** An answer under way finishes in the mode it began in.
   The one exception is a change the agent proposes in a request for approval, such as leaving a plan:
   it applies at once, and only when the owner chose the option that names the mode.

5. **A change drops what the agent was allowed for the session.** On every change of mode except back
   to the same one, the adapter drops the answers "allow for this session" its agent keeps, and the
   next turn waits until that is done. Every message carries the mode its client showed, and the
   service checks it against the mode of the chat when the turn starts.

6. **A free mode is confirmed, recorded and bounded.** A free mode is one in which anything besides
   reading goes without asking, or in which someone else than the owner decides. The client confirms
   it with a warning that says what follows: changed files and repository hooks run without a
   question, the agent works while any client is open, and, without a sandbox, a command may pair a new
   device. Every change of a mode or of the setting is written to the log and the timeline with the
   device that made it. A chat changes mode at most six times a minute.

7. **Free modes are offered only where they cannot reach Crawdad.** They are unavailable when the
   working folder holds the data directory of Crawdad, is the home folder, or contains it. While a new
   device could be paired without a confirmation from a paired one, modes in which edits go without
   asking, and modes without a sandbox in which changing commands go without asking or a model decides,
   were unavailable too; since pairing needs that confirmation (#130), this condition is met and those
   modes are offered. A mode of a chat or of the setting that is missing or unavailable is the safe
   mode. [ADR-0019](0019-agent-cannot-read-device-keys.md) adds a reason: a free mode in which the agent can
   read where clients keep their device keys.

8. **Revoking a device resets every free mode.** Revoking any device sets every free mode of every chat,
   of every adapter and folder, and every setting for new chats back to the safe mode, and stops the
   answers under way in those chats. A reset that could not be saved is done at the next start.

9. **An adapter keeps its modes honest.** It checks that the agent took the mode it was given and
   stops the turn when it did not; a mode keeps the agent's permission rules in the working folder from changing
   without a question; and a mode whose meaning changes gets a new id.

Rules of the agent's own settings that let a call go without asking in any mode — the owner's, or the
repository's once the folder is trusted — are settings of the agent, stronger than the mode, as they are
in the agent's own clients. Crawdad does not see them and accepts them.

## Consequences

- The adapter interface gets the list of modes, a mode on starting and resuming a session and on every
  turn, a way to drop the session's answers, an option of a request that names a mode, and an event that
  the agent changed its mode. Adapters built outside this repository are rebuilt against the new
  `adapter-api`; its version stays `1.0` until the first release.
- The protocol gets the modes and the setting in `service.ready`, the mode in the summary of a chat and
  in every `user.message`, and messages to change the mode of a chat and the setting. A client of an
  older page gets `error` on every text and has to reload.
- The registry of chats gets the mode of each chat and the device that set it; an entry without one is
  in the safe mode, so the format keeps its version. The data directory gets the settings for new chats.
- Revoking a device changes chats of other adapters and folders, an exception to `SES-3`.
- Each adapter's spec gives its modes and how they map onto its agent. An adapter that drops what was
  allowed for a session by resuming it offers free modes no earlier than resuming sessions (#109), and
  until pairing a new device needed a confirmation (#130) most free modes were unavailable; dropping may
  make the next turn wait.

## Alternatives considered

- **A mode as a name and a description only, as in ACP.** Not chosen: a client could not tell a safe
  mode from a free one, and neither a safe default nor the rules of decision 7 could be checked.
- **One ladder of modes defined by Crawdad, which each adapter maps to its own.** Not chosen: planning
  and modes in which a model decides do not fit a ladder, and one name would mean a sandbox for one
  agent and mere rules for another.
- **Modes as one kind of general settings of a session, like ACP's configuration options.** Not chosen
  now: broader than the issue, and the mode would still need the properties of decision 1.
- **One mode for the whole service, or a setting for new chats per adapter alone.** Not chosen: a free
  mode chosen for the owner's own project would apply by itself in a repository just cloned.
- **A change of mode applying at once where the agent can.** Not chosen: the behaviour would depend on
  the agent; **Stop** ends an answer at once in every agent.
- **Keeping the session's answers when the mode is lowered.** Rejected: the agent would go on doing
  without a question what was allowed before.
- **Asking the owner to trust a repository only before a free mode.** Not chosen: what an agent reads from
  a folder matters in every mode; trust is asked for before any ([ADR-0014](0014-folder-trust.md)).
- **Starting the agent without its own rules, or treating every mode as free when it cannot.** Not
  chosen: the agents' own clients let rules stand over modes too, an agent may offer no way to leave
  them out, and leaving out every setting would drop the owner's hooks and servers with them.
- **A confirmation checked by the service.** Not chosen: a stolen device key could send it as well; the
  record of decision 6 and the reset of decision 8 bound the harm instead.
- **Offering free modes without a sandbox while pairing needs no confirmation, with a warning only.**
  Rejected: a command of the agent could pair a device of its own and act in every chat.

## Sources

- [Issue #128](https://github.com/artemdbondarenko/crawdad/issues/128), [#109](https://github.com/artemdbondarenko/crawdad/issues/109)
  and [#130](https://github.com/artemdbondarenko/crawdad/issues/130)
- [ADR-0002](0002-service-and-thin-clients.md), [ADR-0009](0009-approvals-and-tool-events.md),
  [ADR-0012](0012-session-registry.md)
- [Agent adapters](../../specs/agent-adapters.md) (modes), [Chats](../../specs/sessions.md),
  [Conversation with the service](../../specs/conversation.md)
- [ACP: Session Modes](https://agentclientprotocol.com/protocol/session-modes) and
  [Session Config Options](https://agentclientprotocol.com/protocol/session-config-options), checked on
  2026-12-17: modes as an id, a name and a description, and their replacement by configuration options.
