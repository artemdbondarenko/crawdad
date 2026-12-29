# ADR-0011: Every agent answers in one Markdown dialect, pinned by the version of the adapter contract

- **Status:** Accepted; rendering is decided in [ADR-0016](0016-markdown-rendering.md), decision 3 refined by
  [ADR-0026](0026-pictures-of-the-agent.md)
- **Date:** 2026-12-11
- **Refines:** decision 4 of [ADR-0010](0010-client-ui-widgets-layouts-styles.md), decision 3 of
  [ADR-0007](0007-agent-adapter-plugins.md)

## Context

Agents answer in Markdown, each in its own way. Codex CLI points at a file with a link to a local
path, `[calc.py](/home/owner/src/calc.py:2)`, uses GFM tables and headings; other agents may send
raw HTML, LaTeX or forms of their own. A style of the client applies alike to the answers of every
agent only if they all arrive in one known set of rules (`STYLE-6`,
[ADR-0010](0010-client-ui-widgets-layouts-styles.md) decision 4), and
[issue #85](https://github.com/artemdbondarenko/crawdad/issues/85) defines that set and the duty of
an adapter towards it.

Facts that shape the answer:

- The text of an answer is written by a model that reads files, pages and command output chosen by
  others. Whoever controls what the agent reads controls the text, and an adapter passes it on.
- Adapters are plugins, updated apart from the service and the client
  ([ADR-0007](0007-agent-adapter-plugins.md)). The page always comes from the same service as the
  adapter (`HTTP-4`), so only an adapter and the client can disagree on a version.
- An adapter declares one version in its manifest, `Crawdad-Adapter-API-Version`; today it is the
  version of the adapter interface, and the service requires it to equal its own.
- Rules for adapters change for reasons other than the dialect too. An adapter author should follow
  one number, not a version for every part of the contract.
- The client does not render Markdown yet; answers are shown as text (`UI-11`). Rendering is not
  planned now.

## Decision

1. **One dialect for the answers of every agent.** The dialect is a subset of CommonMark 0.31.2,
   specified in [The Markdown of answers](../../specs/markdown.md) by reference to CommonMark and to
   GFM, with its own deltas. Whatever the dialect does not hold is shown as text, literally and
   whole.

2. **Every adapter returns the text of answers in that dialect.** An adapter converts the forms only
   its agent uses into forms of the dialect, so that they keep their meaning when shown; the forms
   each adapter converts are written in the specification of that adapter. The rules every adapter
   follows are in [The answer](../../specs/agent-adapters.md#the-answer).

3. **Safety is held by the client, on any input.** Which constructs are recognised, which addresses
   become links, and that raw HTML and images stay text are rules the client enforces on every text,
   from any adapter, under any version. The duty of an adapter is the look of the answer, never its
   safety: a client never relies on an adapter having converted anything. These rules are the same in
   every version of the dialect, and loosening one needs a new security review.

4. **One version of the adapter contract.** The adapter contract is the adapter interface
   (`adapter-api`), the rules an adapter follows (`ADAPTER-*` and the `MSG-*` it touches) and exactly
   one version of the dialect, and anything of the contract that later needs a version is added to it.
   Its version is `MAJOR.MINOR`, declared in the existing manifest attribute
   `Crawdad-Adapter-API-Version`; an adapter declares no other version. A minor version only adds; a
   major version means that adapters built for an older one are no longer correct. The table of
   versions in [Agent adapters](../../specs/agent-adapters.md#contract-versions) says what each
   version contains.

5. **The service tells the client the dialect of the conversation.** The service derives the version
   of the dialect from the contract version the adapter declares and sends it when a connection opens, in
   `service.ready` since [ADR-0012](0012-session-registry.md).
   The client renders an answer exactly by that version, shows constructs of later versions as text,
   and shows the whole answer as text when it does not know the version. The version never comes from
   the text of an answer and does not change within a session.

## Consequences

- An adapter author reads one specification for the format of the answer and one subsection for
  their duties; the guide [Writing an agent adapter](../adapters.md) points to both.
- An adapter that converts nothing is still safe; its answers are only harder to read.
- A new construct, such as links to files that open, is a new minor version of the dialect; which
  part of the contract version it raises is decided with the change. An old adapter keeps the
  dialect of its own version, so a new client never reads its text by rules the adapter did not
  check; a new adapter with an old client shows the new form as text.
- The value of `Crawdad-Adapter-API-Version` changes from a whole number to `MAJOR.MINOR`, and the
  service accepts a range of versions instead of one. The code follows the specification in issues
  of its own.
- Rendering Markdown on the page is not part of this decision; when it comes, it is designed under
  the rules of the dialect, including its limits on nesting and length.

## Alternatives considered

- **The client knows the dialect of every agent.** Rejected: the client would grow with every agent,
  and a style could not rely on one set of elements.
- **No conversion, the client recognises a subset only.** Rejected: the forms of an agent that the
  subset does not hold, such as Codex's links to local files, would stay hard to read for good.
- **A version of the dialect declared by the adapter, apart from the interface.** Rejected: the rules
  for adapters change for other reasons too, and an adapter author would track several versions.
- **Rendering by a library into HTML with a sanitizer.** Rejected by the issue itself: the page never
  builds markup from an HTML string (`UI-11`).
