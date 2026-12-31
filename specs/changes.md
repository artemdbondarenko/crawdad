# The changes in the working folder

While working with the agent, the owner sees next to the chat which files of the working folder differ from the
last commit, and what differs in each of them. In a wide window these are two columns of the page, the files and the code of one
file; on a phone they are a panel over the chat. **The panel** below means both. It only shows: nothing in it changes a file or the
repository. Why it is built this way is in
[ADR-0028](../docs/adr/0028-changes-of-the-working-folder.md).

Areas of this file: `CHG` (what the service counts and gives), `VIEW` (what the client shows).

Words used here:

- The **repository** is the git repository the working folder is in, and its **root** is the folder with `.git`. The
  working folder ([`ADAPTER-12`](agent-adapters.md)) is the root or a folder below it.
- A **count** is one comparison of the working folder with the last commit. Its result is a **revision**, with a name
  of its own.
- A file is **not in git** when it is not in the last commit and git does not track it: nobody ran `git add` for it.
- The **rules** are the files that tell git what to ignore: every `.gitignore` git reads for the working folder,
  `info/exclude` of the repository, and the **global rules**, the file of the owner's own configuration of git that
  holds for every repository (`core.excludesFile`).

## What this protects against

- **Programs of the repository.** The configuration, the attributes and the hooks of a repository can make git run
  programs, and the agent can write them. The service runs outside the sandbox of the agent, so it never lets
  them take effect (`CHG-3`).
- **Another repository.** A `.git` that was forged to lead to a repository elsewhere, or that another user of the OS put into a
  folder above, is refused (`CHG-2`).
- **Files outside the working folder.** The service opens the files itself, never through a link and never by a path
  a client sent (`CHG-5`, `CHG-12`).
- **The keys of devices and the data of the service** (`CHG-6`), and a home folder as a whole (`CHG-1`).
- **A repository made to exhaust the machine.** The time, the memory and the disk of a count are bounded, and a count
  that did not succeed never leaves an old number in place (`CHG-9`, `CHG-10`).
- **A file name that reads as another one** (`VIEW-5`).
- **Reading nobody hears of.** The log says which device read how many files (`CHG-14`).

Not protected against:

- **An agent that hides a change on purpose.** The panel is not a check of the agent. An agent that can write to the
  repository can commit, forge the times git keeps in its index or replace an object. One `git add` with a filter of its own,
  or with `ident` or ends of lines in the attributes, is enough for git, and so for the panel, to take a changed file as unchanged. It can
  create a repository of its own in the folder and commit there, and the panel compares with that one. It can take away the right to read a new folder; it can put a change into a folder
  that is ignored as a whole or into a nested repository, or wait until the sign of `CHG-8` goes out. The panel says
  what it does not show (`CHG-7`) and which rules or repository changed lately (`CHG-8`); these are hints.
- **Objects of another repository that the `.git` of the folder borrows** (`objects/info/alternates`), as clones with `--shared` do. Whoever
  writes to `.git` can make the last commit of a repository elsewhere show up as deleted files, for a paired device to read.
- **A paired device.** Whoever holds its key can read every changed file of the folder, also one that looks like a secret.
- **Errors of git itself.** The service gives git the index and the objects of the repository to read, as the owner does with
  every command of git there.

## Scenarios

### S-CHG-1. The agent changes files

Covers: `CHG-1`, `CHG-4`, `CHG-11`, `CHG-12`, `VIEW-1`–`VIEW-4`, `VIEW-7`.

1. The working folder is trusted and has no changes. In a wide window the column of files says so, and the code is a strip at the right edge.
2. The owner asks the agent for a change. The agent edits `src/app.ts` and creates `src/util.ts` with a command. After each
   tool call the number at the title of the column is up to date; at the end it is 2.
3. The tree shows `app.ts` as changed and `util.ts` as new under `src`.
4. The owner chooses `app.ts`. The column of the code unfolds beside the chat. Its code is shown with colours, the added and the removed lines are marked, and the long
   part between them is folded.

