# ADR-0028: The service compares the working folder in a git directory of its own, and the page shows the changes in columns that fold

- **Status:** Accepted
- **Date:** 2026-12-30
- **Refines:** decision 3 of [ADR-0002](0002-service-and-thin-clients.md), decision 3 of
  [ADR-0010](0010-client-ui-widgets-layouts-styles.md), decision 6 of [ADR-0018](0018-code-highlighting.md)

## Context

[Issue #209](https://github.com/artemdbondarenko/crawdad/issues/209) asks to show, next to the chat, the files that
differ from the last commit and the code of each. The events of an agent do not give this: a command that changes files comes
as its text, without the files. So the service has to compare the folder itself.

A threat review of the first scheme and trials with git 2.55.0 gave these facts:

- The agent writes to the working folder, and in some modes to `.git`. It runs in a sandbox, the service does not. `git status` and
  `git diff` run programs named by the configuration and the attributes of a repository, by its hooks and by the configuration
  of a submodule. No set of options turns all of them off: the names of filters are not known beforehand. Trust in the
  folder does not check them ([ADR-0014](0014-folder-trust.md)).
- Git opens a file by its path after it has looked at it. In trials, a program that swapped a file for a link in between made git
  show a file from outside the folder, and one that swapped a file for a submodule made it run a program.
- A linked worktree can be forged from inside the working folder: its entry points back to the folder and on to any repository. Git does not
  check who owns a repository once it is told where it is.
- 152 KB of objects can hold a commit of a billion files; git took 1.7 GB of memory in 10 seconds over it.
- A `.git` can name another repository, a named pipe in the place of a file stops git for good, and a sparse file of
  gigabytes is read whole by the search for renamed files.
- A new folder with a `.gitignore` of one line, `*`, hides itself, and nothing in the list shows it.
- Scripts of the page write no styles (`PAGE-5`). Monaco, which ADR-0002 names, writes them in hundreds of places. The owner
  reads code nearly all of the time and does not write it here, so it is not certain that an editor will be needed.
- The owner wants the list of chats, the chat, the changed files and the code of one file side by side in a wide window, each
  folding to its side. The chat is made of several widgets, and none of them holds all of it.

## Decision

1. **The service runs the owner's `git`, but never in the repository's own git directory.** It keeps a git directory of its own in the
   data directory: a configuration it wrote, a copy of the index, the name of the last commit, a copy of `info/exclude` and of
   the owner's global rules. The objects of the repository are read as alternates. The configuration, the attributes and the
   hooks of the repository take no part. The environment is empty, the network is off and no lock is taken. Only the lookup of the
   last commit reads the repository's configuration; it runs nothing.

2. **The service finds the repository, not git.** The nearest `.git` is taken when it is a directory, or belongs to a linked worktree whose
   entry lies in the main repository and points back, and when all of it belongs to the owner. Git is told where it is.

3. **One call per count.** `git status` with ignored files listed by the rule that matches gives the changed files with their
   objects in the last commit, the new files, those git does not track among them, and the hidden ones. A folder that is ignored is named and not entered, so
   `node_modules` costs nothing. Entries of submodules and the marks that make git skip a file are taken out of the copy of the
   index first.

4. **The service opens the files, git gets bytes.** The service opens each changed file below the root with `openat2`, which refuses links
   and paths that leave, and without waiting; it reads up to a limit and writes the content as an object of its own. Renames
   are searched in an index of only the deleted and the new files, and the changes of a file are the difference of two objects.
   Paths are not in the arguments of git, so other users of the machine do not see them.

5. **Everything is bounded and says so.** One time limit covers a whole count, also the files the service reads, and git has a limit of memory. A failed count takes the
   old result away.

6. **What is not shown is told, and it is a hint.** The service gives the number of hidden files and folders, the nested repositories, and
   the files of rules whose `ctime` is younger than an hour or that came to their place or left it since, and tells when the folder got another repository. That time cannot be set back as `mtime` can. The columns are not
   presented as a check of the agent: whoever writes to `.git` can deceive it.

7. **The changes are counted again after events and from time to time**, not by watching the folder.

8. **The client asks for a file by its name in a list**, over the WebSocket, page by page. No path comes from a client.

9. **The page draws the code itself.** Lines of the difference are plain elements, with the highlighter, the languages and the colours of the
   blocks of code in the chat. For whole files the same code runs in a Web Worker, a file of the page as the policy of `HTTP-3` asks, with a time limit, since files are longer than
   the limits set for blocks; ADR-0018 left this open. This replaces Monaco in decision 3 of ADR-0002.

10. **The layout names the columns, and the page folds them.** A slot of `layout.json` may be one of four columns, and a variant may name
   columns of which only one is open at a time. The page draws the strip of a folded column and its signs and marks the state with an
   attribute; `layout.css` gives the widths. The keys are optional and the format stays 1, so a package written before is valid and
   folds nothing.

## Consequences

- The whole page of `default` changes, not only a new part of it. At 1280 px the chat and the code are narrow while all four columns
  are open.
- A chat the owner folded takes the message field out of sight, so its strip has to say when the agent waits.
- Git has to be installed on the machine of the service. It is not shipped with Crawdad, so its license puts no terms on
  Crawdad ([ADR-0005](0005-license-policy.md)). Without it, only the changes are not shown.
- Contents of changed files lie in the data directory for as long as the service runs.
- What is shown differs from `git status` where that depends on conversions: contents are compared byte by byte, so a file whose
  ends of lines or `$Id$` git would ignore is shown. Files stored with Git LFS show up only after they were changed.
- Every new call of git needs the test with a hostile repository.
- `openat2` needs Linux 5.6, which the target platform has. The service calls it already for the pictures of the agent ([ADR-0026](0026-pictures-of-the-agent.md)).
- In a trial, a count took 10 to 20 ms in the repository of Crawdad and 95 to 170 ms with 100,000 files; the first one after
  a commit 75 and 250 to 350 ms.
- When Crawdad edits files one day, the component for it is a new decision; this view does not become an editor.
- Git reads an index and objects the agent may have written, outside the sandbox. This is accepted: the owner's own git does the same,
  and like it the service refuses a repository of another user.

## Alternatives considered

- **Git in the repository, with options that turn programs off.** Rejected: filters still ran in the trial, and a later version of git may
  add another setting that runs a program.
- **JGit.** Not chosen: it runs the `clean` filter through a shell too, and its list of missing features names SHA-256
  repositories, the split index and partial clones.
- **Collecting files from the events of the agent.** Not possible: a command does not say what it changed, and the owner's own changes and
  those of other chats would be missing.
- **Watching the folder.** Not chosen: Java needs one watch for each folder, thousands for a usual project, from a limit shared with the
  IDE, and git has to run anyway.
- **HTTP requests for files.** Not chosen: a path in a URL, and a second place to check a revoked device.
- **Monaco.** Rejected: it is complex and large, 743 KB compressed for its main file alone, and mostly brings editing, which may
  never be needed.
- **CodeMirror 6 with its merge view.** Not chosen: it could become an editor, but writes styles, and adds
  up to 216 KB and a second system of highlighting.
- **One panel on the right, the tree above the code.** Not chosen by the owner: the two share the height.
- **A panel in place of the chat.** Rejected by the owner, except on a phone, which has no room beside the chat.
- **Folding inside the widgets, or a widget for each strip.** Not chosen: no widget holds the whole chat, and a package could place a
  strip without its column.
- **Remembering the content of the rules between counts**, for the sign. Not chosen: it would not see what changed before the service
  started; the owner asked for a simple hint.

## Sources

Checked on 2026-12-23, the untracked files and folders that cannot be opened on 2026-12-30:

- [git-status](https://git-scm.com/docs/git-status), [gitignore](https://git-scm.com/docs/gitignore),
  [gitattributes](https://git-scm.com/docs/gitattributes) and trials with git 2.55.0 on Linux 7.3
- [openat2(2)](https://man7.org/linux/man-pages/man2/openat2.2.html)
- [JGit: missing features](https://github.com/eclipse-jgit/jgit/blob/master/README.md)
- [Monaco Editor 0.58.0](https://cdn.jsdelivr.net/npm/monaco-editor@0.58.0/README.md)
- [The changes in the working folder](../../specs/changes.md), [Conversation with the service](../../specs/conversation.md),
  [The client page](../../specs/client-ui.md)
