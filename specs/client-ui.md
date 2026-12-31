# The client page: widgets, layouts and styles

The client page is put together from **widgets** — the title, the connection status, **New chat**,
the list of chats, the pairing form, the conversation, the mode of the chat, the message field, the changed files and the code of one of them — placed by a **layout** and dressed by a
**style**. A layout and a style come together in a **UI package**, a folder of files that the
service serves to the page. The service has a built-in package, `default`; the owner can put a
package of their own next to the service's data and change the arrangement and the look of the page
without building anything ([ADR-0010](../docs/adr/0010-client-ui-widgets-layouts-styles.md)).

This file is the contract between the parts: what the page is made of, what a layout may say, what
a style may change, which hooks a widget exposes, and how the service finds and serves a package. It
is also the reference for whoever writes a layout, a style or a new widget.

Areas of this file: `PAGE` (the page and its widgets), `LAYOUT` (the layout file), `STYLE` (the
cascade, the hooks and the tokens a style uses), `UIPKG` (packages on the service).

## What this protects against

- **Files of the service read through a package.** The data directory also holds the device
  registry and the private key of the service's own root certificate. A package cannot reach them:
  no path leaves the folder of the package and no symbolic link is followed (`UIPKG-5`).
- **A package read by someone who has not paired.** The owner's package is served only to a device
  paired on that address; everyone else, including the pairing screen of a new device, gets the
  built-in package (`UIPKG-4`). A foreign page that points its own host name at the service's
  address cannot read anything the service serves, because every `GET` checks `Host`
  ([`HTTP-5`](conversation.md)).
- **A file of a package that runs.** A file the service does not know the type of is served as
  plain bytes, so a stray `.html` or `.js` file in a package never runs as a page or a script with the
  page's rights (`UIPKG-7`).
- **Markup or script from a layout.** A layout is data: names of known widgets and slots, checked
  against a schema. It holds no markup, no address and no style, and its names never become part of
  a selector or of the markup (`LAYOUT-2`, `LAYOUT-6`).
- **Styles written by scripts.** Scripts of the page set state only, never a style (`PAGE-5`), so
  the look always comes from the CSS files of the package.

Not protected against:

- **A package itself.** A package is the owner's and is trusted like the owner's code. A style or a
  layout of the owner can hide or disguise anything on the page, including a request of the agent
  and its buttons; the rules about the look of the page in [Conversation](conversation.md)
  (`UI-12`, `UI-17`, `UI-19`, `UI-41`, `UI-42`) hold with the built-in package. Loading packages from anyone else
  needs a new security review first.

## Scenarios

### S-UIPKG-1. The owner puts a package of their own

Covers: `UIPKG-1`, `UIPKG-2`, `UIPKG-3`, `UIPKG-4`, `LAYOUT-1`, `STYLE-1`.

1. The service runs with the default data directory and the owner's laptop is paired. The owner
   creates `~/.local/share/crawdad/ui/current/` with `layout.json`, `layout.css` and `style.css`:
   the layout puts the conversation and the message field side by side with the title above them,
   and the style gives the page a dark background and another font.
2. The owner restarts the service. The service writes an INFO entry that the UI package `current`
   is active.
3. The owner reloads the page on the laptop. The page shows the new arrangement and the new look;
   the conversation works as before.
4. The owner changes a colour in `style.css` and reloads the page. The new colour is shown without
   restarting the service.

### S-UIPKG-2. A device that has not paired

Covers: `UIPKG-4`, `PAGE-1`.

1. The owner's package from `S-UIPKG-1` is active.
2. A new phone opens the address of the service. It has no device key, so the service serves it
   the files of the built-in package: the pairing screen has the look of `default`.
3. The owner pairs the phone. After pairing, the page loads again and shows the owner's package.

### S-UIPKG-3. A layout with a mistake

Covers: `LAYOUT-3`, `UIPKG-8`.

1. The owner's `layout.json` names a widget `chat-lst` that the client does not have.
2. On the next request for a file of the package, the service writes a WARNING that the layout of
   the package `current` is not valid and why, without its content, and serves the whole built-in
   package instead.
3. The page shows the layout and the style of `default`. The owner fixes the name and reloads the
   page; the package is used again.

### S-UIPKG-4. A link out of the package

Covers: `UIPKG-5`, `UIPKG-6`.

1. The owner's package holds `style.css` as a symbolic link to `../../devices.json`.
2. The page asks `GET /ui/style.css`. The service answers `404` and writes a WARNING; nothing of the
   device registry is sent.
3. A request for `GET /ui/..%2f..%2fdevices.json` is answered `404` as well.

### S-UIPKG-5. A layout without the conversation

Covers: `PAGE-3`.

1. The owner's layout places only the title and the status.
2. The page shows them. The agent's answers and its requests are not shown anywhere until the owner
   changes the layout; a request stays open as long as the connection is open
   ([`MSG-19`](conversation.md)).

## Requirements

### The page

