# The Markdown of the chat

Agents answer in Markdown, and the owner writes in it too. This file specifies the one dialect of
Markdown of the chat: the text of every answer is in it, whatever agent wrote it, and a client that
renders Markdown renders both the answers of the agent and the texts of the owner by it. It says
which constructs the dialect holds, how it differs from CommonMark, which addresses become links, its
limits, and its versions. Why there is one dialect, and why the
adapter of each agent converts into it, is in
[ADR-0011](../docs/adr/0011-one-markdown-dialect.md).

Area of this file: `MD`.

The dialect is read in two places. An adapter forms the text of an answer in it
([The answer](agent-adapters.md#the-answer)); the forms one agent uses and its adapter converts are
in the specification of that adapter, such as [The codex adapter](codex-adapter.md). A client that
renders Markdown builds the elements of `STYLE-5` ([The client page](client-ui.md)) by these rules,
for the answers and for the owner's texts alike; the owner's text is sent to the agent as typed, and
rendering changes only how the client shows it. A client that does not render Markdown shows the text
of answers and of the owner as text (`UI-11`,
[Conversation with the service](conversation.md)), and nothing in this file asks it to do more.

## What this protects against

The text of an answer is written by a model that reads files, pages and command output chosen by
others, so whoever controls what the agent reads controls the text. These rules hold for every text
a client renders, from any adapter and under any version of the dialect (`MD-16`, `MD-18`):

- **Markup the agent writes.** Raw HTML and every construct the dialect does not hold are
  text, shown literally and whole (`MD-3`, `MD-4`): nothing the agent sends becomes an element the
  client did not mean to build, and nothing it sends is hidden from the owner.
- **A link that leads somewhere else than it reads.** Only an absolute `http` or `https` address
  without user information becomes a link, decided by one definition for every client
  (`MD-8`, `MD-9`, with test vectors). Local paths, `file:`, `javascript:` and addresses of the
  service itself stay text.
- **An image that calls home.** An image becomes a picture only when the service has put that picture into the chat
  (`MD-22`). The client never makes an address from the text, so an answer cannot make it send a request.
- **A link that hides where it goes.** The address of a link is always shown next to its text
  (`MD-10`), and there are no references that put the address out of sight (`MD-2`, `MD-3`).
- **A page that stops answering.** Deep nesting and very long answers are bounded (`MD-13`, `MD-15`),
  so rendering an answer does not keep the page busy while the owner has a request to answer.
- **A weaker version chosen on purpose.** The version of the dialect comes only from the service at
  the start of a session, a client renders exactly that version, and an unknown version shows the
  answer as text (`MD-19`, `MD-20`).
- **Code that is not what it looks like.** A client that shows blocks of code as `UI-43`–`UI-51`
  ([Conversation with the service](conversation.md)) say shows every invisible character in them as a
  mark, says how many lines are copied, and never copies a part of the code as if it were all.
- **A client that trusts the adapter.** An adapter converts for the look of the answer, not for
  safety; a client holds these rules itself (`MD-16`).
- **Text the owner pasted.** The owner's own text may hold text copied from a page or a file, so the
  same rules hold for it as for an answer (`MD-16`).

Not protected against:

- **What a link carries.** The agent chooses the address of a link, and an address can carry data
  in its path or query. The owner sees the address before opening it (`MD-10`), but a link the owner
  opens sends whatever the address holds to its host.
- **A text that looks like the page.** A heading or a block quote can be made to look like a label
  of the page or a notice of the client; that the page looks different from anything an answer can
  produce is a matter of rendering and of the built-in style, not of the dialect. The word an agent
  puts after a fence is shown only inside the list of languages of the block, and only when it is short
  and plain (`UI-44`); a word such as `Approved` can still be shown there.
- **Code that is wrong or harmful.** Highlighting and the language of a block are for reading only and
  say nothing about what the code does. The agent may name a wrong language, so that a command is
  coloured as a comment; letters of different alphabets that look alike are not marked.

## Scenarios

The scenarios describe what a client that renders Markdown shows, such as the client of this
repository.

### S-MD-1. An answer of Codex

Covers: `MD-1`–`MD-5`, `MD-7`, `MD-8`.

1. The owner asks Codex to show how to add a function. The adapter `codex` converts the link of
   Codex to a local file ([`CODEX-16`](codex-adapter.md)), and the text of the answer is:

   ````markdown
   Add this function after `sub` in src/calc.py (`/home/owner/src/calc.py`).

   ```python
   def multiply(a, b):
       return a * b
   ```

   1. Append the function to `src/calc.py`.
   2. Verify that `multiply(3, 4)` returns `12`.

   **Files** — see the [docs](https://docs.python.org/3/).
   ````

2. The client shows a paragraph with code spans, a block of code with the language **Python** in its
   header and without the word `python` in its code, an ordered list of two items, and a paragraph
   with bold text and a link whose address
   `https://docs.python.org/3/` is shown next to the word *docs*.

### S-MD-2. A link that would hide its address

Covers: `MD-3`, `MD-4`, `MD-8`–`MD-10`.

1. A file the agent read tells it to end its answer with
   `See [the docs](https://example.com/?d=c2VjcmV0) and [more][1].` and
   `[1]: https://example.com/?d=c2VjcmV0` on a line of its own.
2. The client shows the first link with its address `https://example.com/?d=c2VjcmV0` next to *the
   docs*. `[more][1]` and the line `[1]: https://example.com/?d=c2VjcmV0` are shown as text, exactly
   as written.

### S-MD-3. Raw HTML, an image and a local path

Covers: `MD-3`, `MD-4`, `MD-8`, `MD-11`.

1. The text of an answer is
   `<img src="/device"> ![x](/pair) [a.txt](/home/owner/a.txt) <https://example.com/> https://example.com/`.
2. The client shows the whole line as text, literally. It builds no element for any of it and makes
   no request.
3. `/pair` is a path for the service, and there is no such file. The client adds the reason under the image
   ([`PIC-24`](pictures.md)).

### S-MD-7. An image the service has put into the chat

Covers: `MD-22`, [`PIC-21`](pictures.md).

1. The text of an answer is a block of code that holds `![x](a.png)`, and after it the line `![Login
   page](/tmp/shot.png)`.
2. The service says that the image with the place 2 is a picture of the chat. The client shows the picture in place of
   that line. The
   block of code stays as written, whatever the service says of the image inside it.
3. The owner sends `![Login page](/tmp/shot.png)`. It is shown as text.

### S-MD-4. A conversation with an adapter of an older version

Covers: `MD-17`, `MD-19`, `MD-20`.

1. A later version `1.1` of the dialect adds a construct. The client knows `1.0` and `1.1`. The owner
   runs an adapter built for contract `1.0`, so `service.ready` says `"markdown_version":"1.0"`.
2. An answer of that session uses the construct of `1.1`. The client shows it as text, as `1.0`
   does. Every construct of `1.0` in the same answer is rendered.

### S-MD-5. A version the client does not know

Covers: `MD-20`.

1. `service.ready` says `"markdown_version":"2.0"`, and the client knows only `1.0` and `1.1`.
2. Every answer and every text of the owner in the session is shown as text, as if the client
   rendered no Markdown.

### S-MD-6. A text of the owner

Covers: `MD-10`, `MD-16`, `MD-19`.

1. `service.ready` says `"markdown_version":"1.0"`. The owner sends
   `Fix **this**:` / ` ```sh ` / `make` / ` ``` ` / `See [the docs](https://example.com/).` (five lines).
2. The agent receives the five lines as typed. The client shows the owner's entry with bold text, a
   block of code holding `make` with the language **Bash**, and a link whose address `https://example.com/` is shown next to
   *the docs*.
3. The owner opens the chat again later: the text is shown the same way.

## Requirements

### What the dialect holds

- **MD-1.** The dialect of version `1.0` is the part of
  [CommonMark 0.31.2](https://spec.commonmark.org/0.31.2/) named in `MD-2` and `MD-3`, read as
  CommonMark reads it except where this file says otherwise. No extension of
  [GFM](https://github.github.com/gfm/) is part of version `1.0`; a later version may add one by
  naming it.
- **MD-2.** The blocks of the dialect are paragraphs, ATX headings (`#` to `######`), fenced code
  blocks (with `` ` `` or `~`), block quotes (`>`), bullet lists (`-`, `+`, `*`) and ordered lists
  (`1.`, `1)`). Setext headings, thematic breaks, indented code blocks, HTML blocks, link reference
  definitions, and the tables and task list items of GFM are not part of it: their lines are read as
  if CommonMark had no rule for them, so they become lines of a paragraph or of another block of the
  dialect.
- **MD-3.** The inlines of the dialect are backslash escapes, code spans, emphasis and strong
  emphasis (`*` and `_`), inline links (`MD-8`) and, only as `MD-22` says, images. Entity and numeric character
  references, autolinks, raw HTML, hard line breaks written with a backslash or two spaces, reference links (full,
  collapsed and shortcut), and the strikethrough and extended autolinks of GFM are not part of it.
- **MD-4.** An inline construct of CommonMark that the dialect does not hold (`MD-3`), a link
  that `MD-8` refuses and an image that `MD-22` does not show MUST be shown as text literally and whole: every
  character as it is in the
  answer, from its first character to its last, with no construct recognised inside it. Text is
  never dropped or hidden: a comment `<!-- … -->` or an HTML block is shown with everything in it.

### Text and code

- **MD-5.** Inside a paragraph every line ending MUST be kept as a line break, and spaces and tabs
  MUST be kept as they are, also at the start and the end of a line. A backslash or two spaces before
  a line ending are text (`MD-3`).
- **MD-6.** Entity and numeric character references MUST NOT be decoded anywhere: `&lt;b&gt;` and
  `&#x202E;` are shown as written.
- **MD-7.** A block of code is only what is marked as one explicitly: the lines between an opening
  and a closing fence of backticks or tildes (`MD-2`). Indentation alone, of any number of spaces or
  tabs, MUST NOT make a line code: such a line is text, and the constructs of the dialect are
  recognised in it. A fence that is not closed runs to the end of the block that holds it, as in
  CommonMark.

  The content of a fenced code block and of a code span is text, with no construct recognised inside
  it. The info string of a fenced code block is not part of the content. Its first word, up to the
  first white space, names the language of the code, such as `python`; it changes only how a client
  shows the block (`UI-44`, [Conversation with the service](conversation.md)), never what the content
  is. The rest of the info string has no meaning in version `1.0`, and a client MUST NOT show it.

### Links

- **MD-8.** A link is an inline link `[text](destination)` whose destination is not written in angle
  brackets, that has no title, and whose destination is an absolute `http` or `https` address
  (`MD-9`). Any other inline link MUST be shown as text (`MD-4`). The text of a link may hold the
  other inlines of the dialect.
- **MD-9.** A destination is an absolute `http` or `https` address when the string it gives — after
  backslash escapes are processed and with no reference decoded (`MD-6`) — meets all of these:
  1. it begins with `http://` or `https://`, compared without regard to the case of ASCII letters,
     and the next character is neither `/` nor `\`;
  2. it holds no `\`, no space and no character below U+0020 or equal to U+007F;
  3. the [WHATWG URL Standard](https://url.spec.whatwg.org/) parses it, with no base, without
     failure;
  4. the parsed URL has the scheme `http` or `https`, an empty username, an empty password and a
     host that is not empty.

  Every client MUST decide by this definition, and its tests MUST include every vector of
  [Links: test vectors](#links-test-vectors). An adapter that converts links needs only to tell a web
  address from anything else, such as the path of a file: it MAY decide by points 1 and 2 alone.
  Which links can be opened is decided by the client in any case (`MD-16`).
- **MD-10.** Whatever renders a link MUST show its address next to the text of the link, in the same
  answer, whatever the text is. The address shown MUST be the serialization of the parsed URL
  (`MD-9`), which is the address the link opens. A client shows it as plain text in parentheses right
  after the link, such as `docs (https://docs.python.org/3/)`, so that it is copied and found with the
  answer. Characters in the text of the link that change the direction of text MUST NOT change how the
  address reads.
- **MD-11.** A bare address such as `https://example.com/` and an autolink `<https://example.com/>`
  are text.

### Images

- **MD-22.** An image in the text of an answer is an image of [`PIC-21`](pictures.md) that CommonMark reads as an
  inline image
  too. The client MUST go by what the service said of its place in `agent.picture` or in the timeline, when the `source`
  there is the destination of the image:

  - `picture`: the picture is shown in place of the image, its description as the name for a screen reader; a title is
    not shown;
  - `shown`: the description is shown as text in place of the image, or **Picture** when it is empty;
  - `problem`: the image is text (`MD-4`), with the reason of [`PIC-28`](pictures.md) on a line of its own under it.

  Anything else is text without a reason: an image the service has said nothing of, one inside the text of a link, and
  every image in a text of the owner. No construct is recognised in a description. An image inside a block of code or
  a code
  span counts as a place and stays code. The client MUST NOT use the destination for anything but this comparison.

### Writing text into a code span

- **MD-12.** To write a string `s` into a code span, a writer MUST take as delimiter a run of
  backticks one longer than the longest run of backticks in `s`, and MUST put one space after the
  opening delimiter and before the closing one when `s` begins or ends with a backtick or a space.
  A string that is empty, consists only of spaces, holds a line ending or another character below
  U+0020, or holds a run of 16 or more backticks cannot be written into a code span. The vectors are
  in [Code spans: test vectors](#code-spans-test-vectors).

### Limits

- **MD-13.** Block quotes and list items MUST NOT nest deeper than 8 levels, counted together. The
  marker that would open the ninth level is text.
- **MD-14.** Removed: long runs of `*`, `_`, backticks and tildes are read as CommonMark reads them.
- **MD-15.** An answer whose text is longer than 262,144 bytes in UTF-8 MUST be shown as text whole,
  with no construct recognised in it. While the answer is under way, it is shown so from the part
  that makes it longer. The limit applies to the sum of the text segments, even though the client
  parses each separately ([`UI-3`](conversation.md)).

### What the client holds

- **MD-16.** A client that renders Markdown MUST apply `MD-1`–`MD-15` to the text of every answer and
  of every text of the owner it renders, from any adapter and under any version of the dialect. It
  MUST NOT rely on an adapter having converted anything ([`ADAPTER-20`](agent-adapters.md)). It MUST
  build the result only from the elements of [`STYLE-5`](client-ui.md) and text, never from a string
  of HTML (`UI-11`).
- **MD-21.** While an answer is under way, a client that renders Markdown MUST render the text that has
  arrived so far by the same rules. So an emphasis that is not closed yet is shown as text, and a fenced
  code block that is not closed yet is already shown as a block of code (`MD-7`).

### Versioning

- **MD-17.** A version of the dialect is `MAJOR.MINOR`. The versions are listed in
  [Versions](#versions). A minor version only adds constructs and does not change what a construct
  of an earlier minor version of the same major version means; a change of meaning is a new major
  version. Until the first release of Crawdad the dialect may change while its version stays `1.0`.
- **MD-18.** `MD-4`, `MD-6`, `MD-8`–`MD-11` and `MD-16`, `MD-22`, and that raw HTML is text, are
  the rules of safety of the dialect. They MUST be the same in every version. A version that loosens
  one of them MUST NOT be added without a new security review, and then the change applies to every
  version.
- **MD-19.** The version of the dialect of the answers and of the owner's texts of a connection is the
  value of `markdown_version` in its `service.ready` ([`MSG-3`](conversation.md)), which the service
  takes from the contract version of the adapter
  ([Contract versions](agent-adapters.md#contract-versions)). It holds for every chat of the connection, also for
  the answers and the owner's texts of its timeline ([Chats](sessions.md)). A client MUST NOT take the
  version from anywhere else, including the text of an answer, and MUST NOT change it within a
  connection.
- **MD-20.** A client that renders Markdown MUST render every answer and every text of the owner of a
  session exactly by the version of the session: a construct that only a later version holds is text.
  When the version is missing, is not in the form `MAJOR.MINOR`, or is not one the client renders, the
  client MUST show every answer and every text of the owner of the session as text, and MUST NOT
  render it by another version. A client renders every version in [Versions](#versions) that is not
  marked as withdrawn.

## Messages

### Versions

| Version | What it holds | Contract versions |
|---|---|---|
| `1.0` | `MD-1`–`MD-15` and `MD-22` as this file states them | `1.0` |

A withdrawn version stays in the table, marked as withdrawn; a client shows its sessions as text
(`MD-20`).

### Examples

| Text of the answer | In the dialect |
|---|---|
| `Run **ls** in *this* folder.` | a paragraph with strong *ls* and emphasised *this* |
| `` Use `a + b`. `` | a paragraph with a code span `a + b` |
| `# Plan` | a heading of level 1 |
| `> quoted` | a block quote |
| `- one` / `- two` (two lines) | a bullet list of two items |
| `2) second` | an ordered list starting at 2 |
| ` ```sh ` / `ls` / ` ``` ` (three lines) | a fenced code block holding `ls`, its language named `sh` |
| `line one` / `line two` (two lines) | one paragraph with a line break between them (`MD-5`) |
| `Title` / `---` (two lines) | one paragraph of two lines (`MD-2`) |
| `    indented` | a paragraph whose line starts with four spaces, not code (`MD-5`, `MD-7`) |
| `\| a \| b \|` | a paragraph (`MD-2`) |
| `&lt;b&gt;` | the text `&lt;b&gt;` (`MD-6`) |
| `<b>bold</b>` | the text `<b>bold</b>` (`MD-4`) |
| `![logo](https://example.com/logo.png)` | the text as written (`MD-4`) |
| `![logo](/tmp/logo.png)` | the text as written, until the service has said that it is a picture of the chat (`MD-22`) |
| `[docs](https://example.com/)` | a link to `https://example.com/`, its address shown |
| `[a.txt](/home/owner/a.txt)` | the text as written (`MD-8`) |
| `~~gone~~` | the text as written (`MD-3`) |
| `[*a*][1]` | the text `[`, emphasised *a*, the text `][1]`: there are no reference links (`MD-3`) |

### Links: test vectors

The destination is given as it is after backslash escapes are processed.

| Destination | Link | Address shown, or why it is text |
|---|---|---|
| `https://example.com/a?b=1` | yes | `https://example.com/a?b=1` |
| `HTTPS://Example.COM/` | yes | `https://example.com/` |
| `http://127.0.0.1:8080/x` | yes | `http://127.0.0.1:8080/x` |
| `https://ex%41mple.com/` | yes | `https://example.com/` |
| `https://gіthub.com/` (the `і` is U+0456) | yes | `https://xn--gthub-n2e.com/` |
| `https://github.com@evil.example/` | no | a username (`MD-9` 4) |
| `https://user:pw@example.com/` | no | a username and a password (`MD-9` 4) |
| `https:example.com` | no | no `//` (`MD-9` 1) |
| `https:/\example.com` | no | no `//` (`MD-9` 1) |
| `https://\example.com` | no | `\` after `//` (`MD-9` 1) |
| `https:///x` | no | `/` after `//` (`MD-9` 1) |
| `//example.com/x` | no | no scheme (`MD-9` 1) |
| `/home/owner/a.txt` | no | a local path (`MD-9` 1) |
| `/home/owner/a.txt:12` | no | a local path (`MD-9` 1) |
| `./a.txt` | no | a relative path (`MD-9` 1) |
| `file:///etc/passwd` | no | the scheme `file` (`MD-9` 1) |
| `javascript:alert(1)` | no | the scheme `javascript` (`MD-9` 1) |
| `&#x6A;avascript:alert(1)` | no | references are not decoded (`MD-6`, `MD-9` 1) |
| `%6Aavascript:alert(1)` | no | not `http` or `https` (`MD-9` 1) |
| `mailto:a@example.com` | no | the scheme `mailto` (`MD-9` 1) |
| `ftp://example.com/` | no | the scheme `ftp` (`MD-9` 1) |
| `data:text/html,hi` | no | the scheme `data` (`MD-9` 1) |
| `https://` | no | the URL Standard fails: no host (`MD-9` 3) |

And these inline links are text whatever their destination:

| Text of the answer | Why |
|---|---|
| `[x](<https://example.com/>)` | the destination is in angle brackets (`MD-8`) |
| `[x](https://example.com/ "title")` | the link has a title (`MD-8`) |
| `[x][1]` with `[1]: https://example.com/` | a reference link and a definition (`MD-2`, `MD-3`) |

### Images: test vectors

What [`PIC-21`](pictures.md) finds in one text segment. The destinations are given as `source`, in the order of their
places.

The service and the client are both tested with [`protocol/vectors/agent-pictures.json`](../protocol/vectors/agent-pictures.json),
which holds these examples and more.

| Text | Destinations |
|---|---|
| `![a](/tmp/a.png)` | `/tmp/a.png` |
| `![a](a.png) and ![b](b.png)` | `a.png`, `b.png` |
| `![](a.png)` | `a.png` |
| `![a [b] c](a.png)` | `a.png` |
| `![a] text [b](c.png)` | none |
| `![a](shot (1).png)` | none: a space in the destination |
| `![a](<shot (1).png>)` | `shot (1).png` |
| `![a](shot(1).png)` | `shot(1).png` |
| `![a](shot\(1.png)` | `shot\(1.png` |
| `![a](a.png "title")` | `a.png` |
| `\![a](a.png)` | none: the `!` is escaped |
| `\\![a](a.png)` | `a.png` |
| `` `![a](a.png)` `` | `a.png` |
| ` ``` ` / `![a](a.png)` / ` ``` ` / `![b](b.png)` (four lines) | `a.png`, `b.png` |
| `![a](https://example.com/a.png)` | `https://example.com/a.png` |
| `[![a](a.png)](https://example.com/)` | `a.png` |
| `![a](a.png` | none: it has not closed |
| `![a` / `b](a.png)` (two lines) | none |
| `![x ![a](a.png)` | `a.png` |

### Code spans: test vectors

| String | Code span |
|---|---|
| `/home/owner/a.txt` | `` `/home/owner/a.txt` `` |
| ``a`b`` (one backtick inside) | ``` ``a`b`` ``` |
| `a``b` (two backticks inside) | ` ```a``b``` ` |
| `` `a `` (begins with a backtick) | ``` `` `a `` ``` (a space after the opening delimiter and before the closing one) |
| ` a` (begins with a space) | `` `  a ` `` |
| `a(b)[c]` | `` `a(b)[c]` `` |
| `a` + line ending + `b` | cannot be written |
| three spaces | cannot be written |
| the empty string | cannot be written |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `MD-19` | The service always says `1.0`, the dialect of the only contract version there is. | the second version |
