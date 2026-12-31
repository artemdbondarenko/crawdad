# Development

## Requirements

- **Java 25** (a JDK, not only a runtime). On Ubuntu: `sudo apt install openjdk-25-jdk-headless`.
- git 2.45.0 or newer in the `PATH`: the service counts the changes in the working folder with it, and its
  tests make repositories.
- Nothing else. Maven, Node.js and pnpm are downloaded by the build, in the versions pinned in the
  repository.

If several Java versions are installed, point `JAVA_HOME` at Java 25 before building; the build
stops with a clear message on any older version.

## Build everything

```sh
./mvnw verify
```

This one command builds and checks the whole repository:

- compiles the Java service and runs its tests;
- validates the protocol schema;
- installs the pinned Node.js and pnpm into `clients/node/`, then lints, type-checks, tests and
  builds the clients, the [desktop app](#the-desktop-app) among them;
- fails if line coverage in any module drops below 80%;
- fails if a runtime or production dependency uses a license outside the allow-list
  ([ADR-0005](adr/0005-license-policy.md)).

CI runs the same command on every pull request. A pull request that changes only Markdown, `LICENSE`,
`.gitignore` or `mvnw.cmd` skips it, unless one of the files is `specs/client-ui.md`, which a test of the
client reads.

## Run the service

```sh
./mvnw package -DskipTests
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar --agent fake
```

`"$JAVA_HOME/bin/java"` is the Java 25 the build used: with several Java versions installed, a plain
`java` from `PATH` may be older and fails with `UnsupportedClassVersionError`. If Java 25 is the only
one and `JAVA_HOME` is not set, plain `java` works.

The service prints the address to open, `http://127.0.0.1:8460/` by default; open exactly that
address in a browser. The jar finds its dependencies in `service/target/lib/`, next to it. Stop the
service with Ctrl+C.

Send a short message to the fake agent. Check that neither message has an author label on the
page or in the accessibility tree and that the reply has no vertical line beside it.

Send `approve: hello`. Check for a small terminal icon before **Running a command** below
the request. The icon and text should pulse gently.
With reduced motion enabled, the status should stay still. Allow the request without
expanding the commands. Check that the heading says **Ran a command**. Expand it to check
the command and its status. Reopen the chat and check that the list starts closed.

With an agent that explains several commands, check that only commands are muted. Keep the
list open while a second command starts. The heading at the end of the answer should
describe the new action. Both commands should appear inside.
Collapse the list and check that all explanations and requests remain visible.

Options:

- `--agent <name>`: the agent adapter to talk to; there is no default. `fake` is built in: it answers
  `You said: <text>` and runs nothing. Other adapters are jars in `adapters/` of the data directory
  (see [Agent adapters](#agent-adapters)), such as `codex` ([The codex adapter](#the-codex-adapter)).
- `--workdir <folder>`: the folder the agent works in, the current folder by default. It must exist;
  the service does not create it.
- `--port <number>`: the port, `8460` by default; `0` picks a free port.
- `--host <private address>`: also listen on this network address, over TLS only. It takes an IPv4
  address or a host name that resolves to a private address; loopback, `0.0.0.0` and public addresses are refused.
  IPv6 is not supported yet. `127.0.0.1` is always served over plain HTTP.
- `--tls-cert <file> --tls-key <file>`: the PEM certificate and key for the `--host` address, such as
  those from `tailscale cert`. Both or neither; they need `--host`. Without them the service issues
  its own certificate.

Every refused start is one line on the error output, with no stack trace and nothing left on disk:
exit code 2 for a wrong option, 1 for anything else, such as an unusable certificate, a port in use
or a second instance ([specs/service-start.md](../specs/service-start.md)). Remote access step by
step: [remote-access.md](remote-access.md).

To check the pinned question, send a long paragraph to the fake agent. Scroll until the question
leaves the history. Its preview should sit above the scrollable area. Scroll back to the original
and check that the preview disappears without moving the top edge of the history or resizing its scrollbar.

### Agent adapters

An adapter that does not come with the service is one jar in `$XDG_DATA_HOME/crawdad/adapters/`
(by default `~/.local/share/crawdad/adapters/`), chosen with `--agent <name>`. How to write, build
and test one: [adapters.md](adapters.md).

### The codex adapter

The module `codex-adapter` builds the adapter `codex`, which runs Codex CLI
([specs/codex-adapter.md](../specs/codex-adapter.md), [ADR-0008](adr/0008-codex-cli-adapter.md)).
It needs Codex CLI on `PATH`, signed in with an OpenAI API key:

```sh
npm install -g @openai/codex
printenv OPENAI_API_KEY | codex login --with-api-key
```

Build the jar, put it into the folder of adapters and start the service in the folder of a
repository:

```sh
./mvnw package -DskipTests
install -d -m 700 ~/.local/share/crawdad/adapters
install -m 644 codex-adapter/target/codex-adapter-0.1.0-SNAPSHOT.jar ~/.local/share/crawdad/adapters/
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar --agent codex --workdir ~/src/project
```

Codex works in the mode of the chat: in **Ask before changes** it only reads the working folder and asks
before it runs a command, changes a file or needs more permissions; in **Work in the folder** it also
changes files and runs commands there without asking (`CODEX-22`). The client shows each request with its options; the owner
allows or declines it there, and **Stop** stops the answer. Without Codex CLI on `PATH`, or when it is not signed in, the
service refuses to start and says what to do. Tokens are billed to the owner's API key.

**Copy** at a block of code in an answer takes the code as the agent wrote it. Read it before you paste it into a
terminal: many terminals run every line of a pasted text at once, so several lines start before you can stop them.

### Pair a device

Every connection needs a paired device, also on `127.0.0.1`. The owner's commands run from the same
jar, with the service running. There is no `crawdad` wrapper yet:

```sh
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar pair [--name <name>]
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar devices [--all]
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar revoke <name>
"$JAVA_HOME/bin/java" -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar tls export-ca
```

- `pair` prints a six-digit code, valid for 5 minutes, and a link `http://127.0.0.1:<port>/#pair=<code>`.
  With `--host` it also prints a QR code and the network link. Open the link and press
  **Pair this device**. `pair` then waits and prints the result: the device name, address and
  browser, or that the code expired, burned after wrong attempts (with their addresses) or was
  replaced by a newer `pair`. Exit code 0 only when a device paired, otherwise 1; Ctrl+C stops
  waiting, and the code stays valid. A new `pair` replaces the previous code. Without `--name`, the
  name comes from the browser and the OS.
- `devices` lists the active devices: name, pairing time, last sign-in, address, browser and
  listener (`loopback` or `network`). `--all` adds revoked devices with the revocation time.
- `revoke <name>` revokes an active device and closes its open connections at once. An unknown
  name prints the active devices; exit code 1.
- `tls export-ca` prints the service's own root certificate, for installing on devices; see
  [remote-access.md](remote-access.md#with-the-services-own-root).

When the service is not running, the commands say so, with the command to start it (fill in the
adapter for `--agent <name>`), and exit with 1.
When the control socket is there but cannot be reached, for example for its permissions, they say
that instead. Every failure is one line on the error output with no stack trace and exit code 1;
wrong arguments exit with 2 ([specs/owner-commands.md](../specs/owner-commands.md)).

### Files

- Data: `$XDG_DATA_HOME/crawdad/` (by default `~/.local/share/crawdad/`): `devices.json` with the
  paired devices (only a hash of each key), `sessions.json` with the list of chats, `timelines/` with
  their conversations and a `.draft` for each answer under way, `pictures/` with the pictures of the
  chats and, in `new/`, those that wait for their message, `new-chat-modes.json`,
  `folder-trust.json`, `tls/` with the service's own root, and `speech/` with the engine and the model
  of voice input.
- Control socket: `$XDG_RUNTIME_DIR/crawdad/control.sock`, next to the instance lock `crawdad.lock`.
  Without `XDG_RUNTIME_DIR`, both go to `run/` inside the data directory, and the service logs a
  WARNING.

Directories are created 0700 and files 0600, so other OS users cannot read them or use the socket.

The path of the control socket must fit the operating system's limit for a socket path: 107 bytes
on Linux. With a longer path the service does not start: it prints one line with the path, its
length and the limit, and asks for a shorter `XDG_RUNTIME_DIR`. Set `XDG_RUNTIME_DIR` to a short
directory of your own with mode 0700, such as `/run/user/<uid>`. Never use a shared directory such
as `/tmp`: another OS user can put their own socket there in place of the service's, and your
commands would talk to it. Without `XDG_RUNTIME_DIR` the socket is in `run/` inside the data
directory, so a long data directory hits the limit too. The fix is the same: set a short
`XDG_RUNTIME_DIR` of your own, and keep the data directory where it is.

**One service per OS user.** A second service of the same user does not start
("Crawdad is already running"). Services of two OS users on one machine are not supported.

### The look of the page

The page is put together from widgets placed by a layout and dressed by a style, which come in a
UI package ([ADR-0010](adr/0010-client-ui-widgets-layouts-styles.md)). The built-in package
`default` is in `clients/desktop/public/ui/`. To change the page without building anything, put a
package of your own in `ui/<name>/` of the data directory (by default
`~/.local/share/crawdad/ui/<name>/`): `layout.json`, and optionally `layout.css`, `style.css` and
the fonts and pictures they use. The service uses `ui/current/`, or the only subfolder of `ui/`,
and says at start which package is active. A paired device gets it under `/ui/`; changes to its
files show on the next reload of the page, a change of the folder at the next start. The format
and the rules are in [The client page](../specs/client-ui.md).

### The desktop app

`clients/desktop-shell` is the Electron shell around the page of the service
([specs/desktop-app.md](../specs/desktop-app.md), [ADR-0015](adr/0015-desktop-app.md)). The first build
downloads Electron, about 120 MB, and checks it against the checksums in the npm package `electron`.
The build puts the app and an archive of it into `clients/desktop-shell/dist/` and prints the SHA-256 of
the archive. How to install and start it: [README](../README.md#desktop-app).

CI also runs the smoke tests: a test build of the app, which tools can drive, starts with the service
and the agent `fake`. The test build goes to `dist/test/`; never install it or pair it with a real
service. To run them yourself after `./mvnw package`, inside `clients/`:

```sh
pnpm --filter @crawdad/desktop-shell smoke
```

To update Electron, change its version in `clients/desktop-shell/package.json`, run `pnpm install` in
`clients/`, then build. Versions and their support: [schedule](https://releases.electronjs.org/schedule).
A new major version may bring a new fuse: the build stops until it is set in
`clients/desktop-shell/src/build/package-options.ts`.

### Voice input

`speech install` puts the engine and the model of voice input into the data directory
([README](../README.md#voice-input), [specs/voice-input.md](../specs/voice-input.md),
[ADR-0017](adr/0017-voice-input.md)). The tests need neither them nor a microphone: a stand-in process
plays the recognizer, and the smoke test of the desktop app uses the microphone Chromium simulates.

One test runs the real engine, and only when you ask for it. Install the recognizer, then name a folder of
recordings, each `<name>.wav` (16000 samples a second, one channel, 16 bit) with the words said in it in
`<name>.txt`:

```sh
CRAWDAD_REAL_SPEECH=<folder> ./mvnw -pl service -am test -Dtest='ModeTest,ProtocolCodecTest,RealSpeechTest'
```

The two other tests are there because Maven wants at least one in every module it builds.

To update the engine or the model:

1. Change the addresses, sizes, checksums and the version in `SpeechFiles`.
2. Compare the offsets in `SherpaLayout` with the C header of the new engine: they hold for one version only.
3. Replace the texts in `service/src/main/resources/speech/licenses/` with those of the new version, and
   check its list of third-party components ([ADR-0005](adr/0005-license-policy.md), decision 6).
4. Install it and run the test above.

## Repository layout

| Path | What it is |
|---|---|
| `adapter-api/` | what an agent adapter is built against ([ADR-0007](adr/0007-agent-adapter-plugins.md), [adapters.md](adapters.md)) |
| `codex-adapter/` | the adapter `codex`, a jar for the folder of adapters ([ADR-0008](adr/0008-codex-cli-adapter.md)) |
| `service/` | Java service |
| `protocol/` | JSON Schema of the messages between the service and its clients, and test examples both sides share |
| `clients/` | pnpm workspace: `shared/`, `desktop/` (the page), `desktop-shell/` (the desktop app), and `tools/` for build tooling |
| `specs/` | specifications |
| `docs/adr/` | architecture decision records |

## Working on the clients

Inside `clients/`, pnpm can be used directly. This needs Node.js and pnpm installed locally; the
versions the build uses are pinned in `clients/pom.xml` (`node.version`, `pnpm.version`).

```sh
cd clients
pnpm install
pnpm lint            # ESLint and Prettier
pnpm typecheck
pnpm test            # Vitest with coverage
pnpm build
pnpm licenses:check  # licenses of production dependencies
pnpm --filter @crawdad/desktop dev   # desktop client with live reload
```

## Tests and requirements

A test names the requirements of [`specs/`](../specs/) it checks, so that a requirement can be
followed to its tests and back:

- **Java** (service, protocol): a JUnit tag per requirement, `@Tag("PAIR-8")`.
- **TypeScript** (clients): the identifiers in front of the test name,
  `it("SCREEN-2, SCREEN-3: fills the code from a pairing link", …)`.

The tests of the adapter `codex` run against a stand-in that speaks the protocol of Codex CLI. One
test asks the real Codex CLI on `PATH` a question, and others check what only the real one can, such as
that a script of the working folder cannot read a place of device keys; they run only with
`CRAWDAD_REAL_CODEX=1`, need Codex CLI signed in, and cost a few cents of tokens.

To find the tests of a requirement, search for its identifier:

```sh
git grep -n -e '@Tag("PAIR-8")' -e '"PAIR-8[,:]' -e ', PAIR-8[,:]'
```

## Changes

Every change goes through a pull request. A pull request holds one change with one meaning, as a
single commit with a one-line message in the imperative mood.
