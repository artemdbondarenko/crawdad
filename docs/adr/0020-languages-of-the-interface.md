# ADR-0020: The interface speaks the language of the browser, from translations that are data

- **Status:** Accepted
- **Date:** 2026-12-23

## Context

[Issue #240](https://github.com/artemdbondarenko/crawdad/issues/240): every text of the client is written in
English in its code. The owner wants the interface in their language, first in Russian. Choosing the language in
the interface is a feature of its own ([#248](https://github.com/artemdbondarenko/crawdad/issues/248)).

Facts that shape the answer:

- The page acts with the rights of the owner: it answers requests, trusts folders and changes modes. The main
  process of the desktop app has the rights of the owner's OS user. Whatever is built into them runs with these
  rights.
- The owner decides by texts, such as the warning before a free mode. A weaker translation is a weaker warning.
- The code shared by the clients puts finished English phrases into the state of the conversation. A phrase cannot
  be translated later. The timelines of chats hold kinds and ids, not phrases, so old chats need no change.
- The service tells the client what went wrong in an English `message` only.
- The desktop app shows windows of its own before there is a page, and its menu is in English in every system
  unless the app names the commands itself.
- Russian has three forms of a phrase with a whole number, and the form of a noun depends on the phrase.

## Decision

1. **The language comes from the browser, and for the app's own windows from the system.** The first preferred
   language the client has, otherwise English. It is chosen when the page is loaded or the app starts. Nothing is
   stored, and nothing passes between the page and the app.

2. **One table of texts, without a library.** The page and the app use the same one. The English texts are in the
   code and define the keys and the places for values, so that the compiler finds a call that lacks a value. A
   phrase is one text with named places and is never put together from pieces in the code; one with numbers is
   translated as a whole, in every form the language needs. The platform (`Intl`) writes numbers, dates and times
   by the rules of the language of the interface and the region the browser asks for.

3. **A translation is a file of data.** One JSON file for a language, found by the build without a list. It
   holds texts only; one piece of shared code puts the values in. Nothing in it can run.

4. **The build guards the translations.** It fails on a missing or empty text, on other places for values and on a
   missing form. The translation of a text by which the owner allows or trusts something also holds the English
   text it was made from, so that a changed warning cannot keep an old translation.

5. **The shared code gives kinds and values, the widgets give words.** The state of the conversation holds no
   finished phrase of the client. The language is known in one place, from which the widgets get their texts. A
   later change of the language without loading the page again needs only that the widgets draw their texts anew.

6. **An error has a code.** The service sends a `code` of a closed list besides the `message`. The client shows
   its own text for the code, and the `message` for one it does not know. The service has no translations and does
   not know the language.

7. **Words of others are told apart.** A message of an adapter is shown as one, and the status of a tool call is
   not a part of its title.

## Consequences

- A feature that brings a text brings it in every language, in the same pull request.
- The protocol changes: `code` is required in `error`. A page that was open before the update ignores it.
- The main process of the app now holds shared code of the clients, for its texts only.
- An owner whose browser prefers English sees English until #248.
- The meaning of a translation is checked by people only. A change of the texts of decision 4 shows them side by
  side in its pull request.

## Alternatives considered

- **A library, such as `i18next` or `intl-messageformat`.** Not chosen: 11 to 18 KB of compressed code and one more
  dependency with the rights of the page, for two languages. The compiler does not check the values without
  additions.
- **A translation as a TypeScript file, with functions for phrases with numbers.** Not chosen: the compiler would
  check the keys, but the file would be code that runs in the page and in the app, and a function that drops a
  value would pass.
- **The service translates its errors.** Rejected: translations would live in two places, and the service would
  have to know the language of each connection.
- **Texts loaded from the service or another address while the page runs.** Rejected: a warning would depend on a
  request that can fail or be changed.

## Sources

- [Issue #240](https://github.com/artemdbondarenko/crawdad/issues/240),
  [#248](https://github.com/artemdbondarenko/crawdad/issues/248)
- [The language of the interface](../../specs/language.md), [Conversation with the service](../../specs/conversation.md),
  [The desktop app](../../specs/desktop-app.md)
- [ADR-0010](0010-client-ui-widgets-layouts-styles.md), [ADR-0015](0015-desktop-app.md)
