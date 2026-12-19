# Crawdad

**A client that runs Claude Code and keeps you close to your code.**

> **Status:** early development. The service and the client talk to a fake agent, or to Codex CLI
> through the adapter this repository builds; Claude Code is not connected yet.
>
> Pairing, device keys and TLS required by [ADR-0002](docs/adr/0002-service-and-thin-clients.md)
> are implemented as the [specification](specs/) describes them. See
> [development](docs/development.md#run-the-service) and [remote access](docs/remote-access.md).

## The problem

Working with an AI coding agent, it is easy to lose touch with your own code. You describe what you
want, the agent writes it, and by the time you open the pull request it reads like someone else's
work:

- **While the agent works**, you cannot see what your words turn into. You say "this needs to be
  restricted", and you don't know whether that became an `if`, an exception or a validation rule, or
  where it went.
- **When you review**, the pull request is new code to you. You understand it only slightly better
  than any other reviewer, because you didn't see it being written and can't tell which part
  implements which of your requirements.
- **Later on**, you come back to the code and can't find its entry points and exits.

## The idea

Crawdad makes the path from what you want to the code that does it visible, in both directions:

**intent → requirements → code**

- An **intent** is an abstract goal: *users must not see other users' orders*.
- A **requirement** is a concrete, verifiable condition: *requesting an order with someone else's
  `userId` returns 403*. One intent unfolds into one or more requirements.
- **Traceability** means you can follow any intent down to the code that implements it, and walk
  back from any piece of code to the requirement and intent it exists for. Crayfish walk backwards;
  so can you.

How exactly to achieve this is still being designed.

## Scope

Crawdad is a client, not an agent:

- **It runs Claude Code** and aims to support everything Claude Code's own interface does.
- **It edits the standard agent settings** through its UI. Settings it doesn't cover remain
  available through the agent's own configuration files.
- **It does not include its own AI agent** or its own code editor. Working with code relies on an
  existing IDE or on open-source editor components.
- **Other model providers** may be supported, but only as long as they don't get in the way of the
  main idea.

## Platforms

Linux is the primary platform. Windows support is planned. macOS is not tested.

## Requirements

Crawdad runs the Claude Code installed on your machine. It does not include Claude Code.

- Install Claude Code by following
  [Anthropic's official instructions](https://code.claude.com/docs/en/overview).
- Sign in to Claude Code with your own Claude account. Crawdad never sees, stores or passes on
  your credentials.

The minimum supported version of Claude Code will be stated here once there is something to run.

### Codex CLI

The agent adapter this repository builds, `codex`, runs Codex CLI by OpenAI. Crawdad does not
include Codex CLI and is not made or endorsed by OpenAI.

- Install Codex CLI by following OpenAI's instructions, for example with
  `npm install -g @openai/codex`.
- Sign in to Codex CLI with your own OpenAI API key:
  `printenv OPENAI_API_KEY | codex login --with-api-key`. Crawdad never sees, stores or passes on
  the key; OpenAI bills its use to you.

How to build the adapter and start the service with it: [development](docs/development.md#the-codex-adapter).

## Your chats

Crawdad keeps every chat with the agent on the computer where its service runs. The list of chats, and
each chat as you saw it, outlive a reload of the page, a restart of the service and a reboot. The agent
remembers a chat it goes on with where its adapter can give the context back; otherwise the chat says
that it does not.

- The chats are files in `~/.local/share/crawdad/` (or in `$XDG_DATA_HOME/crawdad/`), open to your OS user
  only: `sessions.json` is the list, and `timelines/` holds the conversations, with commands, paths and
  output, which may contain secrets.
- The service shows the chats of the agent and the working folder it was started with. The others stay in
  the files.
- Every paired device sees every chat.
- There is no way yet to delete a chat in Crawdad
  ([issue 114](https://github.com/artemdbondarenko/crawdad/issues/114)).

The rules are in [Chats](specs/sessions.md).

## How the project is built

- **Specification first.** Requirements are written down before code. The specification lives in
  [`specs/`](specs/) and may run ahead of the code; every place where the code does not match it
  yet is listed in the specification itself.
- **Architecture decisions** are recorded as ADRs in [`docs/adr/`](docs/adr/). The ground rules
  for working with Claude Code are in [ADR-0001](docs/adr/0001-legal-ground-rules.md).
- **Every change goes through a pull request.** No direct commits to `main`.
- **Tests are part of done.** A requirement is not implemented until a test checks it, and the test
  names the requirement ([development](docs/development.md#tests-and-requirements)). Unit test
  coverage is kept at around 80% or higher.
- **Only permissively licensed dependencies** (MIT, BSD, Apache-2.0 and similar).

## Contributing

Crawdad does not accept external pull requests, but forks are welcome. See
[CONTRIBUTING.md](CONTRIBUTING.md).

## License

[MIT](LICENSE) © Artem Bondarenko

Crawdad is an independent project. It is not affiliated with, endorsed by or sponsored by
Anthropic. Claude and Claude Code are trademarks of Anthropic, PBC.
