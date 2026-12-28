# ADR-0023: Codex works in the folder under a permission profile of its mode

- **Status:** Accepted
- **Date:** 2026-12-28
- **Refines:** decision 5 of [ADR-0008](0008-codex-cli-adapter.md), decision 1 of
  [ADR-0013](0013-approval-modes.md), decision 3 of [ADR-0014](0014-folder-trust.md), decision 2 of
  [ADR-0019](0019-agent-cannot-read-device-keys.md)

## Context

[Issue #136](https://github.com/artemdbondarenko/crawdad/issues/136): the adapter `codex` reports no
modes, so every chat with Codex runs read-only and every change of a file is a request to the owner. The
owner who wants Codex to work on a task goes back to Codex CLI. The adapter also starts `codex app-server`
in the working folder as soon as the service starts, and lists what Codex reads from the folder as one
item that never changes, so the trust of [ADR-0014](0014-folder-trust.md) shows the owner nothing.

Who attacks: whoever controls what Codex reads or runs, such as a foreign repository, a web page or the
agent itself acting on them. In a mode that edits without asking they can write any file the mode allows.
The owner, the owner's own configuration of Codex CLI and the owner's processes outside the agent are
trusted, as in [ADR-0019](0019-agent-cannot-read-device-keys.md).

Facts that shape the answer, checked with Codex CLI `0.172.0` on Linux:

- A permission profile that extends `:workspace` lets a command write the folders of the thread and their
  subfolders, keeps `.git`, `.agents`, `.codex` and `.aws` of the folder read-only, and closes the
  network. `/tmp` and `$TMPDIR` are writable unless the profile sets `:slash_tmp` and `:tmpdir` to `read`.
- A path on `deny` cannot be read by a command, also one the owner approves or one an `allow` rule of the
  owner lets run: Codex does not offer to leave the sandbox for it and asks the owner nothing.
- Starting or resuming a thread with a profile in its `config` writes nothing to `~/.codex/config.toml`.
  Without a record of trust there, Codex reads the instructions and skills of a project, but does not
  apply its MCP servers, hooks, rules or agents. A project the owner trusted in Codex CLI gets its MCP
  servers started when a thread opens; its hooks need another consent of the owner in Codex.
- Choosing a profile for one turn needs the experimental API, which the adapter does not use
  ([ADR-0008](0008-codex-cli-adapter.md), decision 3). `thread/resume` of a loaded thread keeps its
  profile; after `thread/unsubscribe` it takes the new one. Codex holds an unloaded thread for 60 seconds.
- `codex app-server` started in a folder opens the `.codex/config.toml` of that folder before any thread,
  and writes nothing into it during the calls the adapter makes.
- Codex reads its configuration from the folder of the thread and from every folder above it up to the
  root of the project: the nearest folder with a marker of `project_root_markers` (`.git` by default; a
  worktree is its own root).

## Decision

1. **Two modes.** *Ask before changes* (`ask`) is the safe mode: only commands that only read go
   without asking. *Work in the folder* (`folder`) also lets Codex change files and run commands that
   change something in the working folder without asking. Both are decided by the owner and bounded by
   the sandbox of Codex, and both hide the places of device keys.

2. **A mode is a permission profile of the thread.** `ask` extends `:read-only`. `folder` extends
   `:workspace`, keeps `/tmp` and `$TMPDIR` on `read`, and keeps the files of instructions of the folder
   on `read`: `AGENTS.md`, `AGENTS.override.md` and the fallback names the owner set. Writing there, a
   commit, the network and writing anywhere else are requests to the owner. The caches of build tools in
   the home folder (`~/.m2`, `~/.cache`, `~/.npm`, `~/.gradle`) are writable in `folder`, so that a build
   and its tests do not ask at every step; `folder` therefore reaches outside the working folder.

3. **The owner's secrets are closed in both modes.** Besides the places of device keys, both profiles
   forbid reading `~/.ssh`, `~/.aws`, `~/.gnupg` and `~/.codex/auth.json`. Nothing the owner answers in
   Crawdad opens them, so the owner pushes over SSH and signs commits outside the agent.

4. **A change of mode reopens the thread.** Before the next text after a change, the adapter lets go of
   the thread, waits for Codex to close it, up to 90 seconds, and resumes it with the profile of the new
   mode. This also drops what the owner allowed for the session. The names of the profiles carry a random
   part new at every start of Codex, so no file can describe them in advance, and the adapter checks that
   every thread it opens runs under the profile of the mode of its own chat.

5. **Codex starts outside every repository.** The process runs in an empty folder, open to the owner
   only, in the runtime directory of the service. The adapter refuses to start when that folder lies
   inside a repository. The working folder is first named to Codex when a session opens.

6. **The list of what Codex reads is complete and detailed.** The adapter reads the folders Codex reads,
   with its own code, and lists every entry of `.codex/config.toml` as an item of its own, the entries
   that run commands or change the sandbox, the approvals or the profiles first. Files of the repository
   that a command of an MCP server or a hook runs are part of the fingerprint of its item. The version of
   the running Codex is an item too, so an update of Codex asks for trust again. A link to a folder where
   Codex reads its configuration, a link out of the repository, a file that is not a regular one, or a
   list that cannot be made in 10 seconds or within the limits leaves the folder untrusted, with a line
   that says why.

7. **The settings of Codex CLI stay the owner's.** The adapter writes nothing into them: trusting a folder
   in Crawdad does not trust the project in Codex CLI. The descriptions of the modes say that the owner's
   own rules and MCP servers of Codex act outside the limits of a mode, that the configuration of the
   project acts only when the owner trusted it in Codex CLI, that reading outside the folder is open, and,
   for `folder`, which files still ask and that files of the folder and of the caches may later run in
   the owner's own tools.

## Consequences

- The adapter interface gives the adapter the runtime directory of the service. The service and the
  clients need no change: they already show modes, their descriptions and the pages of trust.
- The adapter gets a library to read TOML.
- After the update, every owner of `codex` trusts the working folder again: the list is new.
- Chats of `codex` saved in the mode `default` continue in `ask` ([`SES-32`](../../specs/sessions.md)).
- An agent in `folder` can put into a cache something that a build of another project of the owner runs,
  or a git hook outside `.git` that the owner's own git runs. The description of the mode says so; the
  sandbox cannot tell a cache from a trap.
- Neither the agent nor a command the owner approves can push over SSH or sign with GPG.
- The first text after a change of mode waits about a minute.
- The protection rests on the sandbox of Codex CLI `0.172.0`; a new version may change it, and it asks for
  trust again.
- Opening a closed place of the owner's secrets where a task needs it stays with
  [#223](https://github.com/artemdbondarenko/crawdad/issues/223).

## Alternatives considered

- **The sandbox of the mode in every turn.** Rejected: a sandbox does not forbid reading, so `folder`
  would show the agent the device keys again.
- **A profile chosen for every turn.** Rejected: it needs the experimental API, which may change with
  any version of Codex, for an operation the owner does rarely.
- **Starting Codex in `/`.** Not chosen: nothing showed that Codex writes into its own folder, but a write
  there would fail without a word.
- **Starting Codex in the working folder.** Rejected: it opens the configuration of the repository before
  the owner trusts it.
- **Showing `.codex/config.toml` as one item.** Rejected: the owner would see that the file changed, not
  that a new MCP server runs a command.
- **Keeping the caches of build tools behind a request.** Not chosen: the tests of a project would ask at
  every step, and the owner would go back to Codex CLI.

## Sources

- [Issue #136](https://github.com/artemdbondarenko/crawdad/issues/136),
  [#128](https://github.com/artemdbondarenko/crawdad/issues/128),
  [#130](https://github.com/artemdbondarenko/crawdad/issues/130),
  [#204](https://github.com/artemdbondarenko/crawdad/issues/204),
  [#223](https://github.com/artemdbondarenko/crawdad/issues/223)
- [Codex adapter](../../specs/codex-adapter.md), [Agent adapters](../../specs/agent-adapters.md),
  [Trust in the working folder](../../specs/folder-trust.md)
- [Codex: Permissions](https://developers.openai.com/codex/permissions) and
  [Codex: Sandboxing](https://developers.openai.com/codex/concepts/sandboxing), checked on 2026-12-23:
  the protected folders of `:workspace`.
- [Claude Code: Sandboxing](https://code.claude.com/docs/en/sandboxing), checked on 2026-12-23: places of
  credentials hidden by default.
