# ADR-0024: Keep the parts of an answer in the order they first appear

- **Status:** Accepted
- **Date:** 2026-12-28
- **Refines:** decision 4 of [ADR-0012](0012-session-registry.md) and the parsing of a growing answer
  in [ADR-0016](0016-markdown-rendering.md)

## Context

[Issue #171](https://github.com/artemdbondarenko/crawdad/issues/171) asks to distinguish what an agent
said before a command from what it said afterwards. The stream carries that order. Both the client
and the saved timeline lose it when they collect all the text in one place.

## Decision

1. An answer is one ordered sequence. Consecutive text deltas form a segment. A new tool call,
   approval request or mode change separates segments. Later states replace the same item in place.
   Use this order for live history, completed answers and recovery from the draft.
2. Reuse the timeline's agent entries with the same message id. A page break can split a segment.
   It never separates segments by itself. Equal text can occur more than once in one answer.
3. The client decides which segments are intermediate from their position. When the answer ends,
   the last non-blank segment reads as the result even if a tool ran after it.
4. Parse Markdown separately for each segment. Keep the size limit on the sum of the text so that
   splitting an answer cannot increase the amount the client parses.

## Consequences

No adapter has to classify its text. An introduction followed by a conclusion without an intervening
event remains one segment. Older clients can read the entries but still group the text together.
The client shows existing chats in their recorded order. It cannot recover the original interleaving.

## Alternatives considered

Keeping the order only on the page loses it at the next connection. Using a provider's phase marker
would require a fallback for providers that omit it and would still leave the storage problem.
