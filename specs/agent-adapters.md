# Agent adapters

The service talks to a coding agent through an adapter. This file says how the owner chooses the
adapter and the folder the agent works in when the service starts, where the service finds adapters
that do not come with it, what an adapter has to tell the service about itself, and when the service
refuses to start with it, and the approval modes an adapter offers. Why adapters are plugins is in
[ADR-0007](../docs/adr/0007-agent-adapter-plugins.md); why modes are the adapter's and how they are
described is in [ADR-0013](../docs/adr/0013-approval-modes.md).

Area of this file: `ADAPTER`.

What an adapter does once it runs — sessions, messages, the answer, tool calls and requests for
approval — is in [Conversation with the service](conversation.md), and how its sessions serve the
owner's chats is in [Chats](sessions.md); the adapter that comes with the
service is the fake agent there (`FAKE-*`). The adapter this repository builds as a jar is in [The
codex adapter](codex-adapter.md). How a refused start looks is in [Starting the
service](service-start.md).

How to write, build and test an adapter, with a checklist of the rules it follows, is in the guide
[Writing an agent adapter](../docs/adapters.md); the guide sets no rules of its own.

## What this protects against

- **Talking to an agent the owner did not choose.** There is no default adapter: the owner names one
  with `--agent` at every start (`ADAPTER-1`), and the name must lead to exactly one adapter
  (`ADAPTER-5`, `ADAPTER-6`). A jar that happens to sit in the folder never takes over, and the owner
  never talks to the fake agent by mistake.
- **Code the owner did not put there.** An adapter runs with the rights of the owner's OS user. The
  service runs code only from the jar of the chosen adapter (`ADAPTER-8`), and only when that jar and
  its folder belong to the owner and nobody else can write to them (`ADAPTER-4`), so another OS user
  cannot plant or swap an adapter ([ADR-0006](../docs/adr/0006-tls-on-private-network-addresses.md),
  decision 7).
- **An adapter built for another version of the service.** The service checks the version of the
  adapter contract before it loads any code of the jar (`ADAPTER-7`), so an adapter built for a
  contract the service does not implement is refused with a line that says which one to update,
  instead of failing later in the middle of a conversation.
- **An agent working in a folder the owner did not mean.** The working folder is the one the owner
  started the service in or named with `--workdir`, it must exist, and the log says which it is
  (`ADAPTER-10`, `ADAPTER-12`).
- **Repository configuration running unnoticed.** An adapter starts nothing in the working folder before
  the owner trusts it (`ADAPTER-40`), and lists what its agent reads there (`ADAPTER-41`), so the owner
  sees it and is asked again when it changes ([Trust in the working folder](folder-trust.md)).
- **An adapter that allows what the owner did not.** An adapter passes every request for approval of
  its agent to the owner, with the agent's own options, and never allows a call by itself
  (`ADAPTER-15`); the service passes every option on and remembers none
  ([`MSG-16`](conversation.md)). Why is in [ADR-0009](../docs/adr/0009-approvals-and-tool-events.md).
- **Work that goes on after the owner has left.** When the service ends a live session — when no
  client of the owner is connected any more, among other times — an open request is declined and the
  answer stopped in the adapter (`ADAPTER-14`).
- **A resumed session on other terms.** An adapter that resumes sessions resumes only the ones the
  service gives it from its own registry (`ADAPTER-25`), applies the working folder of the current run
  and the mode of the chat on every resume and every turn, never ones kept with the session or set in
  the agent (`ADAPTER-26`), resumes nothing in place of a session that is busy or gone (`ADAPTER-27`),
  and keeps what it writes for that readable by the owner only (`ADAPTER-28`). Why is in
  [ADR-0012](../docs/adr/0012-session-registry.md), decision 7.
- **A mode that does more than it says.** Every mode is described by the same properties — what goes
  without asking, who decides the rest, what confines the agent — so the service and the client can
  tell a safe mode from a free one without knowing the agent (`ADAPTER-30`, `ADAPTER-31`). The adapter
  checks that the agent took the mode it was given (`ADAPTER-35`), drops what the owner allowed for a
  session when the mode changes (`ADAPTER-36`), keeps the agent from changing its rules in the working
  folder without asking (`ADAPTER-34`), and lets the agent change its mode only through an option the
  owner chose (`ADAPTER-37`).
- **An agent that reads the keys of the owner's devices.** A paired browser or the desktop app keeps its
  device key in a file on the machine of the service, where the agent runs too. The service tells the
  adapter where clients keep keys (`ADAPTER-45`), the adapter hides these places from its agent and says
  in which modes it does (`ADAPTER-46`), and checks that the agent works under that confinement
  (`ADAPTER-47`); a free mode that does not hide them is unavailable ([`SES-31`](sessions.md)). Why is
  in [ADR-0019](../docs/adr/0019-agent-cannot-read-device-keys.md).
- **A client that trusts the text of an adapter.** An adapter puts the answer of its agent into the
  Markdown dialect for its look only (`ADAPTER-19`, `ADAPTER-20`); every rule of safety of the
  dialect is held by the client on any text ([`MD-16`](markdown.md)).

Not protected against:

- **An adapter the owner chose.** Once the owner names an adapter and put its jar in the folder, the
  service trusts it as the owner trusts any program they install: its code runs in the service's
  process. The properties of its modes are the adapter's word; the service does not check them.
- **Device keys outside the places of `ADAPTER-45`.** Other browsers, profiles outside their usual
  folders, copies and backups of a profile and crash dumps of a browser are not hidden, and neither are
  the keys of devices on other machines. Servers of tools and hooks of the agent run outside its
  confinement: one that reads files or runs code can reach every place.
- **Settings of the agent that are stronger than the mode.** An agent may keep rules of its own on disk
  — the owner's, or the repository's once the folder is trusted — that let a call go without asking in
  any mode. They are settings of the agent: the service does not see them, and the spec of an adapter
  says which apply.

## Scenarios

### S-ADAPTER-1. Starting with the fake agent

Covers: `ADAPTER-1`, `ADAPTER-2`, `ADAPTER-10`, `ADAPTER-12`.

