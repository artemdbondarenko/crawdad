# Research: adapters for Codex CLI and for Google's agents (Gemini CLI, Antigravity CLI)

- **Date:** 2026-11-28 (every source was read and saved on this day)
- **Issue:** [#63](https://github.com/artemdbondarenko/crawdad/issues/63)
- **Decision:** [ADR-0008](../adr/0008-codex-cli-adapter.md)

## 0. Why this document exists

Crawdad runs a coding agent installed on the owner's machine through an adapter
([ADR-0007](../adr/0007-agent-adapter-plugins.md)). This document records why the adapter shipped in this
repository drives Codex CLI and not one of Google's agents: the technical facts, the prices, and quotes
from the vendors' terms as of the date above.

It is our reading of public documents, not legal advice. Vendors change their terms: during 2026 Google
closed Gemini CLI to personal accounts, and OpenAI opened its plans to third-party apps. If the terms
change, the decision is revisited, and this document stays as the record of what was known and what we
relied on.

## 1. What Crawdad needs from an agent

Crawdad is a service on the owner's machine with thin clients on the owner's devices
([ADR-0002](../adr/0002-service-and-thin-clients.md)). An adapter:

1. **starts the agent as a child process** — an unmodified CLI that the owner installed;
2. **passes it text and parameters and reads the result** in a machine-readable form: the streamed
   answer, tool events, the end of a turn, errors;
3. **gives the agent access to the working folder** — the agent reads the sources and, with the owner's
   approval, changes them;
4. **passes requests for approval to the owner** (a command, a file change) and returns the owner's
   answer to the agent — it never approves anything by itself;
5. **keeps a session**: continuing a conversation, interrupting a turn;
6. **knows whether the agent executes configuration found in the repository** (hooks, MCP servers,
   rules) — `ADAPTER-9`;
7. **never touches credentials**: the owner signs in through the CLI itself; the API key or the plan is
   between the owner and the vendor;
8. runs on **Linux** (required) and **Windows** (desirable).

The options are compared on three criteria, in this order:

1. **legally allowed** under the vendor's current terms;
2. **the most functionality** out of points 1–8;
3. **the lowest price** for that functionality.

## 2. Codex CLI (OpenAI)

### 2.1. Technical

**License.** Apache-2.0 ([LICENSE](https://github.com/openai/codex/blob/main/LICENSE)), compatible with
[ADR-0005](../adr/0005-license-policy.md). Crawdad does not include the CLI: the owner installs it.

**Installation and platforms.** There are installers for macOS/Linux and for Windows: *"Install the Codex
CLI with the standalone installer for macOS and Linux"*, *"Install the Codex CLI with the standalone
installer for Windows"* ([Codex CLI](https://learn.chatgpt.com/docs/codex/cli.md)).

**Two ways to run it as a child process:**

| | `codex app-server` | `codex exec --json` |
|---|---|---|
| Meant for | *"the interface Codex uses to power rich clients (for example, the Codex VS Code extension)"* | scripts and CI without an interface |
| Transport | stdio, JSON-RPC without the `jsonrpc` field, one JSON message per line: *"`stdio` (`--listen stdio://`, default): newline-delimited JSON (JSONL)"*; WebSocket is *"experimental and unsupported"* | a JSONL stream on stdout |
| Process | long-lived, `initialize` once per connection | one process per task |
| Session | `thread/start`, `thread/resume` (*"reopen an existing thread by id"*), `thread/fork` | `codex exec resume <SESSION_ID>`, `--last` |
| Turn | `turn/start`, `turn/steer`; `turn/interrupt` — *"the turn ends with `status: "interrupted"`"* | one turn per run |
| Streamed answer | `item/started`, `item/agentMessage/delta`, `item/completed`, `turn/completed` | `thread.started`, `turn.started`, `item.*`, `turn.completed`, `turn.failed`, `error` |
| Approvals | server requests to the client: `item/commandExecution/requestApproval`, `item/fileChange/requestApproval`, `item/permissions/requestApproval`; answers `accept`, `acceptForSession`, `decline`, `cancel` | nobody to ask: a policy set in advance |
| Stability | *"Omit `capabilities` (or set `experimentalApi` to `false`) to stay on the stable API surface"* | — |

Sources: [App Server](https://learn.chatgpt.com/docs/app-server.md),
[Non-interactive mode](https://learn.chatgpt.com/docs/non-interactive-mode.md).

**Session parameters** are set with `thread/start`: the working folder, the sandbox, the approval policy,
the model. For example:

```json
{ "method": "thread/start", "id": 10, "params": {
  "cwd": "/Users/me/project",
  "approvalPolicy": "never",
  "sandbox": "workspace-write" } }
```

(the example is from the app-server documentation; Crawdad does not use `never`, see 2.2).

**Access to files** ([Agent approvals & security](https://learn.chatgpt.com/docs/agent-approvals-security.md)):

- sandbox modes: `read-only`, `workspace-write`, `danger-full-access`;
- in `workspace-write`, Codex *"can read files, make edits, and run commands in the working directory
  automatically"* and asks for approval *"to edit files outside the workspace or to run commands that
  require network access"*; network access is off by default;
- inside the working folder, `.git`, `.agents`, `.codex` and `.aws` stay read-only;
- approval policies: `on-request` (the interactive default) and `never` (*"You can disable approval
  prompts with `--ask-for-approval never`"*); `untrusted` has been retired.

**Repository configuration** (`ADAPTER-9`). Codex reads `AGENTS.md`, skills from `.agents/skills` and
hooks from `.codex/hooks.json` — *"Non-managed hooks must be reviewed and trusted before they run"*
([Hooks](https://learn.chatgpt.com/docs/hooks.md)). It is turned off by not trusting the folder:
`trust_level = "untrusted"` — *"This also disables project-local configuration"*
([Agent approvals & security](https://learn.chatgpt.com/docs/agent-approvals-security.md)). The adapter
answers `ADAPTER-9` with yes; whether an untrusted folder changes that is to be checked when the adapter
is built.

**Signing in** ([Authentication](https://learn.chatgpt.com/docs/auth.md)): *"Sign in with ChatGPT for
subscription access"* or *"Sign in with an API key for usage-based access"*. A key is stored with
`printenv OPENAI_API_KEY | codex login --with-api-key`; non-interactive processes can take it from
`CODEX_API_KEY` ([Environment variables](https://learn.chatgpt.com/docs/config-file/environment-variables.md));
`codex login status` shows which method is active.

**Cost.**

With a ChatGPT plan ([Codex pricing](https://learn.chatgpt.com/docs/pricing.md)):

| Plan | Price | Codex CLI |
|---|---|---|
| Free | $0 | no: *"GPT-6 Luna at Standard speed in the desktop app, subject to rollout"* |
| Go | $8/month | no: the same |
| Plus | $20/month | yes: *"Codex on the web, in the CLI, in the IDE extension, and on iOS"* |
| Pro | $100 / $200 / $500 a month | yes |

With an API key, per token; prices per 1M tokens, Standard
([API pricing](https://developers.openai.com/api/docs/pricing.md)):

| Model | Input | Output | Cached input |
|---|---|---|---|
| `gpt-6-luna` | $0.10 | $0.50 | $0.01 |
| `gpt-6.1-terra` | $1.00 | $5.00 | $0.05 |
| `gpt-6.1-sol`, `gpt-6.2-sol` | $2.00 | $10.00 | $0.10 |
| `gpt-6.2-astra` | $8.00 | $40.00 | $0.40 |

An estimate, not measured on Codex: one step of the agent takes some 10 to 20 thousand input tokens,
most of them from the cache, so a demonstration of a dozen turns costs cents on `gpt-6-luna` and about a
dollar on `gpt-6.1-sol`. For occasional use, a key costs less than Plus at $20 a month.

### 2.2. Legal

Which terms apply depends on how Codex is signed in:

- **with an API key**, *"Our Business Terms govern use of ChatGPT Enterprise, our APIs, and our other
  services for businesses and developers"* ([Terms of Use](https://openai.com/policies/row-terms-of-use/)):
  the [Services Agreement](https://openai.com/policies/services-agreement/) (updated 2025-12-01);
- **with a ChatGPT plan**, the [Terms of Use](https://openai.com/policies/row-terms-of-use/) (effective
  2026-01-01; for Europe, [the version of 2026-01-16](https://openai.com/policies/terms-of-use/)): *"These
  Terms of Use apply to your use of ChatGPT, DALL·E, and OpenAI's other services for individuals"*;
- in both cases, the [Usage Policies](https://openai.com/policies/usage-policies/) (effective 2026-11-20)
  and the [brand guidelines](https://openai.com/brand/).

| Quote | Source | Our reading | What it means for Crawdad |
|---|---|---|---|
| *"This includes the right to use OpenAI's API to integrate the Services into Customer Applications and to make Customer Applications available to End Users."* | Services Agreement, 2.2 | integrating OpenAI's services into one's own application is expressly allowed | an adapter that reaches the API through Codex CLI under the owner's key is an allowed way |
| *"Customer will not share Account access credentials or individual login credentials between multiple users."* | Services Agreement, 3.1 | a key belongs to one owner | Crawdad never sees or passes on the key, and a service has one owner (device pairing, [`pairing.md`](../../specs/pairing.md)) |
| *"(f) extract data from the Services other than as permitted through the Services; (g) buy, sell, or transfer API keys from, to, or with a third party; (h) … circumvent any rate limits or restrictions or bypass any protective measures"* | Services Agreement, 3.3 | no extracting data around the API, no passing keys on, no getting around limits and protections | Crawdad uses only the official protocol of the CLI and does not get around its approvals |
| *"OpenAI will not use Customer Content to develop or improve the Services, unless Customer explicitly agrees"* | Services Agreement, 4.2 | data sent with a key is not used for training | the owner's sources that the agent reads do not become training data |
| *"Use API key authentication for programmatic Codex CLI workflows, such as CI/CD jobs. Don't expose Codex execution in untrusted or public environments."* | [Authentication](https://learn.chatgpt.com/docs/auth.md) | OpenAI recommends a key for running Codex from programs; running Codex must not be open to untrusted environments | Crawdad's documentation describes signing in with a key; the service is open only to the owner's paired devices, over TLS ([ADR-0006](../adr/0006-tls-on-private-network-addresses.md)) |
| *"Codex app-server is the interface Codex uses to power rich clients … Use it when you want a deep integration inside your own product"* | [App Server](https://learn.chatgpt.com/docs/app-server.md) | a third-party client on top of the app-server is an intended use | the adapter uses exactly that, and only its stable part |
| *"You may not share your account credentials or make your account available to anyone else"* | Terms of Use | a ChatGPT account belongs to one person | signed in with ChatGPT, the service must not be offered to other people — Crawdad has no other people |
| *"Automatically or programmatically extract data or Output."* | Terms of Use, in the list of what is not allowed | read with the neighbouring points, a ban on scraping the services; in our reading it does not cover the programmatic mode of the CLI that OpenAI documents itself | one of the reasons to describe signing in with a key: the Services Agreement has no such point |
| *"Misrepresent your relationship with OpenAI, imply endorsement, or confuse users about sponsorship."*; *"We do not permit model names in app titles."* | [Brand](https://openai.com/brand/) | — | Codex is named in plain text (*runs Codex CLI*), with no logos and no model names in any name |

**ChatGPT plans in third-party apps.** Since the autumn of 2026, OpenAI lets third-party apps spend a
user's plan ("Sign in with ChatGPT"): *"These docs explain ChatGPT plan usage for open-source and locally
hosted apps"* ([Sign in with ChatGPT](https://learn.chatgpt.com/docs/sign-in-with-chatgpt)). It is meant
for apps that call the models themselves, that is, with an agent loop of their own. Crawdad does not
write its own agent ([ADR-0001](../adr/0001-legal-ground-rules.md), rule 5, for the same reasons), so it
does not use this; Codex CLI signs in to ChatGPT by itself.

## 3. Google's agents

### 3.0. What happened to Gemini CLI

On May 19, 2026, Google announced the move to Antigravity CLI
([Google Developers Blog](https://developers.googleblog.com/an-important-update-transitioning-gemini-cli-to-antigravity-cli/)):

- *"On June 18, 2026, Gemini CLI and Gemini Code Assist IDE extensions will stop serving requests for
  Google AI Pro and Ultra, as well as those using it free of charge using Gemini Code Assist for
  individuals."*
- *"Gemini CLI will remain accessible via paid Gemini and Gemini Enterprise Agent Platform API keys"*;
  organisations with Code Assist Standard and Enterprise keep their access.
- *"we're unifying our efforts into Google Antigravity"*; Antigravity CLI keeps *"Agent Skills, Hooks,
  Subagents, and Extensions (now as Antigravity plugins)"*.

### 3.1. Gemini CLI

**Technical.** Apache-2.0 ([LICENSE](https://github.com/google-gemini/gemini-cli/blob/main/LICENSE)).
Headless: `gemini -p … --output-format stream-json`, with the events `init`, `message`, `tool_use`,
`tool_result`, `error`, `result` ([Headless](https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/headless.md)).
ACP mode: `gemini --acp`, JSON-RPC over stdio, with the methods `newSession`, `loadSession`, `prompt`,
`cancel`, `setSessionMode`; approvals reach the client as `session/request_permission`
([ACP mode](https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/acp-mode.md)). Sandbox and
trusted folders: [Sandbox](https://geminicli.com/docs/cli/sandbox/),
[Trusted folders](https://geminicli.com/docs/cli/trusted-folders/). Through ACP it covers points 1–6.

**Signing in and cost.** There is no free personal sign-in any more (3.0). What is left is a paid Gemini
API key, priced as Antigravity with a key (3.2).

**Legal.** [Terms of Service and Privacy Notice](https://geminicli.com/docs/resources/tos-privacy/):
reaching the services behind Gemini CLI through third-party software — *"(for example, using OpenClaw
with Gemini CLI OAuth) is a violation of applicable terms and policies"*; a Gemini API key falls under the
Gemini API terms (3.3). Running Gemini CLI itself from another program with a key is not expressly
forbidden.

### 3.2. Antigravity CLI (`agy`)

**Technical** ([Headless mode](https://antigravity.google/docs/cli/headless/),
[ACP](https://antigravity.google/docs/cli/acp/), [Install](https://antigravity.google/docs/install/)):

- no license is stated; the installer downloads a ready binary to `~/.local/bin/agy`; the CLI updates
  itself in the background; Linux, macOS and Windows;
- headless: `agy -p`, `--output-format text|json|stream-json`, and `--input-format stream-json` for
  several turns in one process; the events `init`, `step_update` (with `text_delta`), `result`;
- session: `--conversation <id>`, `--continue`;
- the working folder is the current one (`cwd` in the `init` event); `--sandbox` — *"Run with terminal
  sandbox restrictions enabled"*;
- approvals in headless mode: *"There is no interactive prompt in headless mode, so tools that would
  normally ask for confirmation are handled by policy"*; in advance with `permissions.allow` rules;
  everything at once with `--dangerously-skip-permissions`;
- ACP: *"Your editor launches agy acp as a subprocess and talks to it with JSON-RPC over stdin and
  stdout"* — approvals go over ACP;
- signing in: a personal Google account, a business account, ADC, or a Gemini API key
  (`"modelProvider": "gemini"` and `GEMINI_API_KEY`).

**Probe on 2026-11-28** (`agy` 1.5.19, a free Google AI Studio key in a project without billing; a
separate `HOME`, an empty folder, toy prompts):

| Run | Result |
|---|---|
| no `--model` | the default model is a paid one: `Error 429 … free_tier_requests, limit: 0, model: gemini-3.1-pro` |
| "Gemini 4 Carbon (Low)" | `429 … limit: 0` — a paid model |
| "Gemini 4 Hydrogen (Medium)", one turn | `SUCCESS`, 10.7 s |
| "Gemini 3.8 Flash (Medium)", one turn | `SUCCESS`, 116 s |
| Flash, streamed | did not finish within the probe's 2-minute limit |
| Flash, two turns in one process | first `SUCCESS`; second `Error 503 … This model is currently experiencing high demand`, with exit code 0 |

Every request of the agent takes about 10 thousand input tokens (the system prompt and 60 tools), so the
free limits are spent by the agent's steps. Google does not publish the numbers of the free limits.

**Cost.**

- a personal account, free: *"A meaningful quota, refreshed weekly"*, *"Access to Gemini 4 Hydrogen (and
  Gemini 3.8 Flash until November 30, 2026)"* ([Plans](https://antigravity.google/docs/plans/)); paid
  plans are AI Pro and Ultra;
- a Gemini API key on the free tier: Hydrogen and Flash are *"Free of charge"*, paid models are not
  available;
- a paid Gemini API key, per 1M tokens ([Pricing](https://aistudio.google.com/docs/pricing)): Gemini 4
  Hydrogen $1.50 input, $7.50 output; Gemini 3.8 Flash $0.75 / $3.75 until 2026-12-31, $1.50 / $7.50 from
  2027-01-01.

### 3.3. Legal (Google)

Documents: [Antigravity Terms](https://antigravity.google/terms), [Antigravity FAQ](https://antigravity.google/docs/faq/),
[Gemini API Additional Terms](https://aistudio.google.com/docs/terms) (effective 2026-03-23),
[Gemini CLI Terms](https://geminicli.com/docs/resources/tos-privacy/),
[Google Terms of Service](https://policies.google.com/terms) (effective 2026-07-30),
[Generative AI Prohibited Use Policy](https://policies.google.com/terms/generative-ai/use-policy).

| Quote | Source | Our reading | What it means for Crawdad |
|---|---|---|---|
| *"Using third party software, tools, or services to access the Service (e.g. using OpenClaw with Antigravity OAuth) is a breach of this Agreement. Such actions may be grounds for suspension or termination of your Antigravity and/or Gemini CLI accounts."* | Antigravity Terms, section 6 | reaching the service through third-party software is not allowed; the example is another program holding an Antigravity token | Crawdad takes no tokens, but see the next row |
| *"This includes, but is not limited to, using the Service in connection with products not provided by us."* | Antigravity Terms, section 6 | a broad wording: any use together with products not provided by Google | Crawdad is such a product |
| *"Antigravity CLI headless mode (agy -p) is intended for direct scripting and CI workflows. Wrapping agy inside third-party coding agents or applications, or automating account rotation, is not supported under consumer plans."* | Antigravity FAQ | wrapping `agy` in a third-party application on a personal plan is not supported | an adapter for `agy` under a personal account goes against Google's stated position and risks the account |
| *"To use a third-party coding agent with Gemini, we recommend using a Gemini Enterprise or Google AI Studio API key."* | Antigravity FAQ | two readings: (a) with a key, wrapping `agy` is fine; (b) a key is for third-party agents that call the Gemini API themselves, and wrapping `agy` is not supported at all | the pages do not settle it; reading (b) cannot be ruled out |
| *"Use of Google AI Studio and Gemini API is for developers building with Google AI models for professional or business purposes, not for consumer use."* | Gemini API Terms | a key is for developers and professional work | a developer working on their own code fits |
| *"You must be 18 years of age or older to use the APIs."* | Gemini API Terms | — | — |
| *"human reviewers may read, annotate, and process your API input and output"*; *"Do not submit sensitive, confidential, or personal information to the Unpaid Services."* | Gemini API Terms, unpaid services | free requests are read by people and used to improve products | private code must not be sent with a free key |
| *"If you're in the European Economic Area, Switzerland, or the United Kingdom, the terms under "How Google uses Your Data" in "Paid Services" apply to all Services, including Google AI Studio and unpaid quota in the Gemini API"* | Gemini API Terms | in the EEA, Switzerland and the UK, free data is handled as paid data | the restriction above is softer there |
| *"You may use only Paid Services when making API Clients available to users in the European Economic Area, Switzerland, or the United Kingdom."* | Gemini API Terms | whoever offers an application running on their key to other people in those countries must pay | Crawdad offers no key and no application on a key to others: every owner brings their own; still, the wording is broad |
| *"You will not automatically bypass any requests for human confirmation."* | Gemini API Terms, agentic services | — | `--dangerously-skip-permissions` is out; headless `agy` cannot ask the owner, so only ACP would do |
| *"We use Interactions to evaluate, develop, and improve Google and Alphabet research, products, services and machine learning technologies … Google employees and contractors may access, view, review and use Interactions"* | Antigravity Terms | `agy` collects interaction data whatever the way of signing in | it matters for private code |
| *"(for example, using OpenClaw with Gemini CLI OAuth) is a violation of applicable terms and policies"* | Gemini CLI Terms | as with Antigravity: about tokens in other programs | it does not forbid running Gemini CLI itself with a key |

In practice, since February 2026 Google has suspended accounts for using Antigravity and Gemini CLI
tokens in third-party tools (for example,
[openclaw/openclaw#14203](https://github.com/openclaw/openclaw/issues/14203)).

## 4. Summary

| Option | Legal | Functionality (points 1–8) | Price | Limits |
|---|---|---|---|---|
| **Codex CLI, `app-server`, API key** | ✅ Services Agreement 2.2 allows integration; OpenAI recommends a key for programmatic use | ✅ every point: sessions, streaming, approvals to the client, interruption, sandbox, Linux and Windows | per token: from $0.10 / $0.50 per 1M (`gpt-6-luna`) | needs a paid OpenAI key; Codex executes repository configuration |
| Codex CLI, `app-server`, ChatGPT plan | ⚠️ nothing forbids it expressly; Terms of Use for individuals, with the point on *"programmatically extract … Output"* | ✅ as above | from $20/month (Plus); no CLI on Free and Go | the plan's 5-hour and weekly limits |
| Codex CLI, `exec --json` | ✅ as with a key | ⚠️ no approvals during a turn; a process per task | as with a key | — |
| Antigravity CLI, personal account | ❌ *"not supported under consumer plans"*; suspended accounts | ⚠️ headless cannot ask the owner; ACP can | free (weekly quota) | risk of losing the Google account |
| Antigravity CLI, free key | ⚠️ reading (b) of the FAQ cannot be ruled out; free data read by people (outside the EEA); interaction data collected | ⚠️ as above; Flash unstable, the default model is paid | free, limits not published | no private code (outside the EEA) |
| Antigravity CLI, paid key | ⚠️ reading (b) of the FAQ cannot be ruled out; interaction data collected | ⚠️ ACP can ask the owner | $1.50 / $7.50 per 1M (Hydrogen) | — |
| Gemini CLI, paid key | ✅ nothing forbids it expressly; Apache-2.0 | ✅ through ACP | as Antigravity with a key | Google has moved its work to Antigravity |
| Own agent loop on "Sign in with ChatGPT" | ✅ provided for open-source apps | — | a ChatGPT plan | against the rule that Crawdad does not write its own agent |

## 5. Decision

The adapter of this repository drives **Codex CLI through `codex app-server`**, and the documentation
describes signing in **with an API key**. On the three criteria:

1. **Legal.** It is the only option where the vendor's terms expressly allow integration (Services
   Agreement, 2.2) and the documentation itself recommends this way of signing in for running the CLI
   from programs. Google does not support wrapping `agy` on a personal plan and does not say whether it
   may be wrapped with a key; Gemini CLI with a paid key is not forbidden, but Google no longer develops
   it.
2. **Functionality.** The app-server covers every point of section 1: approvals come to the client as
   requests and can be passed on to the owner, and there are interruption, resumed sessions and a sandbox.
   It runs on Linux and Windows.
3. **Price.** For occasional use a key costs less than any plan: from $0.10 / $0.50 per 1M tokens, with no
   monthly fee. Only Google has a free option, and only with the limits in the table above.

Codex can also run under a ChatGPT plan: the adapter does not care how Codex is signed in, that is up to
Codex CLI. But the documentation describes and recommends a key, because it is the clearer way legally
(criterion 1).

Google's agents are not supported until Google says plainly that its CLI may be run from another
application. Then Antigravity CLI over ACP is the option to come back to.

The decision itself is [ADR-0008](../adr/0008-codex-cli-adapter.md).

## 6. Sources

Every page was read and saved on 2026-11-28. The vendors' texts are quoted here rather than reproduced in
full; the author keeps local copies made on that day. Each link is followed by a copy in the Internet
Archive's Wayback Machine, made on 2026-11-28 or, for most of Google's pages, on 2026-11-30; the
date is in its address. The Help Center article of OpenAI could not be archived.

OpenAI:
[App Server](https://learn.chatgpt.com/docs/app-server.md) ([archived](https://web.archive.org/web/20261128152504/https://learn.chatgpt.com/docs/app-server.md)) ·
[Non-interactive mode](https://learn.chatgpt.com/docs/non-interactive-mode.md) ([archived](https://web.archive.org/web/20261128152614/https://learn.chatgpt.com/docs/non-interactive-mode.md)) ·
[Authentication](https://learn.chatgpt.com/docs/auth.md) ([archived](https://web.archive.org/web/20261128152704/https://learn.chatgpt.com/docs/auth.md)) ·
[Agent approvals & security](https://learn.chatgpt.com/docs/agent-approvals-security.md) ([archived](https://web.archive.org/web/20261128153213/https://learn.chatgpt.com/docs/agent-approvals-security.md)) ·
[Hooks](https://learn.chatgpt.com/docs/hooks.md) ([archived](https://web.archive.org/web/20261128153013/https://learn.chatgpt.com/docs/hooks.md)) ·
[Skills](https://learn.chatgpt.com/docs/build-skills.md) ([archived](https://web.archive.org/web/20261128152902/https://learn.chatgpt.com/docs/build-skills.md)) ·
[Environment variables](https://learn.chatgpt.com/docs/config-file/environment-variables.md) ([archived](https://web.archive.org/web/20261128153702/https://learn.chatgpt.com/docs/config-file/environment-variables.md)) ·
[Codex CLI](https://learn.chatgpt.com/docs/codex/cli.md) ([archived](https://web.archive.org/web/20261128153335/https://learn.chatgpt.com/docs/codex/cli.md)) ·
[Codex pricing](https://learn.chatgpt.com/docs/pricing.md) ([archived](https://web.archive.org/web/20261128152754/https://learn.chatgpt.com/docs/pricing.md)) ·
[API pricing](https://developers.openai.com/api/docs/pricing.md) ([archived](https://web.archive.org/web/20261128153931/https://developers.openai.com/api/docs/pricing.md)) ·
[Sign in with ChatGPT](https://learn.chatgpt.com/docs/sign-in-with-chatgpt) ([archived](https://web.archive.org/web/20261128154044/https://learn.chatgpt.com/docs/sign-in-with-chatgpt)) ·
[Using your ChatGPT plan in other apps](https://help.openai.com/en/articles/20001542-using-your-chatgpt-plan-in-other-apps-and-sites) ·
[Services Agreement](https://openai.com/policies/services-agreement/) ([archived](https://web.archive.org/web/20261128120122/https://openai.com/policies/services-agreement/)) ·
[Terms of Use](https://openai.com/policies/row-terms-of-use/) ([archived](https://web.archive.org/web/20261128154507/https://openai.com/policies/row-terms-of-use/)) ·
[Terms of Use (Europe)](https://openai.com/policies/terms-of-use/) ([archived](https://web.archive.org/web/20261128035524/https://openai.com/policies/terms-of-use/)) ·
[Usage Policies](https://openai.com/policies/usage-policies/) ([archived](https://web.archive.org/web/20261128154611/https://openai.com/policies/usage-policies/)) ·
[Brand](https://openai.com/brand/) ([archived](https://web.archive.org/web/20261128154751/https://openai.com/brand/)) ·
[Codex LICENSE](https://github.com/openai/codex/blob/main/LICENSE) ([archived](https://web.archive.org/web/20261128084636/https://github.com/openai/codex/blob/main/LICENSE))

Google:
[Transitioning Gemini CLI to Antigravity CLI](https://developers.googleblog.com/an-important-update-transitioning-gemini-cli-to-antigravity-cli/) ([archived](https://web.archive.org/web/20261128154905/https://developers.googleblog.com/an-important-update-transitioning-gemini-cli-to-antigravity-cli/)) ·
[Antigravity Terms](https://antigravity.google/terms) ([archived](https://web.archive.org/web/20261130074056/https://antigravity.google/terms)) ·
[Antigravity FAQ](https://antigravity.google/docs/faq/) ([archived](https://web.archive.org/web/20261128155017/https://antigravity.google/docs/faq/)) ·
[Antigravity Plans](https://antigravity.google/docs/plans/) ([archived](https://web.archive.org/web/20261130151429/https://antigravity.google/docs/plans/)) ·
[Antigravity Install](https://antigravity.google/docs/install/) ([archived](https://web.archive.org/web/20261130151508/https://antigravity.google/docs/install/)) ·
[Antigravity CLI headless](https://antigravity.google/docs/cli/headless/) ([archived](https://web.archive.org/web/20261130151548/https://antigravity.google/docs/cli/headless/)) ·
[Antigravity CLI ACP](https://antigravity.google/docs/cli/acp/) ([archived](https://web.archive.org/web/20261130151626/https://antigravity.google/docs/cli/acp/)) ·
[Gemini API Additional Terms](https://aistudio.google.com/docs/terms) ([archived](https://web.archive.org/web/20261130151917/https://aistudio.google.com/docs/terms)) ·
[Gemini API pricing](https://aistudio.google.com/docs/pricing) ([archived](https://web.archive.org/web/20261130112717/https://aistudio.google.com/docs/pricing)) ·
[Gemini API rate limits](https://aistudio.google.com/docs/rate-limits) ([archived](https://web.archive.org/web/20261130152011/https://aistudio.google.com/docs/rate-limits)) ·
[Gemini API available regions](https://aistudio.google.com/docs/available-regions) ([archived](https://web.archive.org/web/20261130152038/https://aistudio.google.com/docs/available-regions)) ·
[Gemini CLI Terms](https://geminicli.com/docs/resources/tos-privacy/) ([archived](https://web.archive.org/web/20261130152319/https://geminicli.com/docs/resources/tos-privacy/)) ·
[Gemini CLI authentication](https://geminicli.com/docs/get-started/authentication/) ([archived](https://web.archive.org/web/20261130152534/https://geminicli.com/docs/get-started/authentication/)) ·
[Gemini CLI headless](https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/headless.md) ([archived](https://web.archive.org/web/20261130152416/https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/headless.md)) ·
[Gemini CLI ACP](https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/acp-mode.md) ([archived](https://web.archive.org/web/20261130152455/https://github.com/google-gemini/gemini-cli/blob/main/docs/cli/acp-mode.md)) ·
[Gemini CLI sandbox](https://geminicli.com/docs/cli/sandbox/) ([archived](https://web.archive.org/web/20261130152626/https://geminicli.com/docs/cli/sandbox/)) ·
[Gemini CLI trusted folders](https://geminicli.com/docs/cli/trusted-folders/) ([archived](https://web.archive.org/web/20261130152750/https://geminicli.com/docs/cli/trusted-folders/)) ·
[Gemini CLI LICENSE](https://github.com/google-gemini/gemini-cli/blob/main/LICENSE) ([archived](https://web.archive.org/web/20261130152827/https://github.com/google-gemini/gemini-cli/blob/main/LICENSE)) ·
[Google Terms of Service](https://policies.google.com/terms) ([archived](https://web.archive.org/web/20261130132636/https://policies.google.com/terms)) ·
[Generative AI Prohibited Use Policy](https://policies.google.com/terms/generative-ai/use-policy) ([archived](https://web.archive.org/web/20261130152905/https://policies.google.com/terms/generative-ai/use-policy))
