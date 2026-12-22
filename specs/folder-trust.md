# Trust in the working folder

An agent reads configuration from the folder it works in, and some of it runs programs or allows
commands. Before the agent works in a folder, the client asks the owner whether they trust it, and asks
again when what the agent reads there has changed. Why is in
[ADR-0014](../docs/adr/0014-folder-trust.md).

Area of this file: `TRUST`.

Words used here:

- A **pair** is an adapter, by its name, and a working folder ([`ADAPTER-12`](agent-adapters.md)). One run
  of the service has one pair.
- The **configuration** of a pair is what the adapter lists as read by its agent from the repository
  ([`ADAPTER-41`](agent-adapters.md)). It consists of **items**.
- The **fingerprint** of a configuration is one value the service derives from all its items.
- A pair is **trusted** when the owner said so and `TRUST-3` has found no change since.

What an adapter lists is in [Agent adapters](agent-adapters.md#the-configuration-of-the-repository); how
the client asks is in [Conversation with the service](conversation.md#trust-in-the-folder).

## What this protects against

- **A repository that runs its own hooks, servers or rules.** The agent does not run in a folder the owner
  has not trusted (`TRUST-4`), and the owner sees first what can run or allow commands (`TRUST-7`).
- **A change that comes later**, with `git pull` or from the agent itself. The configuration is checked
  before and after every turn, and the question shows what changed (`TRUST-3`, `TRUST-7`).
- **Another repository at the same path.** Trust belongs to the folder itself, not only to its path
  (`TRUST-3`).
- **Trusting what was not shown.** The answer names the fingerprint the client showed (`TRUST-8`).
- **A stolen device key.** Revoking any device takes back all trust (`TRUST-10`).

Not protected against:

- **What the configuration refers to, and the code of the repository.** Scripts of hooks, imported files,
  files of a skill other than its description, instructions in subfolders, Git hooks, the configuration of Git and build
  scripts are not checked. The question says so ([`UI-35`](conversation.md)).
- **A process of the owner's OS user.** It can write the data directory, and can change a file between a
  check and the moment the agent reads it.
- **The adapter.** What it does not list is not shown. The owner chose it
  ([What this protects against](agent-adapters.md#what-this-protects-against) there).

## Scenarios

### S-TRUST-1. The first text in a folder

Covers: `TRUST-1`, `TRUST-4`, `TRUST-6`–`TRUST-9`, [`UI-34`–`UI-36`](conversation.md).

1. The owner starts the service with `--agent fake` in a folder that holds `fake-hooks.txt` with the line
   `lint: ./lint.sh`, and `FAKE.md`. `service.ready` carries `"folder_trusted":false`.
2. The client asks whether the owner trusts the folder. It shows the hook `lint` first, then `FAKE.md` with its
   text, and says what is not checked. Input is disabled.
3. The owner presses **Trust**. Every connection gets `folder.trust.changed`, and input is enabled.
4. The owner sends a text; the agent answers. After a restart of the service nothing is asked.

```
service → {"type":"service.ready","folder_trusted":false,…}
client  → {"type":"folder.trust.get"}
service → {"type":"folder.trust.page","adapter":"fake","folder":"/home/owner/src/project","fingerprint":"9c1e…","unchanged":0,"items":[{"path":"fake-hooks.txt","kind":"hook","name":"lint","change":"new","checked":true},{"path":"FAKE.md","kind":"instructions","change":"new","checked":true,"diff":"+Be brief."}],"next_cursor":null}
client  → {"type":"folder.trust.give","adapter":"fake","folder":"/home/owner/src/project","fingerprint":"9c1e…"}
service → {"type":"folder.trust.changed","trusted":true}
```

### S-TRUST-2. A pull brings a hook

Covers: `TRUST-3`–`TRUST-5`, `TRUST-7`.

1. The folder of `S-TRUST-1` is trusted. The owner runs `git pull`, which adds the line
   `format: ./format.sh` to `fake-hooks.txt`.
2. The owner sends a text. Every connection gets `folder.trust.changed` with `"trusted":false`, the text
   is answered with `error`, and no turn starts. The client keeps the text in the field.
3. The client asks again and shows only the hook `format`, as new, and that one item is unchanged.

### S-TRUST-3. The agent changes its instructions

Covers: `TRUST-3`, `TRUST-5`, `TRUST-7`.

1. During an answer, `FAKE.md` in the trusted folder gets one more line.
2. The answer goes on to its end. Then every connection gets `folder.trust.changed` with
   `"trusted":false`, and the client asks, showing the new line of `FAKE.md`.

### S-TRUST-4. The question is out of date

Covers: `TRUST-8`.

1. The client shows the question. Before the owner answers, a file of the configuration changes.
2. The owner presses **Trust**. The service answers with `error` and trusts nothing; the client reads the
   question again and shows the current configuration.

### S-TRUST-5. A folder made anew

Covers: `TRUST-3`, `TRUST-7`.

The owner deletes a trusted folder and clones another repository to the same path. The client asks again
and shows every item as new, also when a file is the same as before.

### S-TRUST-6. Revoking a device

Covers: `TRUST-10`, [`DEV-6`](owner-commands.md).

The owner revokes the phone while the service runs in a trusted folder. The laptop gets
`folder.trust.changed` with `"trusted":false` and asks, showing every item as new. Other folders the owner
trusted are asked about when the service next runs there.

## Requirements

- **TRUST-1.** The service MUST keep trust for each pair. A pair MUST be untrusted until the owner trusts
  it, whatever the adapter reports for [`ADAPTER-9`](agent-adapters.md) and also when its configuration
  has no items.
- **TRUST-2.** `service.ready` MUST say in `folder_trusted` whether the pair of this run is trusted. The
  service MUST check the pair as `TRUST-3` says before it sends it.
- **TRUST-3.** The service MUST check a trusted pair before every turn, before it raises a live session
  ([`SES-9`](sessions.md)), and after every answer has ended. A check asks the adapter for the configuration and compares it
  with the one the owner trusted. The pair MUST become untrusted when an item is new, gone or has another fingerprint, when
  the folder is not the one the owner trusted — its file system or its inode is another — or when the
  adapter cannot list the configuration ([`ADAPTER-43`](agent-adapters.md)). It MUST stay untrusted until
  the owner trusts it again, also when the change is undone.
- **TRUST-4.** While the pair is untrusted, the service MUST NOT start or resume a session and MUST NOT
  start a turn. A `user.message` MUST be answered with `error`; it creates no chat and leaves nothing in a
  timeline. This comes before the rules of the mode ([`SES-29`, `SES-30`](sessions.md)). Reading chats and
  changing modes MUST work as before.
- **TRUST-5.** When the pair becomes untrusted, the service MUST send `folder.trust.changed` to every
  connection, before the `error` of `TRUST-4`. It MUST let the answers under way end as they would, and
  MUST end every live session that has none, and each other one when its answer ends
  ([`ADAPTER-14`](agent-adapters.md)).
- **TRUST-6.** `folder.trust.get` MUST be answered with `folder.trust.page`: a page of the items of
  `TRUST-7`, with the adapter, the folder and the fingerprint of the configuration. Without `cursor` the
  service MUST list the configuration anew; the pages after the first MUST come from the same listing. A
  page MUST fit [`MSG-1`](conversation.md). When the adapter cannot list the configuration, the answer MUST be
  `error` with the reason the adapter gives. When an item does not fit a page alone, the answer MUST be
  `error` too.
- **TRUST-7.** The pages MUST hold every item that is new, changed or removed since the owner last trusted
  the pair, and the number of the others. They MUST be in the order of the kinds in [Item](#item), by path
  and name within a kind. When the owner never trusted the pair, when its folder is another (`TRUST-3`), or after
  `TRUST-10`, every item is new. An item of the kind `instructions` that is new or changed MUST carry its changed
  lines; changes longer than 32 KiB, as they are written in the message, MUST be cut and end with the line
  `[The rest of the changes was cut.]`.
- **TRUST-8.** On `folder.trust.give`, the service MUST list the configuration anew and trust the pair only
  when the adapter, the folder and the fingerprint are the current ones; otherwise it MUST answer with
  `error` and trust nothing. A change MUST be sent to every connection as `folder.trust.changed`. Trusting a
  pair that is trusted MUST change nothing.
- **TRUST-9.** The service MUST keep in its data directory ([`FILE-3`](owner-commands.md)), for each pair
  the owner trusted, the folder with its file system and inode, the items with their fingerprints, the text
  of the instructions, the device and the time. It MUST NOT keep the value of an environment variable.
  When the file that keeps this cannot be used, the service MUST write a warning, and every pair is
  untrusted.
- **TRUST-10.** When the owner revokes a device, the service MUST delete what `TRUST-9` keeps for every
  pair, whichever device trusted it. At start, it MUST do the same for trust given before the latest
  revocation of a device, so that a deletion that could not be saved is done then. A service that starts
  with no device registry, or an empty one, MUST delete all of it, as if a device had been revoked at that
  moment ([`FILE-6`](owner-commands.md)).
- **TRUST-11.** The service MUST NOT send the fingerprint of a single item to a client, and MUST write to
  its log only the number of items and the fingerprint of the configuration, never a path, a name or a
  text of an item ([`LOG-2`](service-log.md)).

## Messages

The exact format of each message is the JSON Schema
[`protocol/schema/crawdad-protocol.schema.json`](../protocol/schema/crawdad-protocol.schema.json).

| `type` | Direction | Fields besides `type` | Meaning |
|---|---|---|---|
| `"folder.trust.get"` | client → service | `cursor` (may be absent) | ask for a page of what the owner is asked to trust (`TRUST-6`) |
| `"folder.trust.page"` | service → client | `adapter`, `folder`, `fingerprint`, `unchanged` (a number), `items`, `next_cursor` (string or `null`) | a page of the [items](#item) |
| `"folder.trust.give"` | client → service | `adapter`, `folder`, `fingerprint` | the owner trusts what the client showed (`TRUST-8`) |
| `"folder.trust.changed"` | service → client | `trusted` (boolean) | the pair became trusted or untrusted (`TRUST-5`, `TRUST-8`) |

### Item

| Field | Value |
|---|---|
| `path` | the file, relative to the working folder; a file above it starts with `../` |
| `kind` | in this order: `hook`, `mcp_server`, `rule`, `environment`, `settings` — what can run or allow commands — then `skill`, `instructions` |
| `name` | the name of the entry in the file, such as a hook, a server or a variable; absent when the item is the whole file |
| `change` | `new`, `changed` or `removed` |
| `link` | `inside` or `outside`, when the path leads through a symbolic link, to a target inside or outside the repository; absent otherwise |
| `checked` | `false` when the content is not covered by the fingerprint ([`ADAPTER-42`](agent-adapters.md)); `true` otherwise |
| `diff` | for `instructions` that are new or changed: the changed lines, each with `+` or `-` in front (`TRUST-7`) |

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `TRUST-10` | A service that starts with no device registry keeps the trust given before. | [#130](https://github.com/artemdbondarenko/crawdad/issues/130) |
