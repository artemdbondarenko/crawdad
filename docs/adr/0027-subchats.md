# ADR-0027: A subchat is a chat of its own that starts from a fork of the agent's record

- **Status:** Accepted
- **Date:** 2026-12-29
- **Refines:** decisions 1 and 3 of [ADR-0012](0012-session-registry.md), decision 3 of
  [ADR-0013](0013-approval-modes.md), decisions 1, 3 and 4 of [ADR-0021](0021-session-actions.md)

## Context

[Issue #266](https://github.com/artemdbondarenko/crawdad/issues/266): in the middle of a conversation the owner wants
to give the agent a separate task. In the same chat it litters the conversation; in a new one everything has to be
explained again, and nothing in the list shows where that chat came from. The owner asks for a **subchat**: a chat
started from another one, its **main chat**, whose agent knows the conversation so far.

Facts that shape the answer:

- Only the agent has the whole memory of a conversation: what it read, ran and thought. The timeline holds what the
  clients were shown.
- Agents differ. Codex can fork its record: the copy remembers everything up to a chosen turn and then lives on its
  own, also while the original is answering (Codex CLI `0.180.0`). Another agent may not be able to.
- Codex gives a fork the permissions of the request, not those of the original, and does not carry over what the owner
  allowed for the session.
- Codex refuses to delete a record while forks of it exist.
- A chat may be in a free mode. Revoking a device puts every chat back to the safe mode, but an empty chat is known
  only to its client.
- Every action on the list changes one chat, and every chat has a lock of its own.

## Decision

1. **A subchat is an ordinary chat with a link to its main chat.** The link is a field of its entry in the registry,
   set when it is created and never changed. After the start the two chats share nothing: each has its own timeline,
   name, mode, live session and **Stop**. There is one level: a subchat has no subchats. The link is not a group the
   owner makes up ([#113](https://github.com/artemdbondarenko/crawdad/issues/113)).
2. **The memory comes from the agent.** The service asks the adapter to start a session as a fork of the main chat's
   record, up to the last answer that has ended. The answer under way goes on and is not part of the memory.
3. **An adapter owes no fork, and says in advance whether it can.** Without a fork the subchat still starts, in the
   same place of the list, and the client says in red that its agent does not know the main chat. The owner has to see
   that before writing the task, so this one ability, unlike those of ADR-0021, is told before it is used.
4. **The fork comes first, the entry second.** The service writes the chat only when the session is there, and checks
   once more that the main chat exists and that no free mode was reset meanwhile. A fork that failed leaves no chat
   behind, and the text goes back to the owner. The service never replaces a failed fork by an empty memory on its
   own: the owner sees the red line first and sends again.
5. **A subchat starts in the mode its main chat has when the owner opens it,** not in the mode of new chats. A free
   mode taken over this way needs no new confirmation: the owner confirmed it for this conversation and sees it before
   sending. So that a revocation reaches a subchat that exists only in a client, the service names every reset of the
   free modes, and refuses a free mode shown before the last one.
6. **A main chat and its subchats are pinned, archived and deleted together.** Archiving is one write of the registry:
   all of them or none. A subchat can also be archived or deleted alone. Whoever brings back a chat of an archived
   main chat brings back all.
7. **A deletion goes from the subchats to the main chat,** each as ADR-0021 says, and stops at the first failure. What
   is left is still a main chat with subchats and can be deleted again.
8. **An action on several chats takes a lock of the whole group before the locks of its chats.** The service does not
   talk to an agent under it, and **Stop** never waits for it.

## Consequences

- A registry written before stays valid. An older version of the service that rewrites the registry loses the links,
  and subchats become ordinary chats.
- The conversation of the main chat is also in the agent's record of every subchat, until that is deleted too.
- A subchat counts towards the same limits as any chat, and a first message in it takes as long as a fork.
- An answer the main chat had stopped is part of the memory. Whether Codex forks after an answer cut by a crash was
  not checked; if it does not, the owner sees the red line and sends again.
- `session.delete` names every subchat the owner was shown. The limit of a message leaves room for several hundred;
  with more, some have to be deleted alone first.
- Accepted: what the main chat has read, instructions in foreign text included, acts in a subchat too, which may be in
  a freer mode. The same holds when the main chat itself is put into that mode.
- Accepted: the main chat and its subchats work in one folder and may overwrite each other's changes.

## Alternatives considered

- **The service sends the timeline to a new session as text.** Works with any adapter, but a long conversation does
  not fit, and words the owner never wrote would reach the agent as the owner's request.
- **A subchat always starts with an empty memory.** Simple, but the task has to be explained again.
- **The main chat keeps a list of its subchats.** Two entries change at every creation and deletion and can contradict
  each other.
- **The link the agent keeps in its record.** Not every agent has one, and the list has to look the same with all of
  them.
- **The groups of #113.** A subchat needs neither a name of the group nor a way to choose its members.
- **A subchat is archived when its main chat is.** One entry changes, but a subchat archived alone before would not
  come back with the others.
- **The client archives the chats one by one.** A lost connection leaves half of them in the list.
- **Write the chat first, fork later.** A failed fork would leave a chat that cannot answer.

## Sources

- [Issue #266](https://github.com/artemdbondarenko/crawdad/issues/266); helpers the agent starts by itself are not
  subchats: [#343](https://github.com/artemdbondarenko/crawdad/issues/343),
  [#344](https://github.com/artemdbondarenko/crawdad/issues/344); deleting the records of Codex:
  [#287](https://github.com/artemdbondarenko/crawdad/issues/287)
- `thread/fork` in the schema printed by `codex app-server generate-json-schema`, Codex CLI `0.180.0`
- [Chats](../../specs/sessions.md), [Conversation with the service](../../specs/conversation.md),
  [Agent adapters](../../specs/agent-adapters.md), [The codex adapter](../../specs/codex-adapter.md)
