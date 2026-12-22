# Pairing and the device key

A browser talks to the service only after it has been paired. The owner gets a one-time code on the
service machine and enters it on the client page. Unless it is the very first device, the owner then
confirms the new one on a device that is already paired. Only then the service answers with a device
key, kept by the browser in a cookie. From then on the browser is a *device* of the owner on that
address.

Areas of this file: `PAIR` (the code and its exchange for a key), `KEY` (the device key and the
device check), `SCREEN` (the pairing screen of the client).

The owner gets a code with `crawdad pair` on the service machine, and lists and revokes devices
with `crawdad devices` and `crawdad revoke`, as [Owner's commands](owner-commands.md) describes. A
scenario here says only that the owner gets a code on the service machine. Using the key on the
WebSocket, and the request to confirm a new device that the clients of paired devices get, are in
[Conversation with the service](conversation.md).

## What this protects against

- **Anyone who can reach the service but is not the owner** — another user of the same computer, or
  another device in the owner's VPN. Without a code from the service machine they cannot get a key.
  Other users of the computer are not only people: system services, containers run with
  `--network host` and any software running under another OS user all reach `127.0.0.1` too.
  Guessing is hopeless: one code at a time, six digits, five minutes, and five wrong attempts from all
  sources together burn it (`PAIR-2`–`PAIR-5`).
- **A foreign web page in the owner's browser.** It cannot spend the owner's attempts or pair itself:
  the code exchange checks `Origin` and `Host` before it looks at the code (`PAIR-7`). A link with a
  code fills in the field but sends nothing until the user presses the button (`SCREEN-3`).
- **Theft of the key by scripts of a page.** The key is in an `HttpOnly; SameSite=Strict` cookie
  (`KEY-2`), and the service stores only its hash (`KEY-3`).
- **Leaking the code.** A code in a link travels in the URL fragment, which the browser never sends
  to the server (`SCREEN-2`).
- **Processes of the OS user who runs the service, such as an agent working without asking.** They
  can get a code on the service machine, but a code alone gives no key: a device that is already
  paired confirms the new one (`PAIR-17`). A process that enters the code before the owner, or reads
  the owner's code, is caught by the check value: the request to confirm shows the value of the
  device that entered the code, and the owner compares it with the one on their own screen
  (`PAIR-20`). While a confirmation is awaited, no new code is given, so the process cannot replace
  the owner's code (`PAIR-19`). Revoking every device does not help it either: once the service has
  held a device, pairing needs a confirmation for good (`PAIR-16`).

Not protected against:

- **Processes of the OS user who read the key of a paired device** from the browser profile or from
  the files of the desktop app, or act through the owner's graphical session. They act as that
  device, and can confirm their own pairing. The agent cannot read the places where the browsers and the
  app Crawdad knows keep keys ([`ADAPTER-46`](agent-adapters.md)); other browsers, profiles outside
  their usual folders, copies of a profile, servers of tools of the agent and the owner's own programs
  can.
- **Processes of the OS user who write into the data directory of the service.** Deleting the device
  list while the service is stopped makes the next device the first one (`PAIR-16`); the owner does
  so by hand on purpose ([`FILE-3`](owner-commands.md)).
- **A paired device in foreign hands.** It gets the requests to confirm too and can decline a pairing
  of the owner, or confirm a foreign one. The owner revokes the lost device first and pairs again.
- **Other web servers on the same host.** Browsers send a cookie to every port of its host, so the
  key cookie also reaches any other server the owner opens on the same host name or address, such as
  another local web app on `127.0.0.1`. The port in the cookie's name only keeps services on
  different ports from overwriting each other's keys; it does not hide the key from them.

## Scenarios

### S-PAIR-1. Pairing the browser on this machine

Covers: `PAIR-1`, `PAIR-6`, `PAIR-7`, `PAIR-16`, `KEY-1`, `KEY-2`, `KEY-6`, `SCREEN-1`, `SCREEN-4`,
`SCREEN-6`.

The service has never had a paired device: this is the first one.

1. The owner opens `http://127.0.0.1:8460/` in a browser that has not been paired. The page asks
   `GET /device`, gets `401` and shows the pairing screen instead of the conversation.
2. The owner gets a code on the service machine, `123456`, and enters it on the page.
3. The page sends it together with a check value it has just chosen; the service answers `204` at
   once and sets the key cookie. No confirmation is asked and no waiting screen is shown. The page
   loads again and shows the conversation.
4. The owner reloads the page and restarts the browser. The page asks `GET /device`, gets `200`,
   and goes straight to the conversation; no code is asked again.

```
GET /device
Host: 127.0.0.1:8460
                                       → 401 {"error":"not_paired"}

POST /pair
Host: 127.0.0.1:8460
Origin: http://127.0.0.1:8460
{"code":"123456","check":"KXRT"}
                                       → 204
                                         Set-Cookie: crawdad_device_8460=<key>; Path=/; Max-Age=34560000; HttpOnly; SameSite=Strict

GET /device
Host: 127.0.0.1:8460
Cookie: crawdad_device_8460=<key>
                                       → 200 {"name":"Firefox on Linux"}
                                         Set-Cookie: crawdad_device_8460=<key>; Path=/; Max-Age=34560000; HttpOnly; SameSite=Strict
```

### S-PAIR-2. Pairing a phone by a link

Covers: `PAIR-1`, `PAIR-17`, `KEY-2`, `KEY-5`, `SCREEN-2`, `SCREEN-3`.

1. The service runs with a network address, `https://laptop.example.ts.net:8460/`, and the owner's
   laptop is paired already. The owner gets a
   code on the service machine together with a link, also offered as a QR code:
   `https://laptop.example.ts.net:8460/#pair=123456`.
2. The owner opens the link on the phone. The pairing screen shows the code already in the field;
   nothing is sent yet. The `#pair=…` part disappears from the address bar.
3. The owner presses **Pair this device** and confirms the phone on the laptop, as `S-PAIR-7`
   shows. The phone is paired; its cookie is `__Host-crawdad_device_8460`, with `Secure`.
4. In the requests that reach the service, the code appears only in the body of `POST /pair`, never
   in a URL.

### S-PAIR-3. Wrong codes

Covers: `PAIR-3`–`PAIR-5`, `PAIR-8`.

1. The owner has a valid code and has not entered it yet. Someone else in the VPN enters wrong codes on the pairing screen; each
   gets `401 {"error":"invalid_code"}` and a warning with their address in the service log.
2. After the fifth wrong attempt the code is burned: the owner's correct code now gets the same
   `401`. The owner needs a new code.
3. In a separate run, the owner makes two mistakes and then enters the right code: the device is
   paired, after a confirmation unless it is the first one.
4. Entering six digits when no code is valid, or after the code expired, gets the same `401` and adds
   no device.

### S-PAIR-4. A foreign page sends codes

Covers: `PAIR-7`, `SCREEN-3`.

1. The owner has a valid code. A foreign page open in the owner's browser posts codes to
   `http://127.0.0.1:8460/pair` and opens `http://127.0.0.1:8460/#pair=000000` in new windows.
2. Every post is refused with `403` before the code is looked at; no attempt is spent. The opened
   pages only fill in the field.
3. A page that reaches the service through its own name pointing at `127.0.0.1` is refused by
   `Host` the same way.
4. The owner's own code then pairs the owner's device.

### S-PAIR-5. A code pairs one device

Covers: `PAIR-3`, `PAIR-8`.

1. The owner gets a code on the service machine and pairs a laptop with it, confirming it on a paired
   device.
2. The owner enters the same code on a phone. It gets `401 {"error":"invalid_code"}`, as any wrong
   code does, and the phone stays on the pairing screen.
3. To pair the phone, the owner gets a new code.

### S-PAIR-6. A new code ends the previous one

Covers: `PAIR-2`, `PAIR-13`, `PAIR-14`.

1. The owner gets code A on the service machine, and then code B. B differs from A.
2. Entering A gets `401 {"error":"invalid_code"}`; entering B pairs the device.
3. The owner gets code C and then restarts the service. Entering C gets the same `401`: no code
   survives a restart. The owner gets a new code from the running service.

### S-PAIR-7. A paired device confirms the new one

Covers: `PAIR-6`, `PAIR-17`, `PAIR-18`, `PAIR-20`, `SCREEN-6`, `SCREEN-7`.

1. The owner's laptop is paired, and its client is open. The owner runs `crawdad pair --name phone`
   and opens the link on the phone.
2. The phone sends the code with its check value, `KXRT`. The answer does not come yet: after a
   second the phone shows the waiting screen with `KXRT` and says that it waits for a confirmation
   on a paired device, at most five minutes from `crawdad pair`.
3. The client on the laptop shows the request to confirm: the name `phone`, the address the phone
   came from, its `User-Agent`, the check value `KXRT` and the time left.
4. The owner sees the same `KXRT` on both screens and confirms on the laptop. The phone gets `204`
   with the key cookie and shows the conversation.

```
POST /pair
Host: laptop.example.ts.net:8460
Origin: https://laptop.example.ts.net:8460
{"code":"123456","check":"KXRT"}
                                       … waits for the owner's answer on the laptop …
                                       → 204
                                         Set-Cookie: __Host-crawdad_device_8460=<key>; Path=/; Max-Age=34560000; HttpOnly; SameSite=Strict; Secure
```

### S-PAIR-8. The owner declines

Covers: `PAIR-18`, `PAIR-21`, `SCREEN-8`.

1. The laptop is paired; a tablet enters a code and waits, as in `S-PAIR-7`. The service log has no
   entry about the right code yet.
2. The owner declines the request on the laptop. The tablet gets `403 {"error":"declined"}` at once,
   says that the pairing was declined on a paired device and stays on the pairing screen. No device
   is added. The service log gets one entry: the tablet's name, its address and that the pairing was
   declined.
3. The code is used up. To pair the tablet, the owner gets a new code; the tablet sends a new check
   value with it.

### S-PAIR-9. Nobody confirms in time

Covers: `PAIR-3`, `PAIR-18`, `SCREEN-8`.

1. The owner gets a code and enters it on a phone four minutes later. The request to confirm on the
   laptop shows about one minute left.
2. Nobody answers. When five minutes from `crawdad pair` are over, the phone gets
   `403 {"error":"not_confirmed"}` at once and says that the pairing was not confirmed in time, not
   that the code is wrong. No device is added.
3. The same happens when no client of a paired device is open, and when the last active device is
   revoked while the phone waits: then the phone gets `403 {"error":"not_confirmed"}` at once.

### S-PAIR-10. The new device leaves

Covers: `PAIR-18`, `PAIR-22`, `SCREEN-5`.

1. A phone waits for a confirmation, as in `S-PAIR-7`. The owner reloads the page on the phone, or
   the phone loses the network.
2. The service ends the wait at once: no device is added and the request to confirm closes on the
   laptop. The code is used up; the owner gets a new one.
3. A phone that lost its request says that the service could not be reached. A waiting request is
   not cut by the service for being idle: only the end of the term ends it.

### S-PAIR-11. Someone else enters the code first

Covers: `PAIR-17`, `PAIR-19`, `PAIR-20`.

1. The owner runs `crawdad pair`. A process on the service machine reads the code and sends it first,
   with a check value of its own, `QWPZ`.
2. The laptop shows a request with a browser the owner does not expect and the value `QWPZ`. The
   owner's phone, entering the same code, gets `401 {"error":"invalid_code"}` and shows no value to
   compare. The owner declines; the process gets `403 {"error":"declined"}` and no key.
3. While the process waits, it cannot get a new code to try again: `crawdad pair` refuses until the
   wait ends ([`PAIRCMD-3`](owner-commands.md)). Its wrong codes do not end the wait.

### S-PAIR-12. A pairing screen of an older version

Covers: `PAIR-8`, `SCREEN-4`.

1. A phone shows a pairing screen loaded before the service was updated. It sends `{"code":"123456"}`
   with no check value.
2. The service answers `401 {"error":"invalid_code"}` and counts a wrong attempt, also when the
   service has never had a device. The owner reloads the page and enters the code again.

### S-PAIR-13. The device cannot be saved after the confirmation

Covers: `PAIR-9`, `SCREEN-5`.

1. The disk of the service is full. A phone waits, and the owner confirms it on the laptop.
2. The phone gets `500 {"error":"server_error"}`, says that the service refused the pairing and stays
   on the pairing screen. The code is used up; the error is in the service log.

### S-KEY-1. One browser, two addresses

Covers: `KEY-4`, `KEY-5`.

1. The browser on the service machine is paired on `http://127.0.0.1:8460/`.
2. The owner opens the network address `https://laptop.example.ts.net:8460/` in the same browser.
   `GET /device` there answers `401`: the key of the loopback address does not work on the network
   address. The page shows the pairing screen.
3. After pairing with a second code, the browser is two devices, one on each address.

### S-KEY-2. Scripts of the page do not see the key

Covers: `KEY-2`.

1. A browser is paired on `http://127.0.0.1:8460/`, and the client is connected.
2. In the developer console of the client page, the owner lists the cookies scripts can read
   (`document.cookie`). The key cookie is not among them.
3. The client keeps working: the browser attaches the key to `GET /device` and to the WebSocket
   handshake by itself. A script injected into the page could not read the key and carry it away.

## Requirements

### The code and its exchange

- **PAIR-1.** The owner MUST be able to get a pairing code only on the service machine. A code is
  exactly six ASCII digits, chosen at random.
- **PAIR-2.** At most one code MUST be valid at a time: getting a new code ends the previous one.
- **PAIR-3.** A code MUST be valid for 5 minutes and MUST pair at most one device.
- **PAIR-4.** A wrong attempt MUST be counted against the valid code, from all sources together. The
  fifth wrong attempt MUST burn the code: after it, the right code is refused too. Fewer than five
  wrong attempts do not stop the right code.
- **PAIR-5.** An attempt when no code is valid MUST be refused like a wrong code. It is not counted
  against any later code.
- **PAIR-6.** `POST /pair` with a valid body (`PAIR-8`) and a valid code MUST pair a new device and
  answer `204` with the key cookie (`KEY-2`): at once for the first device (`PAIR-16`), and only after
  a confirmation for any other (`PAIR-17`).
- **PAIR-7.** `POST /pair` MUST check `Origin` and `Host` against the site of the address it arrived
  on ([`NET-9`](network.md)), as the WebSocket handshake does, before it looks at the body. A
  mismatch, or a missing `Origin`, MUST be answered `403 {"error":"forbidden"}` and MUST NOT count
  as an attempt.
- **PAIR-8.** The body of `POST /pair` MUST be the JSON object `{"code":"<code>","check":"<check
  value>"}`, with these two members only, each once. A wrong, expired, used or burned code MUST be
  answered `401 {"error":"invalid_code"}`; the answer MUST NOT say which of these it was. So MUST a
  body that is not that JSON object, that is larger than 1 KiB, whose `code` is not a string of
  exactly six ASCII digits, or whose `check` is missing or is not a string of exactly four ASCII
  capital letters `A`–`Z`; each counts as a wrong attempt, also when the service has never had a
  device. A code that a waiting device has entered (`PAIR-17`) is used. Every wrong attempt MUST be written to the service log with the address it came
  from; repeated attempts from one address are aggregated as
  [`LOG-5`](service-log.md) says.
- **PAIR-9.** When the service cannot save the new device after a correct code and, if one is needed,
  a confirmation, it MUST answer `500 {"error":"server_error"}`; the code stays used.
- **PAIR-10.** Codes and keys MUST NOT be written to the service log.
- **PAIR-13.** A code and a wait for a confirmation MUST be kept only in the memory of the service,
  never in a file. A restart of the service MUST end the valid code and the wait; no device is added.
- **PAIR-14.** A new code MUST differ from the code it ends (`PAIR-2`), so that the digits of the
  previous code never pair.

### Confirming a new device

- **PAIR-16.** A device MUST be paired without a confirmation only when the device list of the
  service has never held a device, active or revoked. Once it has, every pairing MUST need a
  confirmation, also after every device was revoked. The list is empty again only when the owner
  deletes it by hand ([`FILE-3`](owner-commands.md)).
- **PAIR-17.** When a confirmation is needed, a valid code MUST NOT give a key yet. The service MUST
  use the code up, hold `POST /pair` open and ask every client of an active device connected at that
  moment to confirm the new device ([Conversation with the service](conversation.md)). Wrong attempts
  made meanwhile MUST be handled as `PAIR-4` and `PAIR-8` say, and MUST NOT end the wait.
- **PAIR-18.** The wait MUST end at once with the first of these, and `POST /pair` MUST be answered
  so:
  - a client confirms: the device is paired, `204` with the key cookie (`PAIR-6`);
  - a client declines: `403 {"error":"declined"}`;
  - the term of the code ends (`PAIR-3`, counted from when the code was given, not from when it was
    entered): `403 {"error":"not_confirmed"}`;
  - no active device is left, because the last one was revoked: `403 {"error":"not_confirmed"}`;
  - the request of the new device breaks, such as when the page is reloaded or the network is lost:
    no answer, no device.

  No device is added unless a client confirms.
- **PAIR-19.** At most one wait MUST be open at a time. While it is open, the service MUST NOT give a
  new code ([`PAIRCMD-3`](owner-commands.md)), and the valid code stays the one the waiting device
  entered.
- **PAIR-20.** The check value is chosen by the client page of the new device (`SCREEN-6`). The
  service MUST show it unchanged in the request to confirm. It is not a secret: it lets the owner
  check that the request comes from the device in their hands.
- **PAIR-21.** The service MUST NOT write to its log that a right code was entered while the wait is
  open. When the wait ends, it MUST write one entry: the name and the address of the new device and
  how the wait ended ([The service log](service-log.md)). The check value MUST NOT be written to the
  log.
- **PAIR-22.** The service MUST NOT close the connection of a waiting `POST /pair` for being idle
  before the wait ends.

### The device key

- **KEY-1.** Each paired device MUST get its own key: 32 random bytes, encoded as base64url.
- **KEY-2.** The key MUST be sent in the cookie `crawdad_device_<port>` on the loopback address and
  `__Host-crawdad_device_<port>` on the network address, where `<port>` is the port of that address.
  The cookie MUST have `Path=/`, `Max-Age=34560000` (400 days), `HttpOnly` and `SameSite=Strict`,
  and on the network address also `Secure`.
- **KEY-3.** The service MUST store only the SHA-256 hash of a key, never the key itself.
- **KEY-4.** A key MUST work only on the address where its device was paired: loopback or the
  network address.
- **KEY-5.** A browser that is paired on both addresses MUST be two devices, each with its own key.
- **KEY-6.** `GET /device` MUST check `Host` against the site of the address, and `Origin` only when
  the request has one; a mismatch MUST be answered `403 {"error":"forbidden"}`. With a cookie that
  holds a key of an active device paired on this address, it MUST answer `200 {"name":"<device
  name>"}` and set the same cookie again, with a fresh `Max-Age`. Otherwise it MUST answer
  `401 {"error":"not_paired"}` and leave the cookie as it is.
- **KEY-7.** When a browser sends several cookies with the key cookie's name, the service MUST
  accept the request if any of them holds a working key.
- **KEY-8.** Each device MUST have a name, unique among active devices; `GET /device` returns it.
  How the name is chosen is in [Owner's commands](owner-commands.md) (`PAIRCMD-6`,
  `PAIRCMD-7`).

### HTTP of pairing

- **PAIR-11.** `/pair` MUST accept only `POST` and `/device` only `GET`; any other method MUST be
  answered `405 {"error":"method_not_allowed"}`.
- **PAIR-12.** Every answer of `/pair` and `/device` MUST carry `Cache-Control: no-store`.
- **PAIR-15.** `POST /pair` MUST read its body as JSON whatever its `Content-Type`. A foreign page can
  send that body without a preflight; it is kept out by `Origin` (`PAIR-7`), not by the content type.

### The pairing screen

- **SCREEN-1.** Before it connects, the client MUST ask `GET /device`. On `401` it MUST show the
  pairing screen — a field for the code and the button **Pair this device** — instead of the
  conversation.
- **SCREEN-2.** When the page address has the fragment `#pair=<code>`, the client MUST put the code
  into the field and remove the fragment from the address bar, keeping the path and query and adding
  no entry to the browser history. When the fragment holds anything but six digits, the field MUST
  stay empty.
- **SCREEN-3.** The client MUST send a code only when the user presses **Pair this device**, never
  by itself.
- **SCREEN-4.** On `204` the client MUST leave the pairing screen and connect. It does so by loading
  the page again, so that the page takes the UI package of the owner ([`UIPKG-4`](client-ui.md)). On
  `401` it MUST say that the code is not valid and keep the screen.
- **SCREEN-5.** On any other answer of `POST /pair` — `403` with another `error` than in `SCREEN-8`,
  `5xx` or another code — the client MUST say that the service refused the pairing; when no answer comes, that the service could not be
  reached. In both cases it MUST keep the screen and MUST NOT send the code again by itself. The
  wording is not part of the contract.
- **SCREEN-6.** Each time the user presses **Pair this device**, the client MUST choose a new check
  value — four capital letters `A`–`Z` from a cryptographic random source — and send it with the
  code (`PAIR-8`).
- **SCREEN-7.** When no answer has come within one second, the client MUST show the waiting screen:
  the check value, and that it waits for a confirmation in a client open now on a paired device, for
  at most five minutes from when the code was given. It MUST NOT show a countdown: the page does not
  know when the code was given. It MUST NOT send the code again while it waits. The wording is not
  part of the contract.
- **SCREEN-8.** On `403 {"error":"declined"}` the client MUST say that the pairing was declined on a
  paired device; on `403 {"error":"not_confirmed"}`, that it was not confirmed in time. Both MUST
  differ from what it says on `401`, and in both cases it MUST keep the pairing screen and MUST NOT
  send the code again by itself. The wording is not part of the contract.

## Messages

| Request | Body | Answers |
|---|---|---|
| `POST /pair` | `{"code":"123456","check":"KXRT"}` | `204` + key cookie; `401 {"error":"invalid_code"}`; `403 {"error":"forbidden"}`; `403 {"error":"declined"}`; `403 {"error":"not_confirmed"}`; `500 {"error":"server_error"}` |
| `GET /device` | — | `200 {"name":"…"}` + key cookie; `401 {"error":"not_paired"}`; `403 {"error":"forbidden"}` |
| either, with another method | — | `405 {"error":"method_not_allowed"}` |

The `error` values are part of the contract. All bodies are JSON (`application/json`). An answer to
`POST /pair` that needs a confirmation comes only when the wait ends (`PAIR-18`).

## Implementation status

| Requirement | What the code does now | Fixed in |
|---|---|---|
| `PAIR-6`, `PAIR-16`–`PAIR-19`, `PAIR-22` | A valid code pairs a device at once, with no confirmation, and the answer of `POST /pair` never waits. | [#130](https://github.com/artemdbondarenko/crawdad/issues/130) |
| `PAIR-8`, `PAIR-20` | The body is `{"code":"<code>"}` only; a body with `check` is a wrong attempt. | [#130](https://github.com/artemdbondarenko/crawdad/issues/130) |
| `PAIR-13` | There is no wait to keep. | [#130](https://github.com/artemdbondarenko/crawdad/issues/130) |
| `PAIR-21` | A pairing is written to the log as soon as the code is exchanged, with no outcome. | [#130](https://github.com/artemdbondarenko/crawdad/issues/130) |
| `SCREEN-5`–`SCREEN-8` | The client sends no check value, shows no waiting screen, and says that the service refused the pairing on any `403`. | [#130](https://github.com/artemdbondarenko/crawdad/issues/130) |
