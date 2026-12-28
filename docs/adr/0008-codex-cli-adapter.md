# ADR-0008: The repository ships an adapter for Codex CLI

- **Status:** Accepted; decision 3 refined by [ADR-0012](0012-session-registry.md), see `CODEX-4`;
  decision 5 refined by [ADR-0023](0023-codex-approval-modes.md)
- **Date:** 2026-11-28
- **Refines:** decision 7 of [ADR-0007](0007-agent-adapter-plugins.md)

## Context

The only adapter this repository ships is the fake agent (`fake`, `FAKE-*`). It is what the tests and
the walking skeleton run on, and it stays. With it alone, a fresh clone of Crawdad cannot do real
work, and nothing in the repository shows the adapter interface of
[ADR-0007](0007-agent-adapter-plugins.md) driving a real agent.

[Issue #63](https://github.com/artemdbondarenko/crawdad/issues/63) looked at two agents that are
installed and signed in by their user, as Claude Code is in [ADR-0001](0001-legal-ground-rules.md):

- **Codex CLI** (OpenAI, Apache-2.0). Its `codex app-server` is the documented interface behind rich
  clients such as its own VS Code extension: JSON-RPC over standard input and output, with threads,
  turns, streamed message deltas, requests for approval and interruption.
- **Gemini CLI and Antigravity CLI** (Google). Since June 18, 2026, Gemini CLI no longer serves
  personal accounts on the free tier or on Google AI Pro and Ultra; Antigravity CLI replaces it.
  Google's FAQ says that wrapping Antigravity CLI inside third-party applications is not supported
  under consumer plans, and its terms treat third-party software that accesses the service as a
  breach. Whether running it with an API key inside another application is allowed is not stated.

ADR-0001 and [ADR-0003](0003-api-key-adapters.md) are the rules for working with Claude Code. An
adapter for another agent needs rules of its own.

The facts, the prices and the quotes from the vendors' terms behind this decision are in
[Research: adapters for Codex CLI and for Google's agents](../research/codex-and-gemini-adapters.md).

## Decision

1. **An adapter for Codex CLI, named `codex`.** The repository gets a module that builds a jar of
   the adapter `codex`, as any adapter of [ADR-0007](0007-agent-adapter-plugins.md): the owner puts
   it into the folder of adapters and chooses it with `--agent codex`. It is not built into the
   service, and there is still no default adapter (decisions 4 and 5 of ADR-0007).

2. **Codex CLI is installed and signed in by the user.** The adapter runs an unmodified Codex CLI
   that the owner installed from OpenAI. Crawdad does not bundle, redistribute or modify it. The
   owner signs in through Codex CLI itself; Crawdad never collects, stores or passes on OpenAI
   credentials. The documentation describes signing in with the owner's own OpenAI API key: OpenAI
   recommends it for running Codex CLI from programs, and with a key OpenAI's Services Agreement
   applies, which expressly allows integrating OpenAI's services into an application.

3. **Only the documented app-server protocol.** The adapter starts `codex app-server` over standard
   input and output and uses only its stable methods, not the ones behind its experimental
   capability. It does not read or write Codex's own files, sessions or credentials.

4. **The owner approves, never the adapter.** The adapter never turns approvals off. Until the adapter
   interface can carry a request for approval to a client, the adapter declines every request for
   approval that Codex sends, so Codex cannot run a command or change a file that the owner has not
   allowed.

5. **It executes repository configuration.** Codex reads instructions, skills and hooks from the
   repository it works in, so the adapter answers `ADAPTER-9` with yes, and the repository trust of
   [ADR-0002](0002-service-and-thin-clients.md), decision 5, applies to it.

6. **Names and brands.** Codex and OpenAI are mentioned only in plain text: Crawdad *runs Codex
   CLI*. No OpenAI logos, no model names in the names of the project, the adapter or its jar, and
   nothing that suggests OpenAI built, endorses or is partnered with Crawdad.

7. **No adapter for Gemini CLI or Antigravity CLI for now.** Revisit when Google states that running
   its CLI inside another application is allowed.

## Consequences

- Crawdad can run a real agent out of this repository. The owner needs Codex CLI and an OpenAI API
  key, and pays OpenAI per token; Crawdad takes on no obligations to OpenAI beyond those each owner
  already has.
- The first version of the adapter needs two things every adapter gets from the adapter interface:
  the folder the agent works in, and a way to refuse to start with a line of its own ([Agent adapters](../specs/agent-adapters.md), `ADAPTER-12`, `ADAPTER-13`). Beyond that it
  has a session, a text and a streamed answer. Requests for approval, tool events and interruption
  are added to the interface later, for every adapter at once, and shaped so that agents with
  different mechanisms fit them.
- Until then, Codex can answer and read, but anything that needs an approval is declined.
- The README describes the agent the adapter of this repository runs, how to install it and how to
  sign in.
- A change in OpenAI's terms is answered by changing the adapter, as ADR-0001 says for Anthropic.

## Alternatives considered

- **`codex exec --json`, one process per message.** Not chosen: it has no way to ask the owner for
  an approval while it runs, and Codex's documentation points clients to the app-server.
- **An adapter for Antigravity CLI with an API key.** Not chosen for now: see decision 7.
- **An adapter for Gemini CLI with an API key.** Not chosen: Google has moved its work to Antigravity
  CLI, and Gemini CLI no longer serves personal accounts.
- **One adapter for any agent that speaks the Agent Client Protocol.** Not chosen for now: Codex CLI
  does not speak it natively, and no agent the repository drives today needs it.
- **Calling OpenAI's models directly with "Sign in with ChatGPT".** Rejected: Crawdad would need an
  agent loop of its own, which it does not write ([ADR-0001](0001-legal-ground-rules.md), rule 5,
  for the same reason).
- **Building the adapter into the service.** Not chosen: the fake agent is the only built-in adapter
  (decision 5 of ADR-0007), and a jar shows the plugin mechanism working with a real agent.

## Sources

Checked on 2026-11-28; each link is followed by a copy in the Internet Archive's Wayback Machine:

- [Codex App Server](https://learn.chatgpt.com/docs/app-server.md) ([archived](https://web.archive.org/web/20261128152504/https://learn.chatgpt.com/docs/app-server.md)): the interface behind rich
  clients, JSON-RPC over stdio, threads, turns, approvals, stable and experimental surface.
- [Codex non-interactive mode](https://learn.chatgpt.com/docs/non-interactive-mode.md) ([archived](https://web.archive.org/web/20261128152614/https://learn.chatgpt.com/docs/non-interactive-mode.md)).
- [Codex authentication](https://learn.chatgpt.com/docs/auth.md) ([archived](https://web.archive.org/web/20261128152704/https://learn.chatgpt.com/docs/auth.md)): *"Use API key authentication for
  programmatic Codex CLI workflows"*.
- [OpenAI Services Agreement](https://openai.com/policies/services-agreement/) ([archived](https://web.archive.org/web/20261128120122/https://openai.com/policies/services-agreement/)), sections 2.2, 3.1,
  3.3 and 4.2.
- [Codex license](https://github.com/openai/codex/blob/main/LICENSE) ([archived](https://web.archive.org/web/20261128084636/https://github.com/openai/codex/blob/main/LICENSE)): Apache-2.0.
- [OpenAI brand guidelines](https://openai.com/brand/) ([archived](https://web.archive.org/web/20261128154751/https://openai.com/brand/)).
- [Transitioning Gemini CLI to Antigravity CLI](https://developers.googleblog.com/an-important-update-transitioning-gemini-cli-to-antigravity-cli/) ([archived](https://web.archive.org/web/20261128154905/https://developers.googleblog.com/an-important-update-transitioning-gemini-cli-to-antigravity-cli/)).
- [Antigravity FAQ](https://antigravity.google/docs/faq/) ([archived](https://web.archive.org/web/20261128155017/https://antigravity.google/docs/faq/)) and
  [Antigravity terms](https://antigravity.google/terms) ([archived](https://web.archive.org/web/20261130074056/https://antigravity.google/terms)), section 6.