1. The owner starts the service with `--agent fake` in `/home/owner`. There is no folder of adapters.
2. The service starts as usual ([`NET-4`](network.md)) and writes an INFO entry to its log that the
   adapter is `fake`, built in, works in `/home/owner`, and does not execute repository
   configuration.
3. A text sent from a client is answered by the fake agent ([`S-MSG-1`](conversation.md)).

### S-ADAPTER-2. Forgetting `--agent`

Covers: `ADAPTER-1`, `START-3`.

1. The owner starts the service with `--port 8461` and nothing else.
2. The service prints one line that `--agent` is missing and names the built-in adapters, and exits
   with code `2`. It creates no file and no directory and listens on no address.

### S-ADAPTER-3. An adapter from the folder

Covers: `ADAPTER-3`, `ADAPTER-4`, `ADAPTER-8`, `ADAPTER-10`, `ADAPTER-11`.

1. The owner copies `echo-adapter-1.2.jar`, which names its adapter `echo` and is built for version
   `1.0` of the adapter contract, into `~/.local/share/crawdad/adapters/`. The folder is `0700` and the
   jar `0644`, both owned by the owner.
2. The owner starts the service with `--agent echo`.
3. The service starts and writes an INFO entry that the adapter is `echo`, from
   `~/.local/share/crawdad/adapters/echo-adapter-1.2.jar`, with whether it executes repository
   configuration.

### S-ADAPTER-4. A name that is not there

Covers: `ADAPTER-5`, `START-1`.

1. The folder of adapters holds `echo-adapter-1.2.jar` (adapter `echo`). The owner starts the
   service with `--agent ecko`.
2. The service prints one line and exits with code `1`:

   ```
   No agent adapter is named ecko; the adapters are: echo (~/.local/share/crawdad/adapters/echo-adapter-1.2.jar), fake (built in)
   ```

3. No code of `echo-adapter-1.2.jar` has run, and the service listens on no address.

### S-ADAPTER-5. Two jars with one name

Covers: `ADAPTER-6`.

1. The owner has copied a new build, `echo-adapter-1.3.jar`, into the folder and has not removed
   `echo-adapter-1.2.jar`. Both name their adapter `echo`. The owner starts the service with
   `--agent echo`.
2. The service prints one line that two adapters are named `echo`, with both files, and exits with
   code `1`.
3. The owner removes the old jar and starts again; the service starts.

### S-ADAPTER-6. An adapter built for another version

Covers: `ADAPTER-7`.

1. The folder holds `echo-adapter-0.9.jar`, built for version `0.3` of the adapter contract. The
   service implements version `1.0`. The owner starts the service with `--agent echo`.
2. The service prints one line that the adapter `echo` in that file is built for version `0.3` of the
   adapter contract, that the service implements version `1.0`, and that a build of the adapter for
   version `1.0` fixes it; it exits with code `1`. No code of the jar has run.
3. The owner installs `echo-adapter-1.2.jar`, built for version `1.0`, and starts again; the service
   starts. An adapter built for `1.0` also starts with a later service that implements `1.1`.

### S-ADAPTER-7. A jar someone else can change

Covers: `ADAPTER-4`.

1. The jar of `echo` is `0666`. The owner starts the service with `--agent echo`.
2. The service prints one line that other OS users can write to that file, so it does not run it,
   and exits with code `1`. It does not change the permissions of the file.

### S-ADAPTER-8. A working folder that is not there

Covers: `ADAPTER-12`, `START-1`.

1. The owner starts the service with `--agent fake --workdir ~/src/projcet`, a folder that does not
   exist.
2. The service prints one line that the working folder `/home/owner/src/projcet` does not exist, and
   exits with code `1`. It creates no folder.

### S-ADAPTER-9. An adapter that cannot reach its agent

Covers: `ADAPTER-13`, `START-1`.

1. The owner starts the service with `--agent codex`, and the agent of the adapter is not installed.
2. The service prints the one line the adapter gave, which says what to install, and exits with
   code `1`. It prints no stack trace and writes no ERROR entry.

### S-ADAPTER-10. An answer the adapter converts

Covers: `ADAPTER-19`, `ADAPTER-21`, `ADAPTER-22`, [`CODEX-16`](codex-adapter.md).

1. The owner talks to Codex through the adapter `codex`. Codex writes a link to a local file, and
   its answer arrives from Codex in two parts: `See [calc](/home/owner/src/ca` and `lc.py:2) now.`
2. The adapter holds the first part back from `[` on, until the link closes, and the client gets
   the answer as `See ` and `calc (`/home/owner/src/calc.py:2`) now.`; joined, the answer is
   `See calc (`/home/owner/src/calc.py:2`) now.`
3. `service.ready` of the connection said `"markdown_version":"1.0"`, the dialect of the contract
   `1.0` the adapter is built for ([`MSG-3`](conversation.md)).

### S-ADAPTER-11. A chat resumed after a restart

Covers: `ADAPTER-23`–`ADAPTER-26`, [`SES-9`](sessions.md).

1. The service runs an adapter that resumes sessions. The owner sends a first text in a new chat; the
   adapter starts a session and returns its id, which the service keeps in its registry with the chat.
2. The owner stops the service and starts it again with the same adapter and working folder, but the
   owner's settings of the agent now allow it to run commands without asking.
3. The owner sends a text in the chat. The service asks the adapter to resume the session by the id
   from the registry. The agent answers with the context of the chat, and every command it wants to
   run still comes to the owner as a request for approval: the adapter applied the working folder of
   this run and the mode of the chat, not the owner's settings or ones kept with the session.

### S-ADAPTER-12. A session that is gone

Covers: `ADAPTER-27`, [`SES-9`](sessions.md).

1. As in `S-ADAPTER-11`, but the agent's own record of the session has been deleted.
2. The adapter reports the session as gone and resumes nothing in its place. The service starts a new
   session; the timeline says that the agent does not remember the messages above, and the text is
   answered.

### S-ADAPTER-16. The record of a session is deleted

