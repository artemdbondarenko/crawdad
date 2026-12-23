# The language of the interface

The client speaks the language of the owner. This file says which texts are translated, how the language is
chosen, how an error of the service becomes a text in that language, and what a translation has to keep. Why
translations are files of data and an error has a code is in
[ADR-0020](../docs/adr/0020-languages-of-the-interface.md).

Area of this file: `LANG`.

In every specification, the texts of the interface in bold are the English ones. In another language the
client shows their translation (`LANG-7`).

## What this protects against

- **A warning that says less in another language.** The owner allows requests, trusts a folder and chooses a
  free mode by what the texts say. A translation that is missing, empty, lacks a value or was made from an
  older English text does not pass the build (`LANG-8`, `LANG-9`).
- **A translation that does more than speak.** A translation is data, so nothing in it can run in the page or
  in the desktop app (`LANG-10`).
- **Words of others taken for words of Crawdad.** A name, a path or a message of an adapter inside a translated
  text stays text, is not read as a part of the phrase (`LANG-11`), and a message of an adapter is shown as one
  (`LANG-13`).

Not protected against:

- **A translation that is wrong in its meaning.** The build compares places for values and forms, not
  meanings. Whoever reviews the change reads the texts of `LANG-9` side by side.

## Scenarios

### S-LANG-1. A browser in Russian

Covers: `LANG-1`, `LANG-2`, `LANG-3`, `LANG-5`.

1. The first language of the owner's browser is Russian. The owner opens the page and pairs the browser.
2. The pairing screen, the state of the connection, the list of chats, the modes and the labels of the entries
   are in Russian. The names of the modes, which come from the adapter, are as the adapter gives them.
3. The owner opens a chat from last week. Its notices are in Russian too; the owner's texts and the answers are
   as they were written.

### S-LANG-2. A language Crawdad does not have

Covers: `LANG-3`.

1. The browser prefers German and has no other language. The page is in English.
2. The owner adds Russian after German in the settings of the browser and loads the page again. The page is in
   Russian.

### S-LANG-3. An error of the service

Covers: `LANG-12`, `MSG-10`.

1. The page is in Russian. The agent fails to answer a text.
2. The service answers with an `error` with the code `agent_failed` and an English `message`. The page shows the
   Russian text for that code.
3. After an update of the service, a page that was open before gets an `error` with a code it does not know. It
   shows the `message`, in English.

   ```
   service → {"type":"error","session_id":"3f2b9c1e","code":"agent_failed","message":"The agent could not answer"}
   ```

### S-LANG-4. The app before the service

Covers: `LANG-4`.

1. The system of the owner is in Russian and the service is not running. The owner starts the desktop app.
2. The window says in Russian that the service cannot be reached and that the app keeps trying. The menu of the
   right mouse button is in Russian.

### S-LANG-5. A message of the adapter

Covers: `LANG-11`, `LANG-13`.

1. The page is in Russian. The adapter cannot read a file of the working folder and names it in its message.
2. The question about trust shows a Russian line that says that the adapter reports something, and under it, apart
   from it, the message as the adapter wrote it.

### S-LANG-6. Numbers and dates

Covers: `LANG-6`, `LANG-14`.

1. The first language of the browser is `ru-RU`. Details of 12345 characters and 2 lines are announced in Russian
   as one phrase, with the number written `12 345` and the noun in the form for each number. The date of a chat is
   `22.12.2026, 23:05`.
2. The first language of another browser is `en-US`. The same number is `12,345`, and the date is
   `12/22/26, 11:05 PM`.

## Requirements

### What is translated

- **LANG-1.** The client MUST have its own texts in English and in Russian: buttons, labels, hints, states,
  errors, notices, tooltips, the texts for screen readers, the title of the page, and the windows, messages and
  menus of the desktop app.
- **LANG-2.** The client MUST show as they are: the answers and tool calls of the agent, the texts of the owner,
  titles of chats, commands and code, and what an adapter sends, such as the label and the description of a mode,
  the labels of the options of a request and its messages. The `crawdad` commands, the logs and what the desktop
  app prints in a terminal are in English.

### Which language

