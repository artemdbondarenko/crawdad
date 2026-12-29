# ADR-0021: The owner's order of chats is Crawdad's; a deletion starts at the agent

- **Status:** Accepted; decisions 1, 3 and 4 refined by [ADR-0027](0027-subchats.md)
- **Date:** 2026-12-27
- **Refines:** decisions 1 and 7 of [ADR-0012](0012-session-registry.md) and its consequence "the registry grows
  until deleting chats exists"

## Context

[Issue #114](https://github.com/artemdbondarenko/crawdad/issues/114): the owner renames chats, pins them, puts
them into an archive and deletes them. A chat is an entry of the registry with a timeline
([ADR-0012](0012-session-registry.md)), and the agent keeps a record of its own of the same conversation, which
the owner may see in the agent's own program.

Facts that shape the answer:

- Agents differ. One has an archive and refuses to go on with an archived session, another goes on with it, a
  third has none. Some erase a session, some only hide it, some do neither.
- The agent's record may be held by another program at that moment, or be gone already.
- The external id is the only way to the agent's record, and it is kept only in the registry.
- The owner wants a deletion to be one: no mark "deleted", no files left behind.
- Every paired device has the same rights. A device in wrong hands could read everything before; now it can also
  destroy it.

## Decision

1. **The list belongs to Crawdad.** The name of the owner, the pin and the archive are fields of the entry in
   the registry. The clients show a chat by them alone, so the list looks the same with every agent. Archiving
   moves no files.
2. **The agent follows where it can.** After a new name or a move into or out of the archive, the service asks
   the adapter to do the same with the agent's record. The outcome changes nothing in Crawdad; a failure goes to
   the log and is not tried again. Nothing comes back from the agent. A pin is only the order of our list, and
   the agent does not hear of it.
3. **An adapter owes none of this.** Each change is optional, and the default answer is "not supported". There
   is no separate question whether an adapter can: the answer to the change itself says it. The client therefore
   warns of the agent's record in general words before a deletion and says exactly after it.
4. **A deletion goes from the agent to the registry:** the agent's record, then the timeline, then the entry.
   Until the agent's record is dealt with, the id that leads to it is not lost, and after a failure at any step
   the chat is still in the list, so the owner can delete it again. Where the adapter does not support deleting,
   the chat is deleted from Crawdad all the same.
5. **A chat that is being deleted is closed.** It starts no turn and writes nothing, so nothing late creates its
   files again.
6. **"Deleted" means erased.** An adapter whose agent can only hide a session says that it does not support deleting.

## Consequences

- The registry and the timelines can shrink; a full store is no longer a dead end.
- The order in Crawdad and in the agent's own program may differ: with an adapter that does not support a
  change, after a failure, and when the owner changes something there.
- A chat deleted while its adapter does not support deleting leaves the agent's record for good: its id is
  gone with the entry, and a later version of the adapter cannot find it.
- A deletion may take as long as the start of a session and an answer of the agent. If it then fails, the answer
  that was stopped for it stays stopped.
- Pieces of a text may stay in internal journals of an agent for a while. Crawdad does not write to files of an agent.
- The confirmation is the client's. The service cannot tell a confirmed deletion from another; it only refuses one
  that was asked for before a turn the owner has not seen.

## Alternatives considered

- **The entry of the registry first, the rest later.** The chat is gone at once, but the way to the agent's
  record is lost with it, or needs a second list of unfinished deletions.
- **Archive in Crawdad only.** Nothing can differ, but what the owner has put away stays in the list of the
  agent's own program.
- **An adapter must support all of it.** Shuts out agents that cannot.
- **The adapter says in advance what it supports.** One more thing to keep in step with what it then does, only
  for a more exact warning.
- **A bin with a time to restore.** A chat that is put away for later is what the archive is for.
- **Cleaning the agent's internal journals.** Crawdad would write to files of another program while it runs.

## Sources

- [Issue #114](https://github.com/artemdbondarenko/crawdad/issues/114); the adapter `codex`:
  [#287](https://github.com/artemdbondarenko/crawdad/issues/287)
- [Chats](../../specs/sessions.md), [Conversation with the service](../../specs/conversation.md),
  [Agent adapters](../../specs/agent-adapters.md)