Covers: `ADAPTER-48`, `ADAPTER-49`.

1. The service runs an adapter that supports deleting. It asks the adapter to delete the session of a chat by the
   external id from its registry, while the owner has the same session open in the agent's own program.
2. The adapter answers `BUSY`; the record stays. The owner closes the other program, and the service asks again.
   The agent erases the record, and the adapter answers `DELETED`. Asked once more, it answers `GONE`.
3. With an adapter that does not support deleting, the answer is `UNSUPPORTED`, and the agent hears of nothing.

### S-ADAPTER-17. A session is forked

Covers: `ADAPTER-58`, `ADAPTER-59`.

1. A session in a free mode is answering its third text. The owner has allowed a command in it for the rest of the
   session. The service asks the adapter to fork it in the safe mode.
2. The fork remembers the first two texts and their answers, and not the third text. It asks the owner before the same
   command. The answer in the first session goes on.
3. The agent refuses to fork. The adapter reports the failure; there is no new session.

### S-ADAPTER-13. The modes of an adapter

Covers: `ADAPTER-30`, `ADAPTER-31`, `ADAPTER-38`, [`SES-27`](sessions.md).

1. The owner starts the service with an adapter whose modes are `ask`, marked safe, in which only
   commands that read run without asking and the owner decides the rest, and `folder`, in which edits
   in the working folder also run without asking, confined by a sandbox of the operating system.
2. A client connects. `service.ready` lists both modes with their properties, and names `ask` as the
   mode of a new chat: the owner has not set one for this adapter and folder.
3. The owner starts the service again with an adapter whose list marks no mode as safe. The service
   refuses to start, names the adapter and says that its modes have no safe one.

### S-ADAPTER-15. Modes that do not hide the device keys

Covers: `ADAPTER-45`, `ADAPTER-46`, [`SES-31`](sessions.md), [`UI-55`](conversation.md).

1. The owner starts the service with an adapter whose modes are `ask`, marked safe, and `folder`, as in
   `S-ADAPTER-13`, and which hides the places of device keys in neither.
2. A client connects. `service.ready` marks `folder` as unavailable with the reason `keys_unprotected`,
   and both modes with `hides_paths` `false`.
3. The owner opens a chat in `ask`. The client says that this agent can read the device keys of
   browsers on this computer.
4. The owner starts the service with an adapter that reports no modes and says that it hides the
   places. Its one mode `default` has `hides_paths` `true`, and the client says nothing about keys.

### S-ADAPTER-14. A mode the agent did not take

Covers: `ADAPTER-35`, [`MSG-9`](conversation.md).

1. A chat is in the mode `folder`. The owner's settings of the agent require another mode, which the
   agent reports when the adapter starts the turn.
2. The adapter does not start the turn: the text fails ([`MSG-9`](conversation.md)), and the owner
   sees that the agent did not take the mode of the chat.

## Requirements

### Choosing the adapter

- **ADAPTER-1.** The service MUST take the adapter from the option `--agent <name>`. The option has
  no default: a start without it MUST be refused with exit code `2`, as a missing option
  ([`START-3`](service-start.md)), and the line MUST name the built-in adapters.
