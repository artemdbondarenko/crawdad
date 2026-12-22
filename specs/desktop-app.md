# The desktop app

The desktop app opens the client page in a window of its own instead of a browser tab. It is a thin
shell: the page is the one the service serves to every client ([`PAGE-1`](client-ui.md)), and pairing
and the conversation work as in a browser. This file says which address the app opens, what it shows
when it cannot open it, and what the page may and may not do in its window. Why it is built this way is
in [ADR-0015](../docs/adr/0015-desktop-app.md). The language of the app's own
texts is in [The language of the interface](language.md).

Area of this file: `APP`.

## What this protects against

- **Another OS user on the service's port.** While the service is not running, another OS user or a
  container can listen on its port on `127.0.0.1`. The app would hand them the device key with its
  first request. On Linux it sends nothing to a port that a program of another user serves (`APP-9`).
- **Another site in a window without an address bar.** The owner could not tell it from Crawdad, so
  the window never shows any other address (`APP-10`).
- **A page that does more than a page of Crawdad needs.** Everything not on a short list is refused
  (`APP-12`), and the page gets nothing of the app itself (`APP-11`).
- **A page that listens.** The page gets the microphone only right after a press of the owner (`APP-12`),
  and the title of the window shows that it is on ([`VOICE-5`](voice-input.md)).
- **A page left behind by someone else.** What a page stored in the app, except cookies, is gone at the
  next start (`APP-15`).
- **Control of the window from outside.** The app does not start with options that open a debugging port
  or weaken its protection (`APP-16`).
- **An app replaced on disk.** On Ubuntu the app is installed into a folder only root can write to
  (`APP-23`).

Not protected against:

- **Processes of the owner's OS user**, as in [Pairing](pairing.md). The agent cannot read the folder of
  the app on the machine of the service ([`ADAPTER-46`](agent-adapters.md)).