```
service → {"type":"changes.changed","revision":"r7","state":"ready","files":2,"untracked":1,"hidden_files":3,"hidden_folders":1,"closed_folders":0,"nested":0,"recent":0}
client  → {"type":"changes.watch","open":true}
client  → {"type":"changes.list","revision":"r7"}
service → {"type":"changes.page","revision":"r7","entries":[{"kind":"file","file_id":"f1","path":"src/app.ts","change":"changed","content":"text"},{"kind":"file","file_id":"f2","path":"src/util.ts","change":"new","untracked":true,"content":"text"}],"next_cursor":null}
client  → {"type":"changes.file","revision":"r7","file_id":"f1"}
service → {"type":"changes.file.page","revision":"r7","file_id":"f1","lines":[{"change":"same","text":"import { x } from \"./x\";"},{"change":"removed","text":"run(1);"},{"change":"added","text":"run(2);"}],"next_cursor":null}
```

### S-CHG-2. A commit

Covers: `CHG-4`, `VIEW-3`.

The panel is open and shows two files. The agent commits them. After the tool call the panel says **No changes since the
last commit**, and the number is gone.

### S-CHG-3. A folder that hides itself

Covers: `CHG-7`, `CHG-8`, `VIEW-6`.

1. The agent creates `tools/` with `tools/run.sh` and `tools/.gitignore`, whose one line is `*`. Git ignores all of the folder, the
   `.gitignore` included.
2. The tree does not show the folder. The line under the tree says that the rules of git hide two more files than before,
   and has a sign.
3. The owner presses the sign: **tools/.gitignore**, with the time it changed. An hour later the sign is gone.

### S-CHG-4. The panel cannot work

Covers: `CHG-1`, `CHG-2`, `VIEW-3`.

1. The service is started in the home folder. The panel says that it does not work in the home folder, and why; the
   service runs no git.
2. Started in a folder without a repository, the panel says so. The owner runs `git init` there; the next count shows
   every file as new.

### S-CHG-5. The owner reads while the agent works

Covers: `CHG-4`, `CHG-12`, `VIEW-7`.

The owner reads the middle of a changed file. The agent adds twenty lines above that place. The panel shows the new
content, and the line the owner was reading stays where it was on the screen.

### S-CHG-6. A repository that stops git

Covers: `CHG-9`, `CHG-10`, `VIEW-3`.

A named pipe lies in the folder under the name `.gitignore`. Git waits for it until the time of the count is over. The
panel says that the count took too long and shows no number, and the chat works as before.

### S-CHG-7. A phone

Covers: `VIEW-8`.

On a phone the owner presses the button. The panel takes the place of the conversation; the message field stays below it.
The agent asks for approval; the panel says so next to **Back to the chat**. The owner goes back and answers.

### S-CHG-8. Files that are not in git

Covers: `CHG-7`, `VIEW-9`.

1. The agent changes `src/app.ts` and creates `notes.txt`. The number is 2.
2. The owner takes the tick off **Show files that are not in git**. `notes.txt` is gone from the tree, the number is 1, and the line
   under the tree says that one file that is not in git is not shown.
3. The agent runs `git add notes.txt`. The file is shown as new again, and the number is 2.

### S-CHG-9. Another repository

Covers: `CHG-8`, `VIEW-6`.

The owner lets the agent delete `.git`, run `git init` and commit everything. The tree is empty, but the sign is there: the
repository of this folder was replaced, and when.

### S-CHG-10. Folded columns

Covers: `VIEW-1`, `VIEW-2`, `LAYOUT-9` and `LAYOUT-10` of [The client page](client-ui.md).

The owner folds the chats and the chat to read a file, with half a message typed. The agent asks for approval; the strip of the chat
gets a sign that it waits. The owner unfolds the chat, answers, and goes on with the message, which is still in the field.

## Requirements

### The count

- **CHG-1.** The service MUST compare the working folder with the last commit of its repository, whoever made a change
  and whether it is staged or not. Without a commit every file is new. While it cannot, it MUST say why in `state`:

  | `state` | When |
  |---|---|
  | `home_folder` | the working folder is the home folder of the OS user, or holds it |
  | `untrusted` | the owner does not trust the working folder ([`TRUST-1`](folder-trust.md)) |
  | `no_git` | there is no git on the machine of the service, or it is older than the documentation names; that one MUST obey the ban on fetching missing objects (`CHG-3`) |
  | `no_repository` | neither the working folder nor a folder above it has a `.git`, or the rules of a larger repository hide the whole working folder and nothing in it is tracked |
  | `foreign_repository` | the `.git` leads to a place that `CHG-2` does not accept, or belongs to another user of the OS |
  | `unreadable` | the repository cannot be read |
  | `too_slow` | the time of `CHG-9` ran out |
  | `counting` | the first count is under way |
  | `ready` | the count succeeded |

  The first of these that holds, in this order, is the one it says. In the states `home_folder` and `untrusted` the service MUST
  NOT run git and MUST NOT read the folder for the panel.
