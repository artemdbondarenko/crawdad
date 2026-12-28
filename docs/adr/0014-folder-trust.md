# ADR-0014: The agent works only in a folder the owner trusts

- **Status:** Accepted; decision 3 refined for Codex by [ADR-0023](0023-codex-approval-modes.md)
- **Date:** 2026-12-18
- **Refines:** decision 5 of [ADR-0002](0002-service-and-thin-clients.md), repository trust

## Context

An agent reads configuration from the folder it works in: instructions, skills, hooks, servers of tools,
settings, rules of permissions, environment variables. Some of it runs programs, and some of it lets a
call go without asking in any approval mode ([ADR-0013](0013-approval-modes.md)). Whoever writes to the
repository writes this configuration too, and `git pull` changes it without a word.

Decision 5 of ADR-0002 says that the service asks the owner to trust a repository before the first
session of a folder and an adapter, if the adapter executes such configuration and the folder holds it.
Nothing asks yet. What that decision leaves open:

- where the question is asked, when the service often starts without a terminal;
- what happens when the configuration changes after the answer;
- what happens when the owner does not trust the folder;
- that "executes" and "holds" may become true later: a new version of an agent reads a new file, and
  a file appears under a name that meant nothing before.

A threat review of the scheme preceded this decision; its measures are decisions 2 to 6.

## Decision

1. **Crawdad always asks.** Trust belongs to an adapter and a working folder. The client asks the owner
   before the first text to that adapter in that folder, whatever the adapter reports about itself and
   whatever the folder holds. This replaces the condition of decision 5 of ADR-0002.

2. **Without trust the agent does not run there.** No session is started or resumed and no turn begins.
   Before that, an adapter starts nothing in the folder and does not point its agent at it; it may only
   read files to list them.

3. **The adapter lists what its agent reads, and the service remembers it.** Only the adapter knows its
   agent's files. It lists what the agent reads by itself when a session starts, with a fingerprint of the
   content, within limits. The service keeps what the owner trusted, checks it before every turn and
   after it, and withdraws the trust when anything changed. A folder made anew at the same path is another
   folder.

4. **The question shows what changed, and says what is not checked.** It shows what is new, changed or
   gone since the owner last trusted the folder, first what can run or allow commands, and the changed lines
   of instructions. It never shows the value of an environment variable. It says that files the
   configuration refers to and the code of the repository are not checked.

5. **The answer names what was shown.** It carries the adapter, the folder and the fingerprint the client
   showed. When they are no longer the current ones, nothing is trusted and the client asks again.

6. **Revoking a device takes back all trust**, in every folder and for every adapter, as it resets
   every free mode (ADR-0013, decision 8).

## Consequences

- The adapter interface gets a list of the repository configuration, and an adapter may no longer start
  its agent in the working folder when it is created.
- The protocol gets the state of trust in `service.ready` and messages to read the question and to
  answer it. The data directory gets what the owner trusted, the text of instructions included.
- Every folder is asked about once, an empty one too. An agent that changes its own instructions makes
  the client ask again before the next text. Cloning a repository again into the same folder does too.
- The configuration is read twice in every turn.
- Between a check and the moment the agent reads a file, another process can still change the file; the
  check after the turn finds a change that stays.

## Alternatives considered

- **Asking only when the adapter executes configuration and the folder holds some**, as in ADR-0002. Not
  chosen: both change without the owner noticing, and a wrong "no" means no question at all.
- **Asking in the terminal at start, or with an option.** Not chosen: the service may start without a
  terminal, and the owner may be at another device.
- **Asking once per folder.** Not chosen: a hook that comes with `git pull` would run without a word.
- **Running the agent without the repository's configuration when the owner does not trust it.** Not
  chosen: whether an agent can do so, and completely, differs from agent to agent.
- **Following every reference: scripts of hooks, imports, files of skills.** Not chosen: the adapter would
  have to know every format of its agent, and a program can load anything; the question says so instead.
- **A fingerprint of the whole repository.** Not chosen: every edit would ask again.

## Sources

- [Issue #128](https://github.com/artemdbondarenko/crawdad/issues/128)
- [ADR-0002](0002-service-and-thin-clients.md), [ADR-0007](0007-agent-adapter-plugins.md),
  [ADR-0013](0013-approval-modes.md)
- [Trust in the working folder](../../specs/folder-trust.md), [Agent adapters](../../specs/agent-adapters.md)
