# ADR-0015: The desktop app is a thin Electron shell around the page of the service

- **Status:** Accepted
- **Date:** 2026-12-20
- **Refines:** decision 3 of [ADR-0002](0002-service-and-thin-clients.md), decision 1 of
  [ADR-0010](0010-client-ui-widgets-layouts-styles.md)

## Context

[Issue #163](https://github.com/artemdbondarenko/crawdad/issues/163) asks for the client as a separate
desktop application on Windows, macOS and Linux. ADR-0010 already decided that every shell loads the same
page from the service and that what a shell may do is decided with that shell.

Facts that shape the answer:

- The page shows requests for approval. Whoever controls the window can allow actions of the agent in the
  owner's name.
- A window has no address bar, so the owner cannot see that another site is shown in it.
- On `127.0.0.1` there is no TLS ([ADR-0006](0006-tls-on-private-network-addresses.md)). Other OS users
  and containers on the host's network are not trusted, and any of them can take the port while the
  service is not running.
- Electron brings its own Chromium. It is not updated by the system, and each major version is supported
  for about half a year.
- Ubuntu denies unprivileged user namespaces, which the sandbox of Chromium needs, to programs without an
  AppArmor profile. A profile on a path the owner can write to lifts that limit for any program put
  there.

## Decision

1. **Electron.** The shell is a package of its own, `clients/desktop-shell`, in TypeScript. The page stays
   in `clients/desktop`.

2. **The shell gives the page nothing.** No preload script, no channel between the page and the main
   process, sandbox and context isolation on, no Node.js in the page. One rule — the same scheme, name and
   port — holds for links, scripts, redirects, frames and new windows. Permissions are one closed list,
   applied both when the page asks for a permission and when the engine checks one.

3. **The owner of the port is checked.** On Linux, where the service runs, the shell checks before every
   connection to `127.0.0.1`, including those of the page, that a program of the same OS user listens
   there.

4. **Certificates are the engine's business.** The shell neither checks nor trusts certificates itself. The
   root of the service is trusted only when the owner has installed it, as for a browser.

5. **Built with everything else, not published.** `./mvnw verify` builds the app for the current operating
   system. Builds are not signed, not published and do not update themselves; 8 weeks after a build,
   about as often as Electron releases a major version, the app reminds the owner to update Electron
   and build it again. The archive of Electron is checked against the checksums in the npm package
   `electron`, which `pnpm-lock.yaml` pins.

6. **On Ubuntu the app is installed into `/opt/crawdad`,** owned by root, and its AppArmor profile names
   only that path.

7. **No debugging in the app the owner uses.** It refuses the options that open a debugging port or weaken
   its protection. Automated tests use a separate test build of the same code, which is never installed.

## Consequences

- The page is checked in one engine on the three systems, and tests written for Chromium apply to the app.
- Every build downloads about 120 MB once per version of Electron, in CI too.
- An update of Electron is a change of the repository, a build and, on Ubuntu, an installation with `sudo`.
- Between the check of the port and the connection there is a short gap. A port forwarded by a program of
  another user, such as a container runtime, is refused.
- The device key is stored unencrypted until
  [#169](https://github.com/artemdbondarenko/crawdad/issues/169).
- The runtime of Electron contains LGPL code; [ADR-0005](0005-license-policy.md) allows it as an exception.

## Alternatives considered

- **Tauri.** Not chosen: it uses the engine of each system, so every change of the page would have to be
  checked in two more engines, and it adds Rust and system packages to the build.
- **A window of the installed browser.** Not chosen: it needs Chrome or Edge, and the browser, not Crawdad,
  decides what the page may do.
- **The shell checks the root of the service itself.** Not chosen: the shell would have to repeat the whole
  check of a certificate, and a mistake there lets in anyone on the network. Comparing only the
  fingerprint of the root is not enough, because the service sends its root to everyone who connects.
- **An AppArmor profile on the build folder, or no sandbox.** Not chosen: the first opens user namespaces
  to every program of the owner, the second removes the protection of the window.

## Sources

Checked on 2026-12-20:

- [Electron: Security](https://www.electronjs.org/docs/latest/tutorial/security),
  [session](https://www.electronjs.org/docs/latest/api/session),
  [webRequest](https://www.electronjs.org/docs/latest/api/web-request),
  [Release timelines](https://www.electronjs.org/docs/latest/tutorial/electron-timelines).
- [Chromium: AppArmor user namespace restrictions](https://chromium.googlesource.com/chromium/src/+/main/docs/security/apparmor-userns-restrictions.md).
