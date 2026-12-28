# ADR-0025: The service gives pictures to the adapter without asking first

- **Status:** Accepted
- **Date:** 2026-12-28
- **Refines:** decision 4 of [ADR-0022](0022-pictures-in-the-chat.md)

## Context

[Issue #307](https://github.com/artemdbondarenko/crawdad/issues/307): Codex sees the pictures of the owner. By
[ADR-0022](0022-pictures-in-the-chat.md) the service asks the adapter before each turn whether the agent accepts
pictures, and "no" is the default.

- Whether pictures are supported depends on the model of the chat. Codex CLI `0.180.0` tells it in its list of models,
  which took 1.5 seconds to come.
- Nearly every model supports pictures: all 13 models Codex offered when this was checked do.
- The answer does not change what the service does next, apart from a line for the agent and a mark for the owner.

## Decision

1. **The service always gives the pictures to the adapter, as one more step before the text.** It does not ask what the
   adapter or its model supports.
2. **The result says what became of them:** taken, or not supported. When they are not supported, the text goes out with
   a line about them and the owner sees that the agent has not seen them, as before.
3. **An adapter that supports pictures takes them unless it knows that the model does not.** It keeps only the models
   without support, and nothing waits to find them out.
4. An adapter that knows nothing of pictures needs no change: they are not supported by default.

## Consequences

- No chat opens later because of pictures, and no text waits.
- When a model does not support pictures and the adapter does not know it yet, the pictures go out and the chat does not
  say that the agent has not seen them.
- The adapter holds the pictures in memory between two calls. The service drops them when the text is not sent.
- `takesPictures` and `OwnerMessage` are gone from the interface of an adapter.

## Alternatives considered

- **Send pictures only when the model is known to support them.** The first chat would open about 1.5 seconds later, and
  a model missing from the list would get no pictures.
- **Send pictures to any model and say nothing.** The least code, but the owner would not learn that the agent has not
  seen a picture.