- **CHG-2.** The repository MUST be that of the nearest `.git`, from the working folder upwards. It MUST be a directory, or the
  `.git` file of a linked worktree. The entry of that worktree MUST lie directly in the `worktrees` folder of the main repository it
  names, and MUST name this very file: an entry anywhere else is a forged one. A symbolic link and any other file
  MUST NOT be followed. A `.git` directory that holds a `commondir`, or whose `objects` is a symbolic link, leads to another place too.
  The folder with the `.git`, the `.git`, the entry and the main repository MUST belong to the OS user of the service, as git
  itself asks: once git is told where the repository is, it no longer checks this. The service MUST tell git which repository it found, so that git never looks for another one. Only
  changes inside the working folder are counted and given, also when the repository is larger.
- **CHG-3.** A count and the reading of a file MUST NOT run a program that the repository, its configuration, its attributes, its
  hooks or a repository nested in it name, MUST NOT use the network, also when an object is missing in a partial clone, and MUST NOT change the repository, its index or its
  locks. The program git itself MUST be found in the `PATH` of the service by an absolute path outside the working folder.
  Every new way of calling git MUST be tested with a repository that tries to run programs in each of these ways.
- **CHG-4.** The service MUST count when the first client connects, after every tool call and every answer that ended, when the
  folder becomes trusted, and, while a client shows the files or the code to the owner (`changes.watch`), also from time to time, so that changes
  made by the owner show up. Without a client it MUST NOT count. One count MUST be under way at a time for all clients; events
  that come during it cause one more after it.
- **CHG-5.** The service MUST read the content of files itself, starting from the root, without following a symbolic link in any
  part of the path and without waiting for a file that is not a regular one. Git MUST get contents, never a path to
  open for its output. A symbolic link is a file whose content is its target as text. A file that is neither a regular file
  nor a link is not listed. A changed file that is there but cannot be opened MUST be listed as `not_read`, never left out and never told as deleted.
  The content is compared as it is on the disk: no conversion that attributes or the configuration ask for is applied. A
  file that has not changed since git put it into the index is not read. A path in the index or in the last commit that
  has an empty part, `.`, `..` or `.git` in it MUST make the count fail as `unreadable`: git makes no such path itself.
- **CHG-6.** The places of [`ADAPTER-45`](agent-adapters.md) MUST NOT be read or listed when the working folder holds one of them or lies in one; the real
  paths of both are compared.
- **CHG-7.** The files the rules hide MUST NOT be listed. Every other file that differs MUST be, also one that looks like a secret
  and one that is marked in the index of git as unchanged. A file in the place where the last commit has a submodule
  is a new file. The service MUST tell what the list does not show:
  - how many files, and how many folders as a whole, the rules hide. A folder that is hidden as a whole counts as one
    folder, and its content is neither read nor counted;
  - the submodules and the repositories nested in the folder, by their paths. The service does not look into them;
  - how many folders git could not open. Their paths are not told;
  - how many changed files are past the limit of `CHG-9`. The files that are not in git are the first to be left out.

  It MUST also tell which files are not in git, and how many there are. A renamed file is not one of them, also when git does not
  track its new path: it was in git under the old one.

  Global rules hold as they do for the owner's own git. A file of rules that only the configuration of the repository names
  MUST NOT hide anything: its files are listed.
- **CHG-8.** The service MUST tell which files of rules changed within the last hour: every `.gitignore` that the count read,
  also one that is itself hidden, those of the folders between the root and the working folder, `info/exclude` and the file
  of the global rules. The time is that of the last change of the file's status (`ctime`), which cannot be set back by a program
  as the time of its content can, or the time when the service first saw this very file (its inode) at that path, when that is later and not
  in the first count: a folder moved into the place of another brings rules with an old time. A file of rules that the count before had and
  this one does not have counts as changed now, since its exceptions are gone with it. The file of the global rules is the owner's
  own choice and may be reached through a link; the time is that of the file behind it. A time in the future counts as now. When the hour of a file is over, the service MUST tell the
  clients without waiting for a change. A changed rule is told also when it hides nothing, and after a `git pull` or a
  change of the branch.

  In the same way and for the same hour the service MUST tell that the folder got another repository: another `.git`, by its path or its
  inode, than the count before found, or one where there was none. The time is that of the count that saw it. The service does not know
  the repository from before its start, so the first count tells nothing, and a restart ends this sign.