- **ADAPTER-2.** The adapters built into the service are listed in the table
  [Built-in adapters](#built-in-adapters). They need no file.
- **ADAPTER-3.** The service MUST look for further adapters in the folder `adapters/` inside its
  data directory ([`FILE-1`](owner-commands.md)), by default `~/.local/share/crawdad/adapters/`.
  Every regular file directly in that folder whose name ends with `.jar` is one adapter; other files
  and directories inside it MUST be ignored. A missing folder means no adapters besides the built-in
  ones and is not a refusal. The service MUST NOT create the folder and MUST NOT change it or the
  files in it: they belong to the owner, and [`FILE-4`](owner-commands.md) does not apply to them.
- **ADAPTER-4.** When the folder exists, the service MUST refuse to start, with the path and the
  reason, if the folder, or the jar of the chosen adapter, is not owned by the OS user who runs the
  service or can be written by its group or by others. The other jars in the folder are not checked:
  their code never runs (`ADAPTER-8`).

### Telling adapters apart

- **ADAPTER-5.** When no adapter — built-in or in the folder — has the name of `--agent`, the
  service MUST refuse to start, name the value of `--agent`, and list the name and the file (or
  "built in") of every adapter it found.
- **ADAPTER-6.** When more than one adapter has the name of `--agent` — two jars, or a jar and a
  built-in adapter — the service MUST refuse to start, name the adapter and list where each of them
  comes from. It MUST NOT pick one. Adapters that share a name other than the one chosen are not a
  refusal.
- **ADAPTER-7.** An adapter declares the version of the adapter contract it is built for
  ([Contract versions](#contract-versions)). The service implements one version of the contract and
  MUST accept an adapter whose version has the same major number and a minor number no greater than
  its own. For any other version the service MUST refuse to start and name the file, both versions,
  and which of the two — the adapter or the service — is older.
- **ADAPTER-8.** The service MUST read the name and the version of an adapter in the folder from the
  manifest of its jar ([Adapter jar](#adapter-jar)), without loading any class of it. It MUST load
  and run code only from the jar of the chosen adapter, and only after `ADAPTER-4`–`ADAPTER-7` have
  passed. A jar whose manifest cannot be read or lacks the name or the version, or gives a name that
  is not valid, is not an adapter: the service MUST write a warning that names the file and says
  why, and go on. When the chosen jar does not hold exactly one provider of the adapter interface,
  or the provider fails to create the adapter other than as `ADAPTER-13` describes, the service MUST
  refuse to start, name the file and say what is wrong; when the provider fails, this is a failure
  of `START-8`, written to the log with its causes.

### What an adapter tells the service

- **ADAPTER-9.** An adapter MUST report whether it executes configuration found in the repository it
  works in — hooks, MCP servers, permission rules, environment variables in its settings. The service
  MUST ask this once, when it creates the adapter at start, and writes it to its log (`ADAPTER-10`).
  Whether the owner is asked to trust the folder MUST NOT depend on it ([`TRUST-1`](folder-trust.md)).
- **ADAPTER-10.** At start the service MUST write an INFO entry with the name of the adapter, where
  it comes from — "built in" or the path of its jar — the working folder (`ADAPTER-12`), and what it
  reported for `ADAPTER-9`.
- **ADAPTER-11.** The code of an adapter in the folder MUST see only the Java platform, the adapter
  interface ([Adapter interface](#adapter-interface)) and the classes of its own jar. Each jar MUST
  get a class loader of its own. Libraries the adapter needs MUST be inside its jar; the libraries of
  the service are not visible to it.

### The working folder

- **ADAPTER-12.** The working folder is the folder the agent works in: the value of the option
  `--workdir <path>`, or, without it, the current folder of the service. The service MUST make it an
  absolute path with symbolic links resolved, and MUST refuse to start, with the path, when it does
  not exist or is not a directory. It MUST give the folder to the adapter when it creates it
  ([Adapter interface](#adapter-interface)), and MUST NOT create or change it. What the
  adapter may do with the folder before the owner trusts it is in `ADAPTER-40`.
- **ADAPTER-55.** The service MUST give the adapter, when it creates it, the folder of the control socket
  ([`FILE-2`](owner-commands.md)) as its runtime directory. An adapter MAY create files and folders there,
  and MUST NOT touch the control socket or the lock of the service.

### Sessions, requests and stopping

- **ADAPTER-14.** The service ends a session in the adapter when it lets go of the live session of a
  chat ([`SES-13`](sessions.md), [`SES-15`](sessions.md), [`SES-25`](sessions.md)), also while an
  answer of it is under way, and MUST NOT wait for that answer to end. The adapter MUST decline every
  open request of the session, stop its answer if it can, and free what the session holds in memory;
  what it keeps to resume the session stays (`ADAPTER-24`). The chat stays in the registry. Nothing
  the adapter reports about an ended session reaches a client.
- **ADAPTER-15.** An adapter MUST NOT allow a tool call of its agent by itself. What the agent does
  without asking is up to the agent; whatever the agent asks the adapter MUST pass to the owner as a
  request for approval ([`MSG-16`](conversation.md)) and answer only with the option the owner chose,
  or decline it when the session ends (`ADAPTER-14`) or a limit of its own runs out
  ([`MSG-19`](conversation.md)). A call the agent declines by itself MUST be reported as declined
  ([`MSG-21`](conversation.md)). This holds for a resumed session as for a new one (`ADAPTER-26`).
- **ADAPTER-16.** The options of a request are the adapter's: an id, a label and a kind for each,
  the kinds of [`MSG-16`](conversation.md). The adapter turns the id the owner chose into the
  agent's own answer. What an option of the kind `allow_always` covers, and for how long, is the
  agent's to keep; it MUST NOT outlive the session, and a resumed session MUST NOT bring it back.
- **ADAPTER-17.** The service MUST pass the owner's answer and a stop to the adapter while the
  answer is under way ([`MSG-17`, `MSG-18`](conversation.md)). The adapter MUST NOT need the answer
  to end before it takes them.
- **ADAPTER-18.** An adapter MUST report whether it can stop an answer. When it cannot, the service
  MUST NOT ask it to. An answer the adapter stopped MUST end as stopped, not as a failure.

### Resuming sessions

An adapter may be able to give its agent the context of an earlier session back: an adapter that
**resumes sessions**. These rules are what such an adapter guarantees the service, whatever its agent;
how one adapter meets them is in its specification. An adapter that cannot resume sessions meets
`ADAPTER-23` and `ADAPTER-29` only.

- **ADAPTER-23.** Starting a session, an adapter that resumes sessions MUST return, besides the id of
  the session, an id it can resume it by later — its **external id**. An adapter that cannot resume
  sessions but supports a change of `ADAPTER-48` or forking (`ADAPTER-58`) MUST return one too, and reports the
  session as gone when asked to resume it (`ADAPTER-27`). An adapter that can do none of this MUST return no external
  id.
- **ADAPTER-24.** An adapter that resumes sessions MUST keep what it needs to resume a session for as
  long as the session can be resumed, also after the session ends (`ADAPTER-14`) and after the
  service stops. The one exception is a session the service asks it to delete (`ADAPTER-49`).
- **ADAPTER-25.** The adapter MUST resume, fork, rename, archive and delete only an external id the service gives
  it, and the service gives it only ids from its registry of chats of this adapter and working folder
  ([`SES-4`](sessions.md)). The adapter MUST NOT list, open, resume or change any other session of its agent.
- **ADAPTER-26.** On every resume and on every turn of a resumed session, the adapter MUST apply the
  working folder ([`ADAPTER-12`](#the-working-folder)) and the mode the service gives for the chat
  (`ADAPTER-35`), as for a new session, and never ones kept with the session, set in the agent's own
  settings or changed outside Crawdad. `ADAPTER-15` and `ADAPTER-16` hold after a resume as before.
- **ADAPTER-27.** When the session of an external id is held by another writer, the adapter MUST
  report it as **busy** (`SessionBusyException`); when the session cannot be found, as **gone**
  (`SessionGoneException`). In neither case may it resume or start another session in its place;
  what the service does then is [`SES-9`](sessions.md).
- **ADAPTER-28.** Whatever the adapter, or the agent on its behalf, writes to disk to resume a session
  MUST be readable and writable by the owner's OS user only.
- **ADAPTER-29.** The external id is the adapter's: it MUST NOT be part of a text, an event or
  anything else the adapter reports to the service for a client ([`SES-5`](sessions.md)).

### Forking sessions

- **ADAPTER-58.** An adapter MAY support starting a session as a fork of another one, named by its external id, and
  MUST say whether it does. The new session MUST remember what the other one does up to the last answer that has
  ended, also one that was stopped or interrupted, and nothing of an answer under way or of the text it answers. The
  adapter MUST return a new id and a new external id, and MUST NOT interrupt or change the other session, live or not;
  when its agent cannot fork a session in its archive, the adapter MUST take it out first. The working folder, the
  mode and the check of what the agent took are as for a new session (`ADAPTER-12`, `ADAPTER-35`, `ADAPTER-47`), never
  those of the other one, and what the owner allowed there MUST NOT hold in the fork (`ADAPTER-16`).
- **ADAPTER-59.** When the adapter cannot fork the session, for whatever reason, no answer in it has ended, or its
  agent does not answer within the time the adapter gives it to start a session, the adapter MUST report a failure
  (`SessionForkException`) and MUST NOT start another session in its place. A fork that its agent makes after that
  MUST be let go of, and its record deleted when the adapter supports deleting (`ADAPTER-49`).

### The agent's record of a session

An agent may keep a record of a session of its own, which the owner also sees in the agent's own program.
When the owner renames, archives or deletes a chat, the service asks the adapter to do the same with that
record. Agents differ in what they can do, so an adapter supports each of these changes or not.

- **ADAPTER-48.** An adapter MAY support deleting, renaming and archiving the agent's record of a session,
  each on its own; archiving and unarchiving go together. For a change it does not support it MUST answer
  that it does not, and do nothing. It MUST answer within a limit of time of its own, and give the service only
  the outcome: the words of the agent, which may hold the external id, stay out of it (`ADAPTER-29`).
- **ADAPTER-49.** Asked to delete a session, the adapter MUST answer with one of the
  [outcomes](#outcomes-of-a-change-of-a-record). It MUST answer `DELETED` only when the agent erased the
  record, whether it was archived or not; an adapter whose agent can only hide it does not support deleting.
  A record that cannot be found MUST be `GONE`, one held by another writer `BUSY`, and one of which the
  agent did not say in time what became of it `UNKNOWN`.
- **ADAPTER-50.** Asked to rename, archive or unarchive a session, the adapter MUST answer whether it did. A
  record that was as asked before is done. Archiving MUST NOT delete anything of the session.
- **ADAPTER-51.** When the agent cannot go on with a session in its archive, an adapter that resumes sessions
  MUST take it out of the archive before it resumes it, whoever put it there. It MUST NOT report it as gone.

### Modes

A mode is how much the agent may do without asking the owner. The service keeps the mode of each chat
and gives it to the adapter ([Chats](sessions.md)); the adapter names the modes and makes the agent
keep to them. Why is in [ADR-0013](../docs/adr/0013-approval-modes.md).

- **ADAPTER-30.** When it is created, an adapter MUST report its modes, 0 to 8 of them, in the order a
  client shows them, each with an id, a label, a description and the properties of
  [Mode](#mode). An id is 1 to 32 characters, lower-case ASCII letters, digits and `-`, starting with a
  letter, and no two modes share one. A label is 1 to 40 characters, a description 1 to 1,000.
- **ADAPTER-31.** A mode is **free** when anything but `read_command` goes without asking, when
  `decides` is not `owner`, or when its properties are not known (`ADAPTER-38`). Exactly one mode of a
  list that is not empty MUST be marked `safe`, and it MUST NOT be free. When a list breaks this rule or
  `ADAPTER-30`, the service MUST refuse to start, name the adapter and say what is wrong.
- **ADAPTER-32.** The description of a mode MUST name what goes without asking in it that the clients
  are not told of as a tool call ([`MSG-15`](conversation.md)), and, when edits go without asking, that
  the files of the agent's instructions in the working folder change without asking too.
- **ADAPTER-33.** Removed: rules of the agent's own settings that let a call go without asking are the
  agent's, not the mode's (see [What this protects against](#what-this-protects-against)).
- **ADAPTER-34.** In every mode, the agent MUST ask the owner before it changes a file in the working
  folder that holds its own rules of permissions. An adapter whose agent does not MUST report no modes
  (`ADAPTER-38`).
- **ADAPTER-35.** An adapter MUST give its agent the mode the service gives for the chat when it starts
  or resumes a session and with every text, and MUST check, from what the agent reports, that the
  agent took it. When the agent reports another mode before the turn starts, the adapter MUST NOT
  start the turn, and the text MUST fail ([`MSG-9`](conversation.md)); when it reports another mode
  during the turn, other than as `ADAPTER-37` allows, the adapter MUST stop the answer.
- **ADAPTER-36.** When the service asks it to drop the grants of a session, the adapter MUST make the
  agent forget every answer of the owner that allowed something for the rest of the session, and
  return only when that is done. When it cannot, it MUST throw, and the service starts no turn of the
  chat until a drop succeeds ([`SES-29`](sessions.md)).
- **ADAPTER-37.** An option of a request for approval that moves the agent to another mode, such as
  approving a plan, MUST carry the id of that mode. An adapter MUST report that its agent changed its
  mode during a turn only after the owner chose such an option, and only to the mode of that option;
  the service stops the answer otherwise ([`SES-33`](sessions.md)).
- **ADAPTER-38.** An adapter that reports no modes has one, with the id `default`, the label
  `As the agent is set up` and properties that are not known: it is free, and the owner cannot change
  it. The adapter then applies what it applied before modes existed.
- **ADAPTER-39.** A mode MUST keep its meaning across versions of the adapter: when what goes without
  asking, who decides or what confines the agent changes, the mode MUST get a new id.

### Hiding the device keys

Where clients on the machine of the service keep their device keys, and how an adapter keeps its agent
from reading them. Why is in [ADR-0019](../docs/adr/0019-agent-cannot-read-device-keys.md).

- **ADAPTER-45.** When it creates the adapter, the service MUST give it the places of
  [Places of device keys](#places-of-device-keys): absolute paths of folders, built from the
  `HOME`, `XDG_CONFIG_HOME` and `XDG_DATA_HOME` of the service, never from the working folder or its
  configuration. A place that does not exist is given too.
- **ADAPTER-46.** A mode **hides the places** when its agent cannot read any file in any of them, in a
  command it runs or a script of the working folder, by a confinement of the agent itself, not by a check
  of the adapter. An adapter MUST report `hides_paths` `true` for a mode only when it does. An adapter
  that reports no modes MAY report it for itself, and its mode `default` (`ADAPTER-38`) has that
  value; otherwise `hides_paths` is `false`.
- **ADAPTER-47.** For a mode that hides the places, the adapter MUST check, from what the agent reports
  when it starts, resumes or forks a session and during a turn, that the agent works under that confinement.
  When it does not before the turn starts, the adapter MUST NOT start the turn, and the text MUST fail
  ([`MSG-9`](conversation.md)); when it stops doing so during the turn, the adapter MUST stop the
  answer.

### The configuration of the repository

What an agent reads from the folder it works in is known to its adapter only. The service asks the
adapter for it, and the owner trusts it or does not ([Trust in the working folder](folder-trust.md)).

- **ADAPTER-40.** The service starts and resumes sessions only while the owner trusts the working folder
  ([`TRUST-4`](folder-trust.md)). Outside a session, an adapter MUST NOT start a process in the working
  folder, name the folder to its agent, or run anything from it: an agent that runs longer than a session
  MUST be started in another folder, one that holds no configuration of a repository. To answer
  `ADAPTER-41`, the adapter MUST only read files, with its own code.
- **ADAPTER-41.** Whenever the service asks, an adapter MUST list what its agent reads by itself from the
  repository when a session starts in the working folder: every item of the kinds of
  [Item](folder-trust.md#item), from the working folder and from the folders above it where the agent
  looks there. Every file the agent reads so MUST be covered whole by the items. Files the configuration
  refers to, and files the agent reads later, such as instructions in a subfolder, are not listed. An agent
  that reads nothing has an empty list.
- **ADAPTER-42.** Every item MUST carry a fingerprint, a SHA-256 of its content, that changes whenever what
  the agent reads of it changes. For a file behind a symbolic link it MUST be that of the target, and the
  item MUST say whether the target is inside the repository. A folder behind a link MUST NOT be entered: its item has the
  fingerprint of the path of the target and is reported as not checked; an adapter whose agent enters
  such a folder MUST throw `RepositoryConfigurationException` (`ADAPTER-43`) instead. Only regular files
  are read.
- **ADAPTER-43.** An adapter MUST list at most 1,000 items, from files of at most 1 MiB each and 16 MiB
  together, and enter folders at most 16 deep. When the configuration does not fit, or a file of it cannot
  be read, it MUST throw `RepositoryConfigurationException` with one line that names the file or the limit; it MUST
  NOT return a part of the list.
- **ADAPTER-44.** The name of an item MUST NOT hold the value of an environment variable, nor a command.
  Only an item of the kind `instructions` carries its text.

### When an adapter refuses

- **ADAPTER-13.** When the provider, while creating the adapter, reports that the adapter cannot
  start (`AdapterStartException`), the service MUST refuse to start with exit code `1` and print the
  message of that report as its line ([`START-1`](service-start.md)). This is a refusal the adapter
  explains, not a failure of `START-8`: the service writes no ERROR entry for it. The message MUST be
  one line that says what fixes it.

### Pictures of the owner

A message of the owner may hold pictures ([Pictures in the chat](pictures.md)).

- **ADAPTER-52.** Before every text with pictures the service MUST give them to the adapter, whatever the agent and its
  model support, each as its type and its content, in the order of the owner. The adapter MUST answer whether they are
  taken or not supported, at once, without waiting for its agent; without an answer of the adapter, they are not
  supported. An adapter that supports pictures MUST take them unless it knows that the model in use does not support
  them. Pictures given again replace those that wait for a text, and an empty list only drops them.
- **ADAPTER-53.** Pictures that are taken belong to the next text of the session, which MAY then be empty. The adapter MUST
  give the agent all of them, in their order, or fail the text ([`MSG-9`](conversation.md)); it MAY make one smaller
  when its agent asks for that. It MUST forget them once the text is sent or has failed, and when the session ends. The
  service MUST drop them when it does not send the text.
- **ADAPTER-54.** An adapter MUST NOT write a picture to a disk or to its log. What the agent keeps in its own record
  of the session is the agent's.

### Pictures of the agent

- **ADAPTER-56.** When its agent has made a picture itself and reports it apart from the text, such as a generated
  one, the
  adapter MAY report it to the service at the moment it comes, between the start and the end of the answer: its
  content and,
  when known, the absolute path of its file. When the agent gives no content, the adapter MUST report the picture
  without it, and MUST NOT read the file instead. It MUST NOT report a picture the agent has only looked at, nor one
  it failed to
  make. What becomes of the picture is decided by the service ([`PIC-26`](pictures.md)).
- **ADAPTER-57.** An adapter MUST pass on an image in the text of an answer as its agent wrote it. The service finds the
  pictures in the text of any adapter ([`PIC-21`](pictures.md)), so an adapter that does not know of pictures needs no
  change.

### The answer

This subsection holds the rules every adapter follows when it forms the text of an answer
(`agent.message.delta`, [`MSG-4`](conversation.md)), whatever its agent. The rules of the answer are
split in three:

- **The format of the text** — which Markdown the text is in — is not here: it is the dialect
  specified in [The Markdown of the chat](markdown.md), in the version of the contract the adapter is
  built for.
- **What every adapter does** to put the text of its agent into that form is here, from
  `ADAPTER-19` on.
- **The specifics of one agent** — which forms of that agent the adapter changes, and into what —
  are in the specification of that adapter, such as [The codex adapter](codex-adapter.md).

- **ADAPTER-19.** An adapter MUST give the text of every answer in the Markdown dialect
  ([The Markdown of the chat](markdown.md)) of the version its contract names
  ([Contract versions](#contract-versions)). A form its agent writes that the dialect shows as text
  but that means something else — such as a link to a local file — MUST be converted into a form of
  the dialect that keeps its meaning readable, as the specification of the adapter says. Everything
  else MUST be passed on as the agent wrote it.
- **ADAPTER-20.** The conversion of `ADAPTER-19` is about the look of the answer, not its safety.
  Every rule of safety of the dialect is held by the client on any text
  ([`MD-16`](markdown.md), [`MD-18`](markdown.md)); an adapter MUST NOT drop, hide or rewrite the
  text of its agent for safety, and a conversion MUST keep every character of the agent's text
  except the syntax of the form it converts.
- **ADAPTER-21.** When a conversion puts a string into a code span, the adapter MUST write it as
  [`MD-12`](markdown.md) says. A string that `MD-12` says cannot be written into a code span MUST
  leave its form unconverted, as the agent wrote it.
- **ADAPTER-22.** An adapter MAY hold back the end of a part of the answer while a form it converts
  may still close in a later part. It MUST hold back at most the limit its specification names, and
  never past the end of a message of its agent: a form that has not closed by then MUST be passed on
  unconverted. Text held back MUST be sent, in order, before the answer ends or is stopped
  ([`MSG-4`](conversation.md)); joined, the parts MUST give the whole converted answer
  ([`MSG-5`](conversation.md)).

## Messages

### Built-in adapters

| Name | What it is | Executes repository configuration | Resumes sessions | Rules |
|---|---|---|---|---|
| `fake` | the fake agent: answers `You said: <text>` | no | no: every session is gone (`ADAPTER-27`); it changes, deletes and forks records it only pretends to keep (`ADAPTER-48`, `ADAPTER-58`) | `FAKE-1`–`FAKE-4`, `FAKE-9`–`FAKE-15` ([Conversation](conversation.md)) |

### Adapter jar

An adapter in the folder is one jar with these attributes in the main section of
`META-INF/MANIFEST.MF`:

| Attribute | Value | Example |
|---|---|---|
| `Crawdad-Adapter-Name` | the name the owner gives to `--agent`: 1 to 32 characters, lower-case ASCII letters, digits and `-`, starting with a letter | `echo` |
| `Crawdad-Adapter-API-Version` | the version of the adapter contract the adapter is built for ([Contract versions](#contract-versions)): `MAJOR.MINOR`, each a whole number written in decimal without leading zeros | `1.0` |

The jar MUST also name exactly one provider of
`io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider` in
`META-INF/services/io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider`, as
[`java.util.ServiceLoader`](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/ServiceLoader.html)
reads it. The provider class MUST be public and have a public constructor without arguments.

### Adapter interface

The adapter interface is the Maven module `adapter-api` (artifact
`io.github.artemdbondarenko.crawdad:crawdad-adapter-api`), package
`io.github.artemdbondarenko.crawdad.adapter`. It holds:

| Type | What it is |
|---|---|
| `AdapterApi.VERSION` | the version of the adapter contract this module belongs to, a `String` `MAJOR.MINOR` ([Contract versions](#contract-versions)); this file describes `1.0` |
| `AgentAdapterProvider` | what the service loads from the jar; `AgentAdapter create(AdapterContext context)` creates the adapter, or throws `AdapterStartException` (`ADAPTER-13`) |
| `AdapterContext` | what the service gives the adapter when it creates it: `Path workingDirectory()`, the working folder (`ADAPTER-12`); `List<Path> protectedPaths()`, the places of device keys (`ADAPTER-45`), empty by default; `Path runtimeDirectory()`, the runtime directory (`ADAPTER-55`) |
| `AdapterStartException` | a checked exception whose message is the one line the service prints when the adapter cannot start |
| `AgentAdapter` | `List<Mode> modes()` lists the modes (`ADAPTER-30`); `SessionStart startSession(String modeId)` starts a session; `String resumeSession(String externalId, String modeId)` resumes one and returns the id of the live session (`ADAPTER-23`–`ADAPTER-27`); `boolean canForkSessions()`, `false` by default, and `SessionStart forkSession(String externalId, String modeId)` start a session as a fork (`ADAPTER-58`, `ADAPTER-59`); `DeleteOutcome deleteSession(String externalId)`, `ChangeOutcome renameSession(String externalId, String title)`, `ChangeOutcome archiveSession(String externalId)` and `ChangeOutcome unarchiveSession(String externalId)` change the agent's record of a session (`ADAPTER-48`–`ADAPTER-50`), and answer `UNSUPPORTED` by default; sends a text with the id of the mode to a session (`ADAPTER-35`), takes the owner's answer to a request and a stop, and ends a session (`ADAPTER-14`–`ADAPTER-18`); `PicturesOutcome givePictures(String sessionId, List<Picture> pictures)` takes the pictures of the next text (`ADAPTER-52`, `ADAPTER-53`), and answers `NOT_SUPPORTED` by default; `void dropSessionGrants(String sessionId)` answers `ADAPTER-36`; `boolean canStop()` answers `ADAPTER-18`; `boolean executesRepositoryConfiguration()` answers `ADAPTER-9`; `List<ConfigurationItem> repositoryConfiguration()` answers `ADAPTER-41`; `boolean hidesPaths()` answers `ADAPTER-46` for an adapter that reports no modes, `false` by default |
| `Picture`, `PicturesOutcome` | a picture of the owner with its type and its content, and what became of the pictures given: `TAKEN` or `NOT_SUPPORTED` (`ADAPTER-52`) |
| `ConfigurationItem` | an item: path, kind, name, fingerprint, where a link leads, whether it is checked, and the text of instructions (`ADAPTER-41`, `ADAPTER-42`, `ADAPTER-44`) |
| `RepositoryConfigurationException` | a checked exception of `repositoryConfiguration`, whose message is one line for the owner (`ADAPTER-43`) |
| `Mode` | a mode: id, label, description, the properties of [Mode](#mode), whether it is safe (`ADAPTER-30`, `ADAPTER-31`) and whether it hides the places of device keys (`ADAPTER-46`) |
| `SessionStart` | the id of the new session and its external id, `Optional<String>`, empty for an adapter that can neither resume or fork sessions nor change their records (`ADAPTER-23`) |
| `SessionBusyException`, `SessionGoneException` | checked exceptions of `resumeSession`: the session is held by another writer, or cannot be found (`ADAPTER-27`) |
| `SessionForkException` | a checked exception of `forkSession`: there is no fork (`ADAPTER-59`) |
| `DeleteOutcome`, `ChangeOutcome` | what became of a change of the agent's record ([Outcomes](#outcomes-of-a-change-of-a-record)) |
| `AgentEvent` | the events of an answer: `Start`, `Delta`, `End`, `Stopped` ([`MSG-4`](conversation.md)); `ToolCall`, `ApprovalRequest` with its options, an option with the id of a mode where it has one (`ADAPTER-37`), and `ApprovalClosed` ([`MSG-15`–`MSG-17`, `MSG-21`](conversation.md)); `ModeChanged` with the request and the id of the mode (`ADAPTER-37`); `PictureMade` with the content of a picture, which may be absent, and the path of its file, `Optional` (`ADAPTER-56`) |

Any change of these types that an adapter built for the previous version cannot run with is a new
major version of the contract ([Contract versions](#contract-versions)). Until the first release of
Crawdad this does not hold: the contract may change while its version stays `1.0`, and an adapter is
rebuilt against the `adapter-api` of the service it runs with. How the module reaches a build outside
this repository is not part of the contract; `./mvnw install` puts it into the local Maven
repository.

### Outcomes of a change of a record

| `DeleteOutcome` | What it says (`ADAPTER-49`) |
|---|---|
| `DELETED` | the agent erased its record |
| `GONE` | there was no record any more |
| `UNSUPPORTED` | the adapter does not support deleting; the record stays |
| `BUSY` | another writer holds the session; the record stays, and it may work later |
| `FAILED` | the agent refused or failed; the record stays |
| `UNKNOWN` | the agent did not answer in time; the record may be deleted or not |

| `ChangeOutcome` | What it says (`ADAPTER-50`) |
|---|---|
| `DONE` | the record is as asked |
| `UNSUPPORTED` | the adapter does not support this change |
| `FAILED` | it did not work this time |

### Mode

The properties of a mode (`ADAPTER-30`). In the protocol they are written as the names in the first
column, the values in lower case ([Messages](conversation.md#messages)).

| Property | Values | What it says |
|---|---|---|
| `unasked` | a set of `edit`, `read_command`, `change_command`, `outside` | what the agent does without asking: change files in the working folder; run commands that only read; run commands that change something; reach outside the working folder or the network |
| `decides` | `owner`, `model`, `nobody` | who decides about the rest: the owner answers a request; a model of the agent decides; nothing else is done |
| `bounded_by` | `os_sandbox`, `agent_rules`, `none` | what keeps the agent to the mode: a sandbox of the operating system; only the agent's own checks; nothing |
| `safe` | `true` or `false` | the mode a new chat starts in until the owner sets another (`ADAPTER-31`) |
| `hides_paths` | `true` or `false` | the agent cannot read the places of device keys in this mode (`ADAPTER-46`); `false` when not known |

### Places of device keys

The places of `ADAPTER-45`. `$HOME` is the home folder of the OS user of the service; `$CONFIG` is
`XDG_CONFIG_HOME` when it is an absolute path, otherwise `$HOME/.config`; `$DATA` is the same with
`XDG_DATA_HOME` and `$HOME/.local/share`. `$DESKTOP` is the folder `Desktop` in `$HOME`.

| Client | Folders |
|---|---|
| Firefox | `$HOME/.mozilla/firefox`, `$HOME/snap/firefox/common/.mozilla/firefox`, `$HOME/.var/app/org.mozilla.firefox/.mozilla/firefox`, `$DESKTOP/Old Firefox Data` |
| Chrome | `$CONFIG/google-chrome`, `$CONFIG/google-chrome-beta`, `$CONFIG/google-chrome-unstable`, `$HOME/.var/app/com.google.Chrome` |
| Chromium | `$CONFIG/chromium`, `$HOME/snap/chromium/common/chromium`, `$HOME/.var/app/org.chromium.Chromium` |
| Edge | `$CONFIG/microsoft-edge`, `$CONFIG/microsoft-edge-beta`, `$HOME/.var/app/com.microsoft.Edge` |
| Brave | `$CONFIG/BraveSoftware`, `$HOME/.var/app/com.brave.Browser` |
| The desktop app | `$CONFIG/crawdad-desktop` |
| Crawdad | `$DATA/crawdad`, the data directory ([`FILE-1`](owner-commands.md)) |

### Contract versions

The adapter contract is what an adapter is built for: the adapter interface, the rules of this file
for adapters and the rules of [Conversation with the service](conversation.md) an adapter touches,
and one version of the Markdown dialect of answers. An adapter declares only the version of the
contract, in `Crawdad-Adapter-API-Version`; the parts in the table have no version an adapter
declares.

| Contract | Adapter interface | Markdown dialect | Rules |
|---|---|---|---|
| `1.0` | `adapter-api` as [Adapter interface](#adapter-interface) describes it | [`1.0`](markdown.md#versions) | `ADAPTER-1`–`ADAPTER-59`; the `MSG-*` listed in the [checklist](../docs/adapters.md#checklist) |

- A **minor** version only adds: a new construct of the dialect, a new event an adapter MAY report,
  a new rule that adapters built for the previous minor version already meet. The dialect of a
  contract is the one in its row, also when a later contract names a later dialect, so an adapter
  built for `1.0` keeps the dialect `1.0` with a service that implements `1.1` (`ADAPTER-7`,
  [`MD-20`](markdown.md)).
- A **major** version means that adapters built for an older one are no longer correct.
- No rule ties a version of the dialect to a major or a minor version of the contract: which part of
  the contract version a change raises is decided with the change, by the two rules above.
- A part of the contract that later needs a version of its own, such as the format of an event, is
  added to the table as a column. An adapter still declares one number.

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `ADAPTER-51` in the adapter `codex` | It does not take a thread out of the archive of Codex, so a text in its chat fails. | #287 |
| `ADAPTER-56` | There is no such event. | #306 |
| `ADAPTER-58`, `ADAPTER-59`, and what `ADAPTER-47` says of forks, in the adapter `codex` | It does not fork sessions. The service asks no adapter for a fork yet. | #266 |