- **LANG-3.** The page MUST be in the first language of the list of languages the browser prefers that the client
  has, and in English when it has none of them. Only the language itself is compared, without a region or a
  script: `ru-RU` is Russian. The language is chosen when the page is loaded.
- **LANG-4.** The windows, messages and menus the desktop app shows by itself MUST be in the language chosen the
  same way from the languages of the operating system when the app starts.
- **LANG-5.** The page and each window of the app MUST be in one language as a whole and MUST name it in the
  attribute `lang` of the document. The client SHOULD mark the texts of the agent and of the owner as being in an
  unknown language, so that a screen reader does not read them as the language of the interface.
- **LANG-6.** Numbers, dates, times and the order of titles MUST follow the rules of the language of the interface,
  in the variant for the region that the browser, or for the app's own windows the system, asks for: with `en-GB`
  the page is in English and its dates are British. When it asks for no region, the rules of the language itself
  apply. The client MUST leave the writing of them to the platform and MUST NOT put separators, the order of day
  and month, or names of months together itself. What is a name or a code and not an amount stays as it is: a
  port, a version, a pairing code, the number of a line of code. A running counter of minutes and seconds, such as
  `0:12`, is written the same in every language.

### What a translation keeps

- **LANG-7.** A translation MUST say the same as the English text: nothing left out, added or weakened.
- **LANG-14.** A phrase MUST be one text with named places for its values, and a translation MAY put the places in
  another order. The client MUST NOT put a phrase together from pieces: neither from several translated texts, nor
  from a text and an ending or a word added in the code. A phrase that differs in more than a value, such as
  one about incomplete code, is a text of its own. A phrase with several numbers has the forms for each of them.
- **LANG-8.** The build MUST fail when, in any language, a text is missing, empty or unknown to the client, has
  other places for values than the English one, or lacks a form for a whole number that the language needs, such as
  the three of Russian, for any number in it.
- **LANG-9.** The translation of a text by which the owner allows or trusts something MUST hold the English text it
  was made from, and the build MUST fail when that is no longer the English text. These are the properties of a
  mode and the reasons it is not available (`UI-28`), the warning before a free mode (`UI-29`), `UI-55`, the
  question about trust and its buttons (`UI-35`, `UI-36`), the request to confirm a new device (`UI-52`), and the
  texts of the desktop app about certificates and the port ([`APP-8`, `APP-9`](desktop-app.md)) and about options
  it does not start with ([`APP-16`](desktop-app.md)).
- **LANG-10.** A translation MUST be data only: texts, their forms and places for values. A language is added with
  one file of translations and no other change. Translations MUST be a part of the client and MUST NOT be loaded
  from anywhere while it runs.
- **LANG-11.** A value put into a text MUST stay text ([`UI-11`](conversation.md)), and a place for a value inside
  the value itself MUST NOT be filled.

### Errors

- **LANG-12.** The client MUST show an `error` by its `code` ([`MSG-10`](conversation.md)), in the language of the
  page. When it has no text for the code, or the `error` has none, it MUST show the `message`. What the client does
  about an `error` MUST NOT depend on its text.
- **LANG-13.** For the code `adapter_message`, the client MUST show the `message` under a line of its own that says
  that the adapter reports it. The two MUST be elements of their own that look different, so that a file name in
  the message does not read as a text of Crawdad.

## Messages

The codes are in [Codes of errors](conversation.md#codes-of-errors).

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `LANG-1`, `LANG-3`–`LANG-5` | Every text is in English, whatever the browser and the system prefer. | [#240](https://github.com/artemdbondarenko/crawdad/issues/240) |
| `LANG-6`, `LANG-14` | Dates follow the browser, whatever the language of the text. Some numbers are written without separators. Some phrases are put together in the code. | [#240](https://github.com/artemdbondarenko/crawdad/issues/240) |
| `LANG-7`–`LANG-11` | The table of texts has the state of the connection, the conversation, the list of chats and the blocks of code. Their translation is not shown yet. The rest is written in the code. | [#240](https://github.com/artemdbondarenko/crawdad/issues/240) |
| `LANG-12`, `LANG-13` | The `message` of an `error` is shown, not a text for its `code`; also that of an adapter, without saying so. | [#240](https://github.com/artemdbondarenko/crawdad/issues/240) |
