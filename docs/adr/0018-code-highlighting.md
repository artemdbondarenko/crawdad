# ADR-0018: The client highlights code with `highlight.js` and kinds of its own

- **Status:** Accepted; decision 6 refined by [ADR-0028](0028-changes-of-the-working-folder.md) (whole files)
- **Date:** 2026-12-22
- **Refines:** [ADR-0016](0016-markdown-rendering.md)

## Context

[Issue #162](https://github.com/artemdbondarenko/crawdad/issues/162) asks for code in the chat that is
highlighted by its language, with colours that belong to the UI package.

Facts that shape the answer:

- Code in an answer is untrusted. The page never builds elements from a string of HTML (`UI-11`), scripts
  write no styles (`PAGE-5`), and the policy of the page allows neither WebAssembly nor `eval` (`HTTP-3`).
- A script of the page can answer a request of the agent, so a library in the page has the rights of the owner.
- Highlighters work with regular expressions. In a trial, one block of 50,000 characters kept
  `highlight.js` busy for 3.3 seconds, and the same time is spent again whenever the chat is opened.
- The languages are few at first, and one more has to be a small change.

## Decision

1. **`highlight.js` only splits code into pieces.** The client uses its core and the grammars of the languages
   it knows, and takes the tree of pieces through the option `__emitter`, never the HTML.

2. **The kinds are the client's.** The client maps what the library says to the short list of `STYLE-8` and
   builds the elements. What it does not know is plain code. The colours are tokens of the UI package.

3. **Languages are one table.** An entry has the name shown, the names in the info string, the grammar and,
   when wanted, the signs for a guess. Nothing else in the client knows a language.

4. **Highlighting is apart from the page and from the chat.** Code and language go in, a list of pieces with their
   kinds comes out. This part is in `clients/shared`, so another view of code can use it.

5. **The language is guessed by signs of our own**, not by the library, which nearly always picks one of the
   languages it is given: in a trial it took 17 of 20 texts in other languages for one of ours.

6. **The work is bounded** by the limits of `UI-45`. Within them the worst block of the trial took 0.4 seconds, and an
   ordinary one of 10,000 characters a few milliseconds. Highlighting runs in the page, after the text is shown.

7. **The release is pinned, not young, and checked.** The first one is 11.12.0 of 2026-08-12. A release of any
   dependency of the clients is taken only when it is at least three weeks old: `minimumReleaseAge` in the settings
   of pnpm. Before a new release of `highlight.js` is taken, the content of its package is compared with a build from
   the tag of its repository. A release that fixes a vulnerability may be taken sooner, by a named exception.

## Consequences

- The page grows by about 50 KB, 16 KB compressed. The license is BSD-3-Clause, with no dependencies.
- `__emitter` is in the types of the library but not in its documentation, so a new release may change it. The
  tests check that the pieces joined give the code back, which shows it.
- Very long blocks, and the last blocks of a text with a lot of code, stay without colours.
- Fixes of the library reach the client three weeks later than they could.
- [ADR-0002](0002-service-and-thin-clients.md) names Monaco for code and diffs. It stays open for a view of files; for
  pieces of code inside a message an editor is too heavy.

## Alternatives considered

- **`lowlight`**, which gives a tree by a documented interface. Not chosen: it holds an older `highlight.js`, and its last
  release is two years old.
- **Prism.** Not chosen: smaller and faster, but its first version takes only security fixes, and the second is not
  finished.
- **Shiki**, with the grammars of VS Code. Not chosen: 701 KB for the same languages, six times the whole page of today.
- **Lezer.** Not chosen: 462 KB, and no grammar for Bash and diff of its own.
- **A Web Worker with a time limit.** Not chosen now: it bounds the time exactly, but adds a second script to build and
  serve, and with the limits of `UI-45` a block is short enough. The interface of decision 4 allows it later.

## Sources

Checked on 2026-12-22: `highlight.js` 11.12.0 and 11.13.0, `lowlight` 3.3.0, `prismjs` 1.30.0, `shiki` 4.7.0 and Lezer
1.x, as published in the npm registry; sizes are of the core with the eight languages, minified. The size, the guesses
and the ordinary block were measured with 11.13.0, the limits with 11.12.0.
