# ADR-0016: The client renders answers with the parser of `marked` and elements of its own

- **Status:** Accepted, parsing of a growing answer refined by [ADR-0024](0024-answer-order.md)
- **Date:** 2026-12-20
- **Refines:** [ADR-0011](0011-one-markdown-dialect.md)

## Context

[Issue #160](https://github.com/artemdbondarenko/crawdad/issues/160) asks for answers that are read as
formatted text. ADR-0011 fixed one dialect for every agent and left rendering for later.

Facts that shape the answer:

- The text of an answer is untrusted, and the page never builds elements from a string of HTML
  (`UI-11`, `MD-16`).
- The dialect is not plain CommonMark: what it does not hold is shown literally and whole, spaces are
  kept, and nesting is bounded (`MD-4`, `MD-5`, `MD-13`). No parser that was tried does this by its
  options alone.
- A small walk over the tokens of `marked`, with one rule of its own for paragraphs, gave the result of
  the dialect in a trial. `marked` keeps the source text of every token, which is what `MD-4` needs.

## Decision

1. **`marked` only parses.** The client uses its lexer, with the rules the dialect does not hold turned
   off where that is possible. Its renderer, which gives HTML, is not used.

2. **The client decides what is shown.** Code of the client takes from the tokens only the constructs of
   the dialect, checks the address of every link itself (`MD-9`) and builds the elements. A token it does
   not know is shown as its source text.

3. **Parsing is apart from the page.** Text and version go in, a tree of the dialect comes out. This part
   is in `clients/shared`, for every client; building the elements is in `clients/desktop`. Neither knows
   which part of an answer the text is.

4. **`MD-14` is removed from the dialect.** It kept long runs of delimiters as text so that parsing stays
   fast. `marked` reads such runs fast enough, and the rule would need code of its own.

## Consequences

- `marked` is the first runtime dependency of the client: MIT, no dependencies of its own, about 20 KB
  compressed. Its version is pinned.
- A new version of `marked` may read a text differently. The tests take the examples and vectors from the
  specification, so they show it.
- A new construct in `marked` does not reach the page by itself.
- An answer under way is parsed again with every part that arrives. Answers that have not changed are not.
- The adapter `codex` still reads a fence longer than 16 characters as text. It may convert a link to a
  local file inside such a block, which the client shows as code. Safety does not depend on it (`MD-16`).

## Alternatives considered

- **A parser of our own.** Not chosen: the hard parts, emphasis and nested lists, are already written and
  maintained in a library.
- **`micromark` with `mdast-util-from-markdown`.** Not chosen: dozens of small packages, and the spaces
  and limits of the dialect would still be code of our own.
- **`markdown-it`.** Not chosen: its dependency `argparse` is under PSF-2.0, which is not among the
  licenses of the check of [ADR-0005](0005-license-policy.md).
- **`commonmark`.** Not chosen: its rules cannot be turned off, and it is the largest of the four.

## Sources

Checked on 2026-12-20: `marked` 18.4.2, `micromark` 4.0.3, `mdast-util-from-markdown` 2.1.0,
`markdown-it` 15.1.1 and `commonmark` 0.31.2, as published in the npm registry.
