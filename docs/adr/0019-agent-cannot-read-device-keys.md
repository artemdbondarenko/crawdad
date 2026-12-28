# ADR-0019: The agent cannot read where clients keep their device keys

- **Status:** Accepted; decision 2 refined for Codex by [ADR-0023](0023-codex-approval-modes.md)
- **Date:** 2026-12-22
- **Refines:** decision 7 of [ADR-0013](0013-approval-modes.md)

## Context

[Issue #204](https://github.com/artemdbondarenko/crawdad/issues/204): a paired browser or the desktop app
keeps its device key on the disk of its machine, in the cookie store of the browser profile or in the files
of the app. When such a client runs on the machine of the service, the agent runs there too, as the same OS
user, and can read that file. Reading needs no confirmation in any mode, the safe one included: commands
that only read go without asking, and the sandbox of Codex limits writing and the network, not reading.
With the key, anyone acts as that device until the owner revokes it: opens every chat, answers requests
for approval, changes modes and confirms a new device of their own
([#130](https://github.com/artemdbondarenko/crawdad/issues/130)). The key has no expiry, and the theft
adds nothing to the list of devices.

Who attacks: whoever controls what the agent reads or runs, such as a foreign repository or a web page.
They can do whatever the mode of the chat lets the agent do without asking. The model and its provider
are a channel: a key that reaches them is stolen. The owner, the owner's processes outside the agent, the
superuser, and what the owner lets run outside the agent's confinement (the owner's rules of the agent,
hooks and servers of tools) are trusted.

Facts that shape the answer, checked with Codex CLI `0.172.0` on Linux:

- A permission profile of Codex forbids reading a path (`deny`), and the sandbox enforces it, also for a
  script of the working folder in a turn of the model. A profile passed in the `config` of `thread/start`
  is taken, and the configuration of a trusted working folder does not lift it.
- A folder forbidden at the start of a command stays closed for files that appear in it later. A forbidden
  path that does not exist does no harm.
- From the sandbox, `connect` to a Unix socket is refused and other processes are not visible: the control
  socket, D-Bus, X11 and the processes of the browser are out of reach.
- The service runs only on Linux, so the machine of the service is always Linux.
- A key that is not readable cannot be distinguished from the owner's by anything the service sees: the
  agent runs on the same machine as the same user. Binding a key to hardware needs the owner's touch or
  PIN, which Linux laptops mostly cannot ask for.

## Decision

1. **The service knows where clients on its machine keep keys.** It builds the list from its own
   environment (`HOME`, `XDG_CONFIG_HOME`, `XDG_DATA_HOME`), never from the working folder: the profile
   folders of Firefox and of the Chromium family (Chrome, Chromium, Edge, Brave), as packages, snaps and
   Flatpaks install them, the folder of the desktop app, and the data directory of Crawdad. The list holds
   folders, not files, so that journals of a database and files that appear later are covered.

2. **The adapter hides these places from the agent.** The service gives the list to the adapter when it
   creates it. An adapter that can forbid the agent to read them says so for each mode, or for itself
   when it reports no modes. Hiding is the agent's own confinement, never a rule of the adapter that the
   agent could pass by.

3. **The adapter keeps the hiding honest.** It checks, at the start and resumption of a session and
   during a turn, that the agent works under the confinement it was given, and stops the turn when it
   does not (decision 9 of ADR-0013).

4. **A free mode that does not hide the places is unavailable.** This adds a reason to decision 7 of
   ADR-0013. Modes without a sandbox of the operating system cannot hide them and stay unavailable.

5. **The safe mode stays.** It is what every other mode falls back to and is never unavailable. When an
   adapter does not hide the places in its safe mode, the client tells the owner that their keys are not
   protected with this agent.

6. **The owner knows the limits.** The documentation and the warning before a free mode name what is
   protected and what is not: other browsers and profiles outside the usual places, copies and backups of
   a profile, crash dumps, a debugging port of a browser, tools of servers the owner added that read files
   or run code, requests the owner approves, and code the owner runs.

## Consequences

- The adapter interface gets the list of places in the context of an adapter, a property of a mode that
  says it hides them, and the same for an adapter without modes. Adapters built outside this repository
  are rebuilt against the new `adapter-api`; its version stays `1.0` until the first release.
- The protocol gets a new reason why a mode is unavailable, and a sign that the keys are not protected
  with the agent of this run.
- The adapter of Codex starts and resumes threads with a permission profile instead of a sandbox mode, and
  no longer sends a sandbox policy with a turn. A task that needs those folders no longer works in Crawdad.
- The protection rests on the sandbox of the agent: a new version of the agent may change it. The adapter's
  check notices only a missing confinement.
- Other secrets of the owner, such as `~/.ssh`, can be hidden the same way
  ([#223](https://github.com/artemdbondarenko/crawdad/issues/223)).

## Alternatives considered

- **Running the agent as another OS user.** Not chosen: every owner would create a user and grant rights
  to the working folders as root, and the agent would need its own login, git and ssh.
- **A key bound to the device, proved by a signature.** Not chosen here: on the machine of the service the
  agent can ask the device to sign, so it protects only with the owner's touch or PIN on every connection,
  which Linux laptops mostly cannot ask for. It suits phones and other machines, which this decision does
  not cover.
- **Binding a key to what the device tells about itself**, such as its address or its browser. Rejected:
  the agent runs on the same machine and sends the same.
- **Recognising connections from the processes of the agent.** Not chosen: a key carried away and used
  later or from another device passes.
- **Changing keys often, and treating an old key as stolen.** Not chosen now: the agent reads the current
  key and uses it before the owner; it may come back as an addition.
- **Keeping the key only in memory.** Rejected: the owner would pair again at every start of a browser.

## Sources

- [Issue #204](https://github.com/artemdbondarenko/crawdad/issues/204),
  [#130](https://github.com/artemdbondarenko/crawdad/issues/130),
  [#136](https://github.com/artemdbondarenko/crawdad/issues/136),
  [#169](https://github.com/artemdbondarenko/crawdad/issues/169),
  [#223](https://github.com/artemdbondarenko/crawdad/issues/223)
- [ADR-0013](0013-approval-modes.md), [ADR-0014](0014-folder-trust.md)
- [Pairing and the device key](../../specs/pairing.md), [Agent adapters](../../specs/agent-adapters.md),
  [Codex adapter](../../specs/codex-adapter.md)
- [Codex: Permissions](https://developers.openai.com/codex/permissions), checked on 2026-12-22: permission
  profiles with `deny` rules for the file system.