- **PAGE-1.** The service MUST serve one page for every shell: a browser tab, a window of a desktop
  application and a webview load the same page. A different arrangement for a phone is a variant of
  the layout (`LAYOUT-4`), not another page. The page MUST NOT depend on anything a particular shell
  offers.
- **PAGE-2.** The page MUST consist of widgets. A widget is a custom element `cd-<id>` in the light
  DOM, without a shadow root, with the attribute `data-widget="<id>"`. The client knows these
  widgets:

  | id | What it shows | Hooks inside it |
  |---|---|---|
  | `title` | the name of the page | — |
  | `status` | the state of the connection (`UI-1`, `UI-5`) | `data-state` |
  | `new-chat` | **New chat** (`UI-16`) | — |
  | `chat-list` | the list of chats, the way it is sorted and **Waiting for me** (`UI-20`–`UI-22`); the subchats under their main chat (`UI-68`, `UI-69`); the archive under it (`UI-62`); the menu of a chat, its new name and what became of a change (`UI-60`, `UI-61`, `UI-64`); the question before a deletion (`UI-63`) | `data-role="chats"`, see `STYLE-4` |
  | `chat-name` | the title of the chat that is shown, for a subchat with that of its main chat (`UI-40`) | `data-role="chat-name"`, `data-role="main-chat"` |
  | `pairing` | the pairing form ([`SCREEN-1`](pairing.md)) and the waiting screen with the check value ([`SCREEN-7`](pairing.md)) | `data-role="pairing"`, `data-role="pairing-error"`, `data-role="pairing-wait"` |
  | `pairing-request` | the request to confirm a new device and the notice that one was paired ([`UI-52`–`UI-54`](conversation.md)) | `data-role="pairing-request"`, `data-role="pairing-notice"` |
  | `conversation` | the entries of the conversation with tool calls, requests, blocks of code and the pictures of the owner and of the agent ([`PIC-7`, `PIC-28`](pictures.md), `UI-3`, `UI-12`–`UI-14`, `UI-19`, `UI-43`–`UI-51`); the line a subchat begins with (`UI-67`) | see `STYLE-4` |
  | `mode` | the switch with the mode of the chat and the pop-up with the list to change it (`UI-27`–`UI-30`), and the mode of new chats (`UI-32`) | `data-role="mode"`, see `STYLE-4` |
  | `composer` | the text field, **Send** and **Stop** (`UI-2`, `UI-15`, `UI-18`); the microphone button and the line about the recording ([`VOICE-1`, `VOICE-7`](voice-input.md)); inside the frame of the field, the pasted pictures ([`PIC-4`](pictures.md)); above the field, the question about trust in the folder (`UI-34`–`UI-37`) | `data-role="chat"`, `data-role="stop"`, `data-role="trust"`, `data-role="voice"`, see `STYLE-4` |
  | `changes` | the changed files as a tree, what is not shown and the sign of recent changes ([`VIEW-3`, `VIEW-6`, `VIEW-9`](changes.md)) | `data-role="changes"`, see `STYLE-4` |
  | `change` | the code of the chosen file with its changes ([`VIEW-4`](changes.md)) | `data-role="change"`, see `STYLE-4` |
  | `changes-button` | the button that opens the changes where the layout has no columns, with their number ([`VIEW-1`](changes.md)) | `data-role="changes-button"`, `data-role="changes-count"` |

  A new widget MUST be added to this table, with its hooks, in the same pull request as its code.
  What a widget builds inside itself is its own business, except for the hooks it lists.
- **PAGE-3.** No widget is mandatory. A widget the layout does not place MUST NOT be created. When
  the layout has no `conversation`, answers and requests of the agent are not shown; the client MUST
  NOT add the conversation by itself.
- **PAGE-4.** A widget MUST be created at most once per page. When the layout switches a variant
  (`LAYOUT-4`) or a sub-screen (`LAYOUT-5`), the client MUST move the widget, not create it again,
  so that typed text and the state of the widget are kept.
- **PAGE-5.** Scripts of the page MUST set state only — attributes, `hidden`, text and elements — and
  MUST NOT write a style: no `style` property or attribute, no `cssText`, `setProperty`,
  `insertRule`, constructed style sheets or `adoptedStyleSheets`. The policy of
  [`HTTP-3`](conversation.md) does not forbid all of these, so this rule stands on its own.
- **PAGE-6.** The client MUST take the layout from `GET /ui/layout.json` before it puts the page
  together. When the request fails, or the file does not pass `LAYOUT-2` and `LAYOUT-3`, the client
  MUST use the layout built into it, which is the layout of `default`, and MUST NOT tell the service.

### The layout

- **LAYOUT-1.** A layout is two files of a package: `layout.json` says which widgets the page has and
  in which slots, `layout.css` places the slots on the page. A slot is a container
  `data-slot="<name>"` inside a region `data-region="<name>"`.