- **Theft of the disk.** The device key is stored unencrypted
  ([#169](https://github.com/artemdbondarenko/crawdad/issues/169)). The owner revokes the device
  with `crawdad revoke`.
- **A stolen root key.** Whoever has `ca.key` of the service can impersonate it to the app as to a
  browser that trusts the root.
- **A script in the page that waits for a press.** The app is not told when the microphone is on, so the
  sign in the title comes from the page. How such scripts are kept out is in
  [Conversation](conversation.md).
- **An old browser engine.** The app does not update itself; it only reminds the owner to build it
  again (`APP-21`).

## Scenarios

### S-APP-1. The app on the machine of the service

Covers: `APP-1`, `APP-2`, `APP-5`, `APP-20`.

1. The service runs on its default port. The owner starts the app without any settings.
2. A window opens with the pairing screen, the same as in a browser.
3. The owner runs `crawdad pair` and types the code. The chats appear. `crawdad devices` lists the
   device `Crawdad on Linux`.
4. The owner closes the window and starts the app again. It opens paired, in a window of the same size.

### S-APP-2. The app before the service

Covers: `APP-6`, `APP-7`.

1. The service is not running. The owner starts the app. The window shows `http://127.0.0.1:8460/` and
   says that the service cannot be reached and that the app keeps trying.
2. The owner starts the service. Without another action of the owner, the window shows the page.

### S-APP-3. Someone else on the port

Covers: `APP-9`.

1. On Linux, the service is not running and a program of another OS user listens on `127.0.0.1:8460`.
2. The owner starts the app. The window says that the port is used by a program of another user. That
   program gets no request from the app.
3. The program stops and the owner starts the service. The window shows the page.
4. The service stops while the page is open, and the other program takes the port again. The page tries
   to connect again; the program still gets no request.

### S-APP-4. A certificate that is not trusted

Covers: `APP-8`, `APP-19`.

1. The service serves a network address with a certificate of its own root. The owner's laptop does not
   have that root. The owner starts the app with `--address https://192.168.1.20:8460/`.
2. The window shows the address and says that its certificate is not trusted. It offers no way to open
   the page and does not try again.
3. The owner installs the root as [Remote access](../docs/remote-access.md) says and starts the app
   again. The window shows the pairing screen.

### S-APP-5. A link in the window

Covers: `APP-10`, `APP-13`.

1. The owner presses a link to `https://example.com/` on the page. It opens in the default browser; the
   window still shows Crawdad.
2. A script of a page opens ten addresses without a press of the owner. None is opened.

### S-APP-6. Starting it twice

Covers: `APP-3`, `APP-4`.

1. The app is open. The owner starts it again with another address. The open window comes to the front
   and keeps its address; no second window appears.
2. The owner closes the window. The app ends, on macOS too.

### S-APP-7. Dictating in the app

Covers: `APP-12`.

1. The owner presses the microphone button of the page. The app asks nothing, the recording starts, and the
   title of the window shows the microphone.
2. A script of a page asks for the microphone without a press of the owner, or for the microphone together
   with the camera. Both are refused.

## Requirements

### The window

- **APP-1.** The app MUST show the page the service serves at the configured address, in one window. It
  MUST NOT contain a copy of the page and MUST NOT add to it or change it.
- **APP-2.** The app MUST remember the size of its window, and its position where the operating system
  tells it to an app. Under Wayland it remembers only the size.
- **APP-3.** While the app runs, a second start by the same OS user MUST bring the open window to the
  front and end. The running app MUST NOT use the arguments of the second start.
- **APP-4.** Closing the window MUST end the app on every operating system.

### The address

- **APP-5.** The address MUST come from the argument `--address <address>`; without it, from the field
  `address` of the JSON file `settings.json` in the folder `crawdad-desktop` of the user's application
  settings (`~/.config/crawdad-desktop/` on Linux); without both, it MUST be
  `http://127.0.0.1:8460/`. The app MUST NOT write that file.
- **APP-6.** Only two forms MUST be accepted: `http://127.0.0.1:<port>` and `https://<name>[:<port>]`,
  each with or without `/` at the end. An address with a user name, a password, a path, a query or a
  fragment, any other address, and a settings file that cannot be read MUST be refused with a text that
  says what is wrong and where it came from.

### When the page cannot be opened

- **APP-7.** The app MUST show the address and the reason in the window. While the service cannot be
  reached it MUST keep trying, first after 1 second and then twice as long each time, up to 30 seconds
  between attempts.
- **APP-8.** When the certificate is not accepted, the app MUST NOT try again by itself and MUST NOT
  offer a way to open the page.
- **APP-9.** On Linux, before every connection to `127.0.0.1`, including those the page makes, the app
  MUST check that the port is served by a program of the OS user who runs the app. If it is served by
  another user, the app MUST NOT connect and MUST say so in the window when the page is not open. It
  checks again as `APP-7` says.

### What the page may do

- **APP-10.** The window MUST NOT show any address but the configured one — its scheme, name and port —
  whatever leads there: a link, a script, a redirect, a frame or a new window.
- **APP-11.** The page MUST run in the sandbox of the browser engine. It MUST have no access to the app,
  to Node.js or to files, and the app MUST NOT offer the page any interface of its own.
- **APP-12.** The page MAY write to the clipboard, go full screen and use the microphone, each only right
  after a press of the owner in the window. The microphone MUST be allowed at most once for one press, only
  to the page of the service itself and not to a frame in it, and only alone: a request that also asks for
  the camera MUST be refused. Everything else that needs a permission MUST be refused without asking,
  including reading the clipboard from a script, downloads, the camera, notifications, devices and capturing
  the screen.
- **APP-13.** An `http` or `https` address the page wants to open elsewhere MUST be opened in the default
  browser of the system, only right after a press of the owner, one address for one press. Any other
  address MUST NOT be opened.
- **APP-14.** The right mouse button MUST open a menu with Cut, Copy, Paste and Select All. On macOS the
  app MUST have a menu bar with only Quit and these editing commands; elsewhere it MUST have none. The
  app MUST NOT have keyboard shortcuts of its own.
- **APP-15.** At every start, before it opens the page, the app MUST delete everything pages have stored in
  it except cookies.
- **APP-16.** The app MUST refuse to start, and say why, with an option of the browser engine that opens a
  debugging port, turns off the sandbox or the check of certificates, or sends names to other addresses.
- **APP-17.** The app's own texts MUST NOT run scripts, and an address in them MUST be shown as text.

### Pairing and certificates

- **APP-18.** The app MUST keep the device key between starts and after an update of the app. It is a
  device of its own, apart from the browsers on the same machine.
- **APP-19.** Certificates MUST be checked by the browser engine as Chrome checks them: with the trust
  store of the operating system, on Linux with the NSS database of the user. The app MUST NOT trust the
  service's own root certificate by itself, and MUST NOT send a certificate of the owner to a server.
- **APP-20.** The app MUST name itself in `User-Agent` with `CrawdadDesktop/<version>`, from which the
  service names the device ([`PAIRCMD-6`](owner-commands.md)).

### Building and installing

- **APP-21.** From 8 weeks after the day the app was built, the app MUST remind the owner at start, at
  most once a day, to update Electron and build the app again. It MUST NOT use the network for that.
- **APP-22.** `./mvnw verify` MUST build the app for the operating system it runs on and print the SHA-256
  of the result. The archive of Electron MUST match a checksum pinned in the repository.
- **APP-23.** On Ubuntu, one command run with `sudo` MUST install the built app into `/opt/crawdad`, owned
  by root and not writable by others, together with the AppArmor profile its sandbox needs.
- **APP-24.** The license files of Electron MUST be next to the app wherever it is built or installed.

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