- **CHG-9.** These limits hold:

  | What | Limit | Past it |
  |---|---|---|
  | one count, from its start to its end, waiting for files included | 10 seconds | git is ended; `too_slow` |
  | reading one file for a client | 5 seconds | `error` with `change_unavailable` |
  | files in the list; nested repositories; recent changes (`CHG-8`), newest first | 2,000 of each | only their number |
  | the content of a file, on the disk or in the last commit | 1 MiB, 20,000 lines | listed as `too_large`, not read |
  | contents read in one count | 64 MiB | listed as `not_read` |
  | a path in the index or in the last commit | 4,096 bytes, as long as the system takes | `unreadable` |
  | the index of the repository, with its shared part | 128 MiB together | `unreadable` |
  | the memory of one git process, files it maps left out | 1 GiB | `unreadable` |
  | what git prints in one count | 64 MiB | `unreadable` |
  | a file of rules outside the folders, `.git` and what it names | 1 MiB | `unreadable` |
  | the search for renamed files | 300 deleted and 300 new ones | only files with the same content are found |
  | the time between two counts | at least the time the last one took; from time to time (`CHG-4`) at least 3 seconds and ten times what the last one took; after two counts in a row that did not succeed, ten times always | — |
- **CHG-10.** A count that did not succeed MUST replace the result of the one before it: the service MUST NOT keep telling an old
  number or an old list as if it were current.

### What a client gets

- **CHG-11.** After `service.ready` the service MUST send `changes.changed`, and again to every connection whenever a count ended
  with another result, and only then. It holds numbers only, never a path. `recent` is told in every state in which
  the service looked at the folder; the other numbers are 0 unless the state is `ready`. `revision` is `null` when there is nothing to list:
  the state is not `ready` and `recent` is 0.
