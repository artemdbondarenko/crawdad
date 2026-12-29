# ADR-0026: The service finds the pictures of an answer, and the client draws only what the service gave it

- **Status:** Accepted
- **Date:** 2026-12-29
- **Refines:** decision 3 of [ADR-0011](0011-one-markdown-dialect.md), decisions 2 and 3 of
  [ADR-0022](0022-pictures-in-the-chat.md)

## Context

[Issue #306](https://github.com/artemdbondarenko/crawdad/issues/306): the owner sees the pictures of the agent in its
answer. So far `![login page](/tmp/shot.png)` is shown as text, and nothing says that Codex has generated a picture.

Facts that shape the answer:

- A client may be a phone: it cannot open a file of the machine of the service.
- The text of an answer is untrusted. A client that loaded an address from it would send a request the agent has
  written, with whatever data the address carries ([ADR-0011](0011-one-markdown-dialect.md)).
- Codex CLI `0.180.0` writes a picture it shows as `![name](path)`. A picture it generates comes as an item of its own,
  with its content, and the text does not name it.
- The agent often writes the next picture over the same file.
- The service can read more than the agent: the data directory and the profiles of browsers hold device keys
  ([ADR-0019](0019-agent-cannot-read-device-keys.md)).
- A file may be a pipe, or on a disk that does not answer.

## Decision

1. **The service finds the pictures in the text of an answer,** the same way for every agent. It reads the file as
   soon as the agent has written its path, checks it and copies it into the chat.
2. **The client draws a picture only where the service said there is one,** and loads it only from the chat. It never
   makes an address from the text and never sends a path to the service. Without a word of the service an image stays
   text, as before.
3. **A place is the number of an image in the text.** The service and the client count by one simple rule that needs no
   Markdown parser, and are tested with the same examples.
4. **A picture the agent has generated is an event of the adapter,** with its content. The event is optional, so an
   adapter that does not know it works as before.
5. **Any file the service can read may be shown, except in the places of device keys.** The check is made on the
   real path. Such a file is reported just like one that is not there.
6. **Files are read apart from the answer.** Neither the text nor **Stop** waits for them, and the time and the number of
   files are limited.
7. **When a picture cannot be shown, the text stays as the agent wrote it,** with one of five reasons.

The rules of safety of the dialect are loosened here: an image is no longer always text. The security review that
[`MD-18`](../../specs/markdown.md) asks for was made before this decision. Its result is decisions 2, 5 and 6, the
limits, and the accepted risks below.

## Consequences

- A picture stays in the chat when its file is changed or deleted, and takes space until the chat is deleted. The
  pictures of the agent have a share of the space of their own, so that they cannot take all of it from the owner.
- The service does not parse Markdown, so it also copies a picture named in an example of code. Nobody sees that
  copy, but it counts towards the limits.
- An answer may end up to five seconds later than its text when a file does not come.
- A picture larger than the limits is not shown. The service does not decode pictures, so it cannot make one smaller.
- Accepted: whoever holds a paired device can ask the agent to show a picture of the owner until the key is revoked.
  They can already tell the agent anything.
- Accepted: a picture from a project of somebody else is decoded by the browser without a click, on every device that
  has the chat open.
- Accepted: ten large pictures in one answer may slow down a weak phone.
- Accepted: an agent that has used up its share shows no new pictures until the owner deletes chats.

## Alternatives considered

- **Each adapter finds the pictures of its agent.** Every adapter would repeat the same reading and checking of files,
  and the safety of the service would rest on a plugin.
- **The client finds the path and asks the service for the file.** No copies, but a picture would vanish with its file,
  and a device would send paths to the service.
- **Read the files at the end of the answer.** Simpler, but two pictures written one after another to the same file
  would both show the last one.