- **LAYOUT-2.** `layout.json` MUST have the format of [Layout format 1](#layout-format-1). It holds
  only names: no markup, no address and no style.
- **LAYOUT-3.** A layout MUST be refused when it has a key the format does not have, a `format` the
  reader does not know, a name that does not match `^[a-z][a-z0-9-]{0,31}$`, the id of a widget the
  client does not have, the same widget twice in one variant and sub-screen, more than 4 levels of
  regions, more than 64 regions and slots in all, a last variant with `media`, the same column twice in one variant, `folded`
  without `column`, or a `one_of` that names a column the variant does not have.
- **LAYOUT-4.** The client MUST use the first variant whose `media` matches, or the last variant,
  which has no `media`, and MUST switch variants when the match changes.
- **LAYOUT-5.** A slot MAY hold sub-screens instead of widgets: `pairing`, shown while the client
  shows the pairing screen, and `chat`, shown otherwise. The client MUST mark the sub-screen not
  shown with `hidden` and every sub-screen with `data-screen="<name>"`.
- **LAYOUT-6.** Names from `layout.json` MUST reach the page only as values of `data-region`,
  `data-slot` and `data-widget`. The client MUST NOT put them into a selector, markup or a URL.
- **LAYOUT-7.** A slot MAY be a **column**: `column` says which one, `chats`, `chat`, `changes` or `file`. The client MUST give a column a
  title and a button that folds it, and MUST show a folded one as a strip with its title, which unfolds it. A slot without `column` never folds, so a layout
  without columns is shown as it was before there were any. Chats and the chat fold to the left, the files and the code to the right.
- **LAYOUT-8.** A column with `folded` is folded at first. `one_of` of a variant names columns of which one is unfolded at a time: unfolding one MUST
  fold the others, and at first the first one without `folded` is unfolded. The last unfolded column of the page MUST NOT be folded.
- **LAYOUT-9.** Folding MUST hide the content of the column, for a screen reader too, and MUST NOT create a widget again: typed text, the unfolded
  archive (`UI-62`) and the place of reading are kept. What the owner folded and unfolded MUST last as long as the page, also in another variant
  as far as its `one_of` allows. The client marks the slot with `data-column` and `data-folded`; the widths are in `layout.css` (`PAGE-5`).
  The button and the strip MUST work with the keyboard and say with `aria-expanded` which they are. On the pairing screen the client MUST show no strip and no button that folds.
- **LAYOUT-10.** The strip of the chat MUST carry a sign, with a text, while the chat waits for the owner's answer: to a request of the agent, to the
  question about trust or to a request to confirm a new device; the strip of the chats while another chat waits, an archived one too; the strip of the files has the number and the sign of [`VIEW-1`, `VIEW-6`](changes.md). Folding the chat hides the message
  field, so it ends a recording as [`VOICE-9`](voice-input.md) says.

### The style

- **STYLE-1.** A style is `style.css` of a package: any CSS. It MAY change every value, every hook of
  `STYLE-4` and every element of rendered content (`STYLE-5`), except what `STYLE-7` keeps.
- **STYLE-2.** The CSS of the page MUST be in cascade layers, declared first in this order:
  `base`, `widgets`, `layout`, `theme`. The client's own rules are in `base` and `widgets`;
  `layout.css` of the package is imported into `layout` and `style.css` into `theme`, so a style
  wins over a layout and both over the widgets. Files of a package MUST be written without `@layer`
  of their own: the layer is set where they are imported.
- **STYLE-3.** A widget MUST take every colour, font, size of text, radius, spacing and border from
  the shared tokens, CSS custom properties named `--cd-<name>`, and MUST NOT write such values
  itself. `base` gives every token a value; a style MAY give it another. The tokens are:

  | Token | What it is |
  |---|---|
  | `--cd-color-bg`, `--cd-color-fg` | background and text of the page |
  | `--cd-color-muted` | secondary text, such as labels and the status |
  | `--cd-color-surface` | background of buttons, fields and other surfaces above the page |
  | `--cd-color-accent` | **Send**, **Stop** and focus |
  | `--cd-color-border` | borders of fields and entries |
  | `--cd-color-allow`, `--cd-color-reject` | the two kinds of buttons of a request (`UI-12`) |
  | `--cd-color-user`, `--cd-color-notice`, `--cd-color-error` | borders of owner messages, notices and errors (`UI-19`) |
  | `--cd-color-agent` | available to custom themes for agent replies |
  | `--cd-color-warning` | borders and signs of what asks the owner to take care: a request, the question about trust, a free mode |
  | `--cd-color-recording` | the signs that the microphone is on ([`VOICE-6`, `VOICE-7`](voice-input.md)) |
  | `--cd-color-dictated-bg` | background of dictated text that the owner has not changed yet ([`VOICE-12`](voice-input.md)) |
  | `--cd-color-request-bg`, `--cd-color-trust-bg`, `--cd-color-confirm-bg` | background of a request, of the question about trust and of the warning before a free mode (`UI-41`) |
  | `--cd-color-code-bg` | the background of code |
  | `--cd-color-code-comment`, `--cd-color-code-keyword`, `--cd-color-code-string`, `--cd-color-code-number`, `--cd-color-code-name`, `--cd-color-code-property`, `--cd-color-code-meta` | the text of the kinds of highlighted pieces (`STYLE-8`) |
  | `--cd-color-code-added-bg`, `--cd-color-code-removed-bg` | the background of what a diff adds and removes |
  | `--cd-color-code-invisible-bg`, `--cd-color-code-invisible-fg` | the mark of an invisible character in code (`UI-46`), its background and its text |
  | `--cd-color-change-new`, `--cd-color-change-changed`, `--cd-color-change-deleted`, `--cd-color-change-renamed` | the name of a changed file and the mark at its icon, by what happened to it ([`VIEW-3`](changes.md)) |
  | `--cd-color-file-java`, `--cd-color-file-javascript`, `--cd-color-file-typescript`, `--cd-color-file-python`, `--cd-color-file-bash`, `--cd-color-file-json`, `--cd-color-file-yaml`, `--cd-color-file-diff`, `--cd-color-file-markdown`, `--cd-color-file-picture`, `--cd-color-file-other` | the icon of a file by its type; the last one is for settings, a link, binary and any other |
  | `--cd-font-body`, `--cd-font-mono` | the font of text and of code and details |
  | `--cd-font-size`, `--cd-line-height` | the base size of text and its line height |
  | `--cd-radius` | the radius of corners |
  | `--cd-space` | the base unit of spacing |
  | `--cd-border-width` | the width of borders |
  | `--cd-field-lines-min`, `--cd-field-lines-max` | how many lines the message field has at first, and at most (`UIPKG-9`) |

  A new token MUST be added to this table in the pull request that first uses it. `base` MUST take the
  tokens of `data-token`, the background of code and the colours of changed files and of their icons from the tokens
  that were there before, so that a package written before them stays readable, and MUST give the mark of an invisible character two
  colours of its own that are read on each other.
- **STYLE-4.** These hooks are part of the contract; a widget MUST keep them and a style MAY use
  them:

  | Hook | Where | Values |
  |---|---|---|
  | `data-widget`, `data-region`, `data-slot`, `data-screen` | widgets and the containers of the layout | names from the layout (`LAYOUT-6`) |
  | `data-state` | `status` | the state of the connection |
  | `data-role="history"` | the scrolling conversation below the pinned question | — |
  | `data-role="messages"` | the list of entries | — |
  | `data-role="older"` | the button above the entries while the timeline goes on there (`UI-25`) | — |
  | `data-role="chat-controls"`, `"chat-sort"`, `"waiting-first"` | the choices above the list of chats, the way it is sorted, the switch **Waiting for me** | — |
  | `data-role="chat-list"`, `"chats-none"` | the list of chats, the line shown while there are none | — |
  | `data-role="archive-toggle"`, `"archive-list"` | the heading of the archive, which `aria-expanded` tells to be unfolded, and the archived chats (`UI-62`) | — |
  | `data-role="chat-choice"`, `data-chat-state` | a chat in the list or in the archive; `aria-current` marks the one that is shown | the state of the chat ([`SES-8`](sessions.md)) |
  | `data-role="chat-name"` | the title of the chat that is shown (`UI-40`) | — |
  | `data-role="chat-title"`, `"chat-time"`, `"chat-mark"` | its title, the time of its last turn, the mark of its state | — |
  | `data-role="voice-level"` | the graph in that line of how loud the microphone hears, an `svg` of `rect` elements in the fill of the style | — |
  | `data-role="chat-pinned"` | the mark of a pinned chat (`UI-21`) | — |
  | `data-role="subchats"` | the subchats under their main chat (`UI-68`) | — |
  | `data-role="subchats-toggle"` | the button that folds them, which `aria-expanded` tells to be unfolded | — |
  | `data-role="subchats-mark"`, `data-chat-state` | how many subchats of a folded group wait or answer | `waiting`, `answering` |
  | `data-role="chat-subchat-of"` | the line in the row of a subchat archived alone that names its main chat (`UI-68`) | — |
  | `data-role="main-chat"` | the title of the main chat: above the conversation, in the line of `UI-67`, in the row of a subchat archived alone | — |
  | `data-role="subchat-line"`, `data-without-fork` | the line a subchat begins with (`UI-67`) | present when the agent does not know the main chat |
  | `data-role="chat-more"` | the button **⋯** in the row of a chat (`UI-60`); `aria-expanded` tells whether its menu is open | — |
  | `data-role="chat-menu"`, `"chat-menu-entry"`, `data-action` | the menu of a chat, an entry of it | `subchat`, `rename`, `pin`, `archive`, `delete` |
  | `data-role="chat-new-title"` | the field in the row while a chat is renamed (`UI-61`) | — |
  | `data-role="chats-failure"` | why a chat could not be changed (`UI-64`) | — |
  | `data-role="chat-record-left"` | that the agent keeps its record of a chat that was deleted (`UI-64`) | — |
  | `data-role="chat-delete"`, `"chat-delete-question"`, `"chat-delete-buttons"`, `"chat-delete-no"`, `"chat-delete-yes"` | the question before a chat is deleted (`UI-63`), a `dialog`: its first line, its buttons | — |
  | `data-role="chat-listening"` | the microphone in the row of a chat | — |
  | `data-role="voice"`, `data-voice-state` | the microphone button in the message field | `off`, `starting`, `waiting`, `recording`, `recognizing` |
  | `data-role="voice-cancel"` | the button that cancels a recording | — |
  | `data-role="draft-pictures"` | the pictures of the message that is being written, in the frame of the field above its text ([`PIC-4`](pictures.md)) | — |
  | `data-role="draft-picture"`, `"draft-picture-remove"` | the button with one of them that opens it, the one that takes it out | — |
  | `data-role="draft-picture-reduced"` | the line that the picture was made smaller ([`PIC-5`](pictures.md)) | — |
  | `data-role="draft-pictures-line"`, `data-refused` | the line about these pictures | present while it says why one was not taken |
  | `data-role="voice-status"`, `data-voice-kind` | the line at the field about the recording | `waiting`, `recording`, `warning`, `recognizing`, `check`, `error` |
  | `data-role="dictated"` | the text under the field that is highlighted | — |
  | `data-kind` | an entry | `user` (the owner), `agent`, `notice`, `error` |
  | `data-role="pictures"`, `"picture"` | the pictures of a message of the owner ([`PIC-7`](pictures.md)), the button with one of them or with a picture of an answer ([`PIC-28`](pictures.md)) | — |
  | `data-role="picture-problem"`, `data-problem` | the line that says why a picture of an answer is not shown | the reason ([`PIC-24`](pictures.md)) |
  | `data-broken` | the button with a picture | present while the picture could not be loaded |
  | `data-role="picture-failed"` | the text in that button that says so | — |
  | `data-role="pictures-unseen"` | the line that the agent has not seen the pictures | — |
  | `data-role="full-picture"`, `data-actual` | the window with one picture, a `dialog` | present while the picture is in its actual size |
  | `data-role="picture-buttons"`, `"picture-actual-size"` | the buttons of that window, the one that changes the size | — |
  | `data-interrupted`, `data-stopped`, `data-pending` | an answer | present or absent |
  | `data-intermediate` | a text segment before a call or request (`UI-3`) | present while intermediate |
  | `data-role="commands"` | the disclosure for all calls in one answer (`UI-14`) | — |
  | `data-running` | the command summary | present while a command is active |
  | `data-role="tool"`, `data-tool-kind`, `data-status` | a tool line in the list | kind and status, including `unfinished` at the end of an answer |
  | `data-role="tool-status"` | the status in the line of a tool call | — |
  | `data-role="adapter-message"` | a message of the adapter, apart from the line that says so ([`LANG-13`](language.md)) | — |
  | `data-role="request"`, `data-state`, `data-tool-kind` | a request | its state and kind |
  | `data-role="request-size"`, `"request-title"`, `"request-details"`, `"request-options"` | parts of a request | — |
  | `data-option-kind` | a button of a request | `allow_once`, `allow_always`, `reject_once`, `reject_always` |
  | `data-chosen` | the chosen button of a request | present or absent |
  | `data-run` | a mark in the details (`UI-12`) | the kind of the run |
  | `data-role="option-mode"` | the mode an option of a request changes to (`UI-31`) | — |
  | `data-role="code-block"` | a block of code (`UI-43`) | — |
  | `data-folded` | a block of code | present while it is folded (`UI-48`) |
  | `data-role="code-header"` | the header of a block | — |
  | `data-role="code-language"` | the list of languages in the header (`UI-44`) | — |
  | `data-role="code-copy"`, `data-copied` | **Copy** (`UI-47`) | `yes` or `no` for a moment after a press, absent otherwise |
  | `data-role="code-warning"`, `"code-warning-text"` | the sign inside **Copy** that the block has invisible characters, its explanation (`UI-46`) | — |
  | `data-role="code-fold"`, `"code-fold-arrow"` | the strip along the left edge of a long block, its arrow (`UI-48`) | — |
  | `data-role="code-more"` | the button under the code of a long block (`UI-48`) | — |
  | `data-role="code-line"` | a line of a numbered block (`UI-51`) | — |
  | `data-role="code-rest"` | the lines a folded block hides | — |
  | `data-role="invisible"` | the mark of invisible characters in code (`UI-46`) | — |
  | `data-role="code-end"` | the mark of the blank lines at the end of code (`UI-47`) | — |
  | `data-token` | a piece of highlighted code | a kind of `STYLE-8` |
  | `data-role="answer-loading"` | the line in place of an answer whose beginning is not here yet (`UI-50`) | — |
  | `data-role="more-below"` | the sign that there is more below (`STYLE-7`) | — |
  | `data-role="mode-line"`, `"mode-change"`, `"mode-label"` | the line that is always in sight, the switch in it that opens the pop-up, the mode of the chat in the switch | — |
  | `data-role="mode-keys"`, `"mode-next"` | the notes of `UI-55` and `UI-30` in that line | — |
  | `data-role="mode-popup"` | the pop-up with the list, the details of the only mode or the warning | — |
  | `data-role="new-chat-mode-line"`, `"new-chat-mode-label"`, `"new-chat-mode-change"` | the mode of new chats in the open list (`UI-32`), its label, the button that opens its list | — |
  | `data-role="mode-list"`, `data-mode` | the list of modes, a mode in it | the id of the mode |
  | `data-role="mode-choice"`, `"mode-name"`, `"mode-brief"` | the button that chooses a mode of the list, its label, a line on what it allows | — |
  | `data-role="mode-more"`, `"mode-details"`, `"mode-description"`, `"mode-properties"` | the button that unfolds the details of a mode, the details and their parts | — |
  | `data-role="mode-unavailable"` | why a mode of the list is not available | — |
  | `data-free` | the label or the button of a mode | present for a free mode |
  | `data-role="mode-confirm"`, `"mode-confirm-title"`, `"mode-warnings"`, `"mode-confirm-yes"`, `"mode-confirm-no"` | the warning before a free mode (`UI-29`) and its parts | — |
  | `data-column`, `data-folded` | a slot that is a column (`LAYOUT-7`) | `chats`, `chat`, `changes`, `file`; present while it is folded |
  | `data-role="column-head"`, `"column-title"`, `"column-fold"`, `"column-body"` | the line above a column, its title, the button that folds it, what the column holds | — |
  | `data-role="column-strip"`, `"column-sign"`, `"column-words"`, `"column-count"` | the strip of a folded column, the sign that something waits, what the strip says, the number of changed files | — |
  | `data-role="changes"`, `"change"`, `data-changes-state` | the files, the code of one | the state of [`CHG-1`](changes.md) |
  | `data-role="changes-back"`, `"changes-waiting"` | the way back to the chat where there are no columns, the line that the chat waits for an answer | — |
  | `data-role="changes-untracked"` | the checkbox of [`VIEW-9`](changes.md) | — |
  | `data-role="changes-message"` | the text in place of the tree or of the code | — |
  | `data-role="changes-tree"`, `"changes-folder"`, `"changes-file"`, `"changes-row"` | the tree, a folder and a file in it, the line of one; `aria-selected` marks the chosen file, `aria-expanded` an open folder | — |
  | `data-role="file-name"`, `"file-name-start"`, `"file-name-end"` | the name in a line of the tree, the part that gives way when there is no room for it, the end of a long one | — |
  | `data-change` | a file in the tree; a line of code | `new`, `changed`, `deleted`, `renamed`; `same`, `added`, `removed` |
  | `data-role="file-icon"`, `data-file-type` | the icon of a file | `java`, `javascript`, `typescript`, `python`, `bash`, `json`, `yaml`, `diff`, `markdown`, `picture`, `settings`, `link`, `binary`, `other` |
  | `data-role="change-code"`, `"change-part"`, `"change-line"`, `data-line` | the code of a changed file ([`VIEW-4`](changes.md)), lines of it that are shown together, a line | the number of the line |
  | `data-role="change-head"`, `"change-path"`, `"change-note"` | what is above the code: the whole path of the file, and what the code alone does not say | — |
  | `data-role="change-says"`, `"change-more"` | the words for a screen reader before added, removed and unchanged lines, the button that shows folded lines | — |
  | `data-role="change-mark"`, `"change-sign"`, `"old-path"`, `"changes-executable"` | the mark at the corner of the icon, the sign in it, the path before a rename, the line that the right to run changed | — |
  | `data-role="changes-hidden"`, `"changes-nested"`, `"recent-sign"`, `"recent-list"` | the line about what is not shown, the nested repositories in it, a `details`, the sign of recent changes, the list it opens ([`VIEW-6`](changes.md)) | — |
  | `data-role="file-path"`, `"file-note"`, `"file-code"`, `"file-line"`, `"file-fold"` | the path above the code, a note about the content, the code, a line of it, the button of a folded part | — |

  The look of a kind of entry MUST come only from `data-kind`, so that a style can show the owner's
  texts and the agent's answers differently.
- **STYLE-5.** Rendered content of an answer or of the owner's text — when the client renders
  Markdown — MUST be plain semantic elements inside the text of the entry: `p`, `strong`, `em`, `code`, `pre`, `ul`, `ol`,
  `li`, `h1`–`h6`, `a`, `blockquote`, `table` and its parts, `hr`. They MUST carry no class, no
  `style` and no attribute of their own look, so that what a construct looks like — what "bold" is,
  how a code block or a list item looks — is decided by the style alone. An `a` has only its `href`,
  `target` and `rel`: a link opens in a new tab, which MUST get no access to the page. A fenced
  block of code is one exception: the client builds around its `pre` and `code` the header and the
  buttons of `UI-43`–`UI-48`, and inside `code` a `span` for each highlighted piece, each mark, each
  numbered line (`UI-51`) and the part that is folded. A picture of an answer and the reason why one is not shown
  ([`MD-22`](markdown.md)) are the other exception: a `button` with an `img`, and a `span`, which
  the word **Picture** in the place of an image has too. These elements carry the
  hooks of `STYLE-4` and what a screen reader needs, and
  still no class and no `style`. The rules
  by which the text becomes these elements are in [The Markdown of the chat](markdown.md).
- **STYLE-6.** The client MUST render one dialect of Markdown, the same for every agent, so that
  a style applies alike to the answers of any agent. Forms that only one agent uses, such as its own
  way of pointing at a file, are converted to that dialect by the agent's adapter before the text
  reaches the client. The dialect is specified in [The Markdown of the chat](markdown.md), and the
  duty of the adapter in [The answer](agent-adapters.md#the-answer).
- **STYLE-7.** When the list of modes or the question about trust scrolls on its own, the client MUST show a sign at its
  lower edge as long as there is more below, also where the browser hides its scroll bar. The rules that show the sign
  MUST be in `base` and win over the layout and the style, so that a package does not hide it by accident.
- **STYLE-8.** A highlighted piece of code MUST carry in `data-token` one of these kinds and nothing else about
  its look: `comment`, `keyword`, `string`, `number`, `name` (functions, classes and types), `property` (keys and
  attributes), `meta` (annotations, directives and the `@@` lines of a diff), `added`, `removed`. The kinds
  are the client's own: the client maps what its highlighter says to them and shows anything else as plain
  code, so that a new language or another highlighter changes no package.

### Packages on the service

- **UIPKG-1.** The owner MAY keep UI packages in the folder `ui/` of the data directory
  ([`FILE-1`](owner-commands.md)), one package in each subfolder. The service MUST NOT create or
  change that folder or its files.
- **UIPKG-2.** At start, the service MUST choose the active package: `ui/current/` when it exists,
  otherwise the only subfolder of `ui/`, otherwise the built-in package `default`. A subfolder that
  is a symbolic link MUST NOT be chosen. When `ui/` has several subfolders and no `current`, the
  service MUST use `default` and write a WARNING. A change of the active folder takes effect at the
  next start; a change of the files of the active package, at the next request for them.
- **UIPKG-3.** The service MUST write an INFO entry with the name of the active package, or that the
  built-in package is used, at start.
- **UIPKG-4.** `GET /ui/<path>` MUST answer with the file `<path>` of the active package when the
  request carries the key of a device paired on that address ([`KEY-2`](pairing.md)), and with the
  file `<path>` of `default` otherwise.
- **UIPKG-5.** The service MUST answer `404` when `<path>`, decoded once, has an empty segment, `.`
  or `..`, a backslash, an encoded `/` or `\`, or `;`; when any part of the path inside the package
  is a symbolic link; and when the file is larger than 4 MiB. A symbolic link and a file that is too
  large MUST be written as a WARNING.
- **UIPKG-6.** A directory under `/ui/` MUST be answered with `403` and no listing, as `HTTP-2` says
  for `/assets/`.
- **UIPKG-7.** The service MUST set `Content-Type` by the extension of the file: `.css`
  `text/css`, `.json` `application/json`, `.woff2` `font/woff2`, `.woff` `font/woff`, `.ttf`
  `font/ttf`, `.otf` `font/otf`, `.png` `image/png`, `.jpg` and `.jpeg` `image/jpeg`, `.gif`
  `image/gif`, `.webp` `image/webp`, `.avif` `image/avif`, `.ico` `image/x-icon`; any other file
  `application/octet-stream`. Every answer under `/ui/` MUST carry `Cache-Control: no-store` and
  the headers of [`HTTP-3`](conversation.md).
- **UIPKG-8.** Whenever it serves a file of the owner's package, the service MUST check
  `layout.json` of that package against `LAYOUT-2` and `LAYOUT-3`. When the check fails, it MUST
  serve the file from `default` instead, so that a layout and a style of different packages are
  never mixed, and write a WARNING with the package, the file and the reason, without the content
  of the file.
- **UIPKG-9.** `default` MUST look like a usual desktop chat. It MUST give the page a column on the left with
  **New chat** and the list of chats under it, the archive with its own fold inside; a line above the conversation with the title of the chat
  (`UI-40`) and the state of the connection; the conversation, which scrolls on its own; and at the bottom the
  message field and the mode of the chat under it: small muted text at the right edge, underlined for a free mode,
  with the notes about it on the same line while they fit. The list of modes opens over the conversation, above
  everything at the bottom. The field MUST have one line at first, grow with its text to
  five and then scroll, where the browser can size a field by its text; both numbers are tokens. The
  microphone, **Send** and **Stop** MUST be icons inside the field at its lower right, with their names for a
  screen reader and as a tooltip; the line about a recording is directly above the field. What is at the bottom MUST NOT take more than half of the height of the window: the question about
  trust scrolls, the field does not; the pictures in it scroll when there are many. From 48rem on the page MUST have
  the columns of `LAYOUT-7`, in the order chats, chat, files, code, each of which scrolls on its own. From 70rem on only the code is folded at first.
  Below that the chat has one of the other three beside it (`one_of`), at first the files. In a window narrower than 48rem the list of chats MUST be above the
  conversation, limited in height, and scroll on its own, and `changes-button` MUST be in the line above the conversation. In both the list MUST stay in
  sight while the conversation is scrolled, unless the owner folded it. The owner's texts MUST be on the right, as wide as they need, and the answers take the whole
  width of the conversation. The pairing screen shows the name of the application.
- **UIPKG-10.** The colours of `default` MUST be those of Solarized Dark, on every screen, with shades of them for the
  backgrounds of `UI-41`, of added and removed lines and of the mark of an invisible character, and lighter shades
  for code where a colour of Solarized is too dark to read. Every colour of the text of code MUST have a contrast
  of at least 4.5 to 1 with its background, and the mark of an invisible character MUST have a colour that no kind
  of `STYLE-8` has. They MUST be in its `style.css`, not in `base`, so that a package written before keeps
  its look.

## Messages

### Layout format 1

`layout.json` is one JSON object. The machine-readable schema is
[`protocol/schema/ui-layout.schema.json`](../protocol/schema/ui-layout.schema.json); the limits of `LAYOUT-3`
that a schema does not express are checked by the reader. This table is the format in short.

| Key | Where | Value |
|---|---|---|
| `format` | the object | `1` |
| `variants` | the object | a list of 1 to 8 variants |
| `media` | a variant | a media query; absent in the last variant |
| `root` | a variant | a region |
| `one_of` | a variant | a list of 2 to 4 columns of which one is unfolded at a time (`LAYOUT-8`); may be absent |
| `region` | a region | its name |
| `slots` | a region | a list of slots |
| `slot` | a slot | its name |
| `column` | a slot | `chats`, `chat`, `changes` or `file` (`LAYOUT-7`); may be absent |
| `folded` | a slot with `column` | `true` when it is folded at first; may be absent |
| `widgets` | a slot | a list of ids of widgets (`PAGE-2`) |
| `regions` | a slot | a list of regions inside the slot |
| `screens` | a slot | an object with `pairing` and `chat`, each a list of ids of widgets |

A slot has exactly one of `widgets`, `regions` and `screens`. An example with a wide and a narrow
variant:

```json
{
  "format": 1,
  "variants": [
    {
      "media": "(min-width: 48rem)",
      "root": {
        "region": "app",
        "slots": [
          { "slot": "head", "widgets": ["title", "status", "new-chat"] },
          { "slot": "main", "screens": { "pairing": ["pairing"], "chat": ["conversation", "mode", "composer"] } }
        ]
      }
    },
    {
      "root": {
        "region": "app",
        "slots": [
          { "slot": "main", "screens": { "pairing": ["pairing"], "chat": ["status", "conversation", "mode", "composer"] } }
        ]
      }
    }
  ]
}
```

And the `layout.css` that places its slots:

```css
[data-region="app"] {
  display: grid;
  grid-template-areas: "head" "main";
}
[data-slot="head"] { grid-area: head; display: flex; gap: var(--cd-space); }
[data-slot="main"] { grid-area: main; }
```

A variant with columns, as the one of `default` for a window of medium width; the slot of the chat holds a region of its own:

```json
{
  "media": "(min-width: 48rem)",
  "one_of": ["chats", "changes", "file"],
  "root": {
    "region": "app",
    "slots": [
      { "slot": "side", "column": "chats", "folded": true, "widgets": ["new-chat", "chat-list"] },
      { "slot": "talk", "column": "chat", "regions": [
        { "region": "talk", "slots": [
          { "slot": "head", "screens": { "pairing": ["title", "status"], "chat": ["chat-name", "status"] } },
          { "slot": "main", "screens": { "pairing": ["pairing"], "chat": ["pairing-request", "conversation"] } },
          { "slot": "foot", "widgets": ["composer", "mode"] }
        ] }
      ] },
      { "slot": "files", "column": "changes", "widgets": ["changes"] },
      { "slot": "code", "column": "file", "folded": true, "widgets": ["change"] }
    ]
  }
}
```

### Files of a package

| File | What it is | Needed |
|---|---|---|
| `layout.json` | the structure of the page | yes; without it the package is not valid |
| `layout.css` | where the slots are | no |
| `style.css` | the look | no |
| any other file | fonts, icons and pictures that the CSS files use by relative URL | no |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `STYLE-4`, for the hooks of subchats (`main-chat` outside the list, `subchat-line`, the action `subchat`) | The client shows subchats only in the list. | #266 |
| `PAGE-2`, `STYLE-4`, `UIPKG-9` | There is no widget `changes-button`, so `default` shows no changes in a window narrower than 48rem. | #209 |