- **CHG-12.** The name of a revision MUST NOT be given twice, also not after the service started again. `changes.list` MUST be answered with a page of the [entries](#entry) of that revision, and `changes.file` with a page of
  the lines of one file, named by its `file_id` in that revision. A client never names a path. The lines MUST come from
  what the count read, so that all pages are of one content, also when the file has changed since. The service MUST keep the
  current revision and the one before it; for any other it MUST answer with `error` and `unknown_revision`. A page MUST fit
  [`MSG-1`](conversation.md). A line that does not fit is given in parts.
- **CHG-13.** The service MUST answer `changes.list` and `changes.file` only while the working folder is trusted and only to an
  active device ([`MSG-14`](conversation.md)). It MUST prepare one file at a time for a connection; a new `changes.file` ends
  the one before.
- **CHG-14.** The log MUST hold no path, no content and no output of git. It MUST say which device read files of the panel and how
  many, and why a count did not succeed ([`LOG-11`](service-log.md)).
- **CHG-15.** What a count keeps on the disk, the contents of changed files among it, MUST be in the data directory
  ([`FILE-3`, `FILE-4`](owner-commands.md)), MUST NOT grow over 256 MiB and MUST be deleted when the service starts, when
  it stops and when the owner takes trust in the folder back. A content that neither of the two kept revisions needs MUST be deleted.

### The panel

- **VIEW-1.** The widget `changes` shows the files and the widget `change` the code of the chosen one. In a layout with columns
  ([`LAYOUT-7`](client-ui.md)) the number of changed files MUST be at the title of the column of files and on its strip. The column of the
  code MUST be unfolded when the owner chooses a file; until then its strip looks inactive and does nothing when it is pressed. Where the
  layout gives `changes` no column, it is shown only after the owner opened it with the widget `changes-button`, which carries the number too;
  when the layout has no `changes`, that button MUST NOT be shown. In a state other than `ready`, and when there are no changes, no
  number is shown. The number is the whole one, also past the limit of the list.
- **VIEW-2.** The chat stays usable next to the panel: updating it, folding or unfolding a column other than the chat MUST NOT move the
  focus out of the message field, change its text or scroll the conversation. The client tells the service with `changes.watch` whether the
  owner can see the files or the code: one of them is unfolded or open, and the page is in sight.
- **VIEW-3.** The panel MUST show a tree of the changed files by their folders. A folder with one folder as its only content is one line
  with it. Each file MUST have an icon that says of what type it is, by its name: Java,
  JavaScript, TypeScript, Python, Bash, JSON, YAML, Diff, Markdown, a picture, settings, a link, binary, or any other. A mark at the corner of
  the icon and the colour of the name MUST say what happened to it: a plus and green for a new file, a dot and yellow for a changed one,
  a minus, red and a line through the name for a deleted one, an arrow and blue for a renamed one. The type and the change MUST be said to a screen
  reader in words. A renamed file also shows its path before. The icons are drawn for Crawdad. A changed right to run is shown too. In place of the tree the
  panel MUST say:

  | State | Text |
  |---|---|
  | `ready`, no files | **No changes since the last commit** |
  | `home_folder` | **The panel does not work in the home folder.** with why: **Any paired device could read all of your files here, such as your keys.** and **Start Crawdad in the folder of a project.** |
  | `untrusted` | **Changes are shown once you trust this folder.** |
  | `no_git` | **Git was not found on the machine of the service.** |
  | `no_repository` | **This folder has no git repository, so there is nothing to compare with.** |
  | `foreign_repository` | **The .git of this folder leads to another place or belongs to another user, so the panel does not read it.** |
  | `unreadable` | **The repository could not be read.** |
  | `too_slow` | **Counting the changes took too long. Crawdad tries again later.** |
  | `counting` | **Counting the changes…** |
- **VIEW-4.** Choosing a file MUST show its code: the old and the new lines in one text, the added and the removed ones marked by a
  background, a sign and a text for a screen reader, with the number each line has in the new file, or in the old one when it was
  removed. A deleted file shows its last content as removed, a new one all of its lines as added.
  - The languages, the kinds of pieces and the colours MUST be those of the blocks of code in the chat
    ([Languages of code](conversation.md#languages-of-code), [`STYLE-8`](client-ui.md)). The language is the one whose names in
    that table hold the extension of the file, without regard to case; a file without such an extension is plain code. It is not
    guessed.
  - Highlighting MUST NOT keep the page from answering or hold back the text, and MUST be given up after 2 seconds; the code
    then stays plain. The code also stays plain when its colours would take more than 50,000 pieces. Long code, and code with many
    marks of invisible characters, MUST be put on the page in parts, with room for the owner's input in between.
    The limits of `UI-45` are those of the chat and do not hold here.
  - Invisible characters MUST be shown as `UI-46` says, control characters too. Long lines wrap. The numbers and the signs of
    the lines are not in what the owner selects and copies.
  - More than 10 unchanged lines in a row MUST be folded but for the 3 next to a change, with a button that says how many
    lines it shows.
  - A file without lines to show says why: binary, with its size; too large; not read; a link; or that only the ends of
    lines, `LF` against `CRLF`, or only the right to run differ. A content that is not UTF-8 is shown with a note that some bytes could not be read.
- **VIEW-5.** Paths and contents are text ([`UI-11`](conversation.md)). In a path, the client MUST show invisible characters as the marks of
  `UI-46`, a tab, a line break and the bytes the service escaped as such marks too, so that two different names never look the same for that
  reason. A path that is too long for the tree is shortened in the middle, never at its end, and is shown whole above the code.
- **VIEW-6.** Under the tree the panel MUST say how many files and folders the rules of git hide, how many changed files are not
  listed, how many folders git could not open, and how many nested repositories it does not look into, and which. While `recent` is not zero, that line MUST carry a sign.
  Choosing the sign MUST show each of these files of rules, and that the repository was replaced, with the time, and that it is a hint: rules
  also change after a pull, a clone or a change of the branch. The line and the sign MUST be shown when there are no changes too, and the sign also when
  a state of `CHG-1` is said in place of the tree. The sign MUST also be on the strip of the folded files and on `changes-button`.
- **VIEW-7.** When a new revision comes while the panel is open, the client MUST show it without a press. The chosen file, the
  folders the owner closed and the parts the owner unfolded MUST stay; the first line of code in sight MUST stay at its place on
  the screen, or the nearest line that is still there. While the connection is lost, what was shown last stays. The chosen file stays chosen when the
  owner goes to another chat. When the chosen file no longer differs, the panel MUST say so in its place
  and keep the tree. When a revision is gone, the client MUST ask for the current one.
- **VIEW-8.** Where the layout has no columns, as in the narrow window of `default` ([`UIPKG-9`](client-ui.md)), the open panel MUST take the
  place of the conversation, with **Back to the chat** at its top; the message field stays in sight ([`UI-42`](conversation.md)), and sending a
  message does not close the panel. The tree and the code are shown one at a time, with a way back to the tree. While the chat waits for the owner's
  answer to a request, the panel MUST say so next to **Back to the chat**. Going back MUST show the conversation where it was.
- **VIEW-9.** Above the tree the panel MUST have the checkbox **Show files that are not in git**, on when the page is loaded. While it is off, these
  files MUST NOT be in the tree or in the number, and the line of `VIEW-6` MUST say how many are not shown for this reason. When no other
  file changed, the panel MUST say that no file in git has changes instead of **No changes since the last commit**. The code of a file that
  was chosen before stays until another one is chosen. The choice lasts as long as the page.

## Messages

The exact format of each message is the JSON Schema
[`protocol/schema/crawdad-protocol.schema.json`](../protocol/schema/crawdad-protocol.schema.json).

| `type` | Direction | Fields besides `type` | Meaning |
|---|---|---|---|
| `"changes.changed"` | service → client | `revision` (string or `null`), `state` (`CHG-1`), `files`, `untracked`, `hidden_files`, `hidden_folders`, `closed_folders` (those git could not open), `nested`, `recent` (numbers) | the result of the last count (`CHG-11`) |
| `"changes.watch"` | client → service | `open` (boolean) | whether the owner can see the files or the code (`VIEW-2`); `false` at first (`CHG-4`) |
| `"changes.list"` | client → service | `revision`, `cursor` (may be absent) | ask for a page of the entries |
| `"changes.page"` | service → client | `revision`, `entries` ([entries](#entry)), `next_cursor` (string or `null`) | files by path, then nested repositories, then recent changes, newest first |
| `"changes.file"` | client → service | `revision`, `file_id`, `cursor` (may be absent) | ask for a page of the lines of a file |
| `"changes.file.page"` | service → client | `revision`, `file_id`, `lines` ([lines](#line)), `next_cursor` (string or `null`) | the lines in their order |

`files` holds every changed file, also those past the limit of the list, and `untracked` those of them that are not in git.

Two codes of `error` ([Codes of errors](conversation.md#codes-of-errors)) belong to these messages:

| `code` | When |
|---|---|
| `unknown_revision` | the service does not have this revision, or no such file in it (`CHG-12`) |
| `change_unavailable` | the lines of this file cannot be given ([Entry](#entry), `CHG-9`) |

### Entry

| Field | Value |
|---|---|
| `kind` | `file`, `nested` or `recent` |
| `path` | relative to the working folder; for a file of rules above it, it starts with `../`; `null` for the global rules and for a repository. A byte that is not UTF-8 is written as `\x` and two digits, and then a backslash is doubled |
| `escaped` | `true` when `path` or `old_path` is written that way; absent otherwise |
| `file_id` | for `file`: its name in this revision |
| `change` | for `file`: `new`, `changed`, `deleted` or `renamed` |
| `untracked` | for `file`: `true` when it is not in git; absent otherwise |
| `old_path` | for `renamed` |
| `content` | for `file`: `text`, `link`, `binary` (it holds a zero byte), `too_large`, `not_read` or `line_ends` (lines differ only in ending with `LF` or `CRLF`; a `CR` anywhere else is a change of the text) |
| `size` | for `file`, unless deleted: its bytes |
| `executable` | for `file`: `added` or `removed`, when the right to run changed |
| `lossy` | for `file`: `true` when the content is not UTF-8 |
| `what` | for `recent`: `gitignore`, `exclude`, `global` or `repository` |
| `changed_at` | for `recent`: time, RFC 3339 (`CHG-8`) |

`changes.file` is answered for `text`, `link` and `line_ends`; for any other content with `error` and `change_unavailable`.

### Line

| Field | Value |
|---|---|
| `change` | `same`, `added` or `removed` |
| `text` | the line without its end |
| `more` | `true` when the next entry goes on with the same line; absent otherwise |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `VIEW-1`, `VIEW-2`, `VIEW-4`, `VIEW-7`, `VIEW-8` | There is the widget `changes` with the tree of the files, for a UI package to place, but `default` does not place it. The code of a chosen file is not shown: there is no widget `change` and no `changes-button`. While the widget is in the page, the service is told that the owner sees the files, folded or not. | [#209](https://github.com/artemdbondarenko/crawdad/issues/209) |
| `VIEW-6`, `VIEW-9` | The sign of recent changes and the number of changed files are not on the strip of the folded files. | [#209](https://github.com/artemdbondarenko/crawdad/issues/209) |
