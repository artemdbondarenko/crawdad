# Remote access

The service always listens on `127.0.0.1` over plain HTTP. To use it from a phone or another computer,
start it with `--host <private address>`. The service then also listens on that address, only over
TLS. Plain `http://` on the network address is refused.

`--host` takes only a private address: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`,
`100.64.0.0/10` (Tailscale) or `169.254.0.0/16`. Loopback, `0.0.0.0` and public addresses are refused
at start. IPv6 is not supported yet.

There are two ways to get a certificate for the network address:

- **Tailscale** (recommended). Tailscale issues a certificate that every browser trusts. Nothing has
  to be installed on your devices, and it also works when the phone or the home network is behind
  carrier-grade NAT, without port forwarding.
- **The service's own root.** Without certificate files, the service issues its own certificate. You
  install its root certificate on every device once.

The commands below run the service jar as in [development.md](development.md#run-the-service):

```sh
CRAWDAD="$JAVA_HOME/bin/java -jar service/target/crawdad-service-0.1.0-SNAPSHOT.jar"
```

Placeholders in angle brackets, such as `<machine>.<tailnet>.ts.net`, stand for your own values.

## Never pair through a certificate warning

If the browser warns about the certificate, close the page and do not enter the code. The warning
means the browser does not talk to your service, or talks to it through someone else. A device key
received this way can be used by that someone.

## With Tailscale

> **Unverified.** The Tailscale steps follow the Tailscale documentation and were not yet checked end
> to end on a real tailnet with this version.

1. Install Tailscale on the machine of the service and on the phone, and sign in to the same tailnet.
2. In the Tailscale admin console, on the **DNS** page, turn on **MagicDNS** and, under HTTPS
   Certificates, click **Enable HTTPS**.
3. On the machine of the service, get the certificate for its name:

   ```sh
   tailscale cert --cert-file <dir>/<machine>.crt --key-file <dir>/<machine>.key <machine>.<tailnet>.ts.net
   ```

   `tailscale status` shows the full name. Without root rights, `tailscale cert` needs
   `sudo tailscale set --operator=$USER` once; with `sudo`, make the files readable by your user
   afterwards. Keep the key file readable only by you (`chmod 600`).
4. Find the Tailscale address of the machine with `tailscale ip -4`. Start the service on it:

   ```sh
   $CRAWDAD --agent fake --host <tailscale IPv4> --tls-cert <dir>/<machine>.crt --tls-key <dir>/<machine>.key
   ```

   The service prints the network address by name: `https://<machine>.<tailnet>.ts.net:8460/`.
   It does not start if the files are missing, unreadable, expired or do not match each other. It never
   falls back to its own root.
5. Pair the phone: run `$CRAWDAD pair` on the machine and scan the QR code with the phone, or open
   the printed link. Tap **Pair this device**.

**Open the service by name, not by IP.** The certificate holds the name, so
`https://<tailscale IPv4>:8460/` gets a certificate warning. The service checks `Origin` and `Host`
against the name too, so pairing and connections by IP are refused. Bookmark the name.

**The machine name becomes public.** Tailscale certificates come from Let's Encrypt. Every issued
certificate is published in public Certificate Transparency logs, with the full name
`<machine>.<tailnet>.ts.net`. Do not put anything private in the machine name. Tailscale lets you
pick a randomized tailnet name in the admin console.

**Renew before 90 days.** The certificate is valid for 90 days. Run the same `tailscale cert` command
again before it expires, writing to the same files. The service picks up the renewed files without a
restart and logs `Certificate reloaded`. If the new files cannot be used, it keeps serving the
previous certificate and logs a WARNING with the reason. Starting 14 days before the expiry, the
service warns in its log at start and once a day.

### Limit the port with a Tailscale ACL

By default every device in the tailnet can reach every port of the machine. The service lets in only
paired devices, but it is safer when only your own devices reach its port. A sketch of the tailnet
policy file (**Access controls** in the admin console):

```json
{
  "hosts": { "crawdad-machine": "<tailscale IPv4>" },
  "acls": [
    { "action": "accept", "src": ["<you>@<example.com>"], "dst": ["crawdad-machine:8460"] }
  ]
}
```

Merge this with your existing rules: the default policy allows everything, and a rule list without
it allows only what is listed. Use the port you start the service with.

## With the service's own root

Use this when Tailscale is not an option, for example on a home Wi-Fi network.

1. Start the service on the private address of the machine:

   ```sh
   $CRAWDAD --agent fake --host <private address>
   ```

   The first start creates the root (`ca.crt` and `ca.key`) in `$XDG_DATA_HOME/crawdad/tls/`, by
   default `~/.local/share/crawdad/tls/`. The root is valid for three years and limited to private
   addresses and the name of this machine. Every start issues a fresh server certificate for
   `--host`. The service prints the root fingerprint:

   ```text
   Crawdad service is running.
     On this machine: http://127.0.0.1:8460/
     On the network:  https://<private address>:8460/
     Root certificate SHA-256: <fingerprint>
   ```

2. Export the root:

   ```sh
   $CRAWDAD tls export-ca > crawdad-root.crt
   ```

   The certificate goes to standard output and `SHA-256 fingerprint: <fingerprint>` to standard error.
   Check that the fingerprint matches the one the service printed. Copy only `crawdad-root.crt` to
   your devices. Never copy `ca.key`: with it, anyone can issue certificates your devices trust.
3. Install the root on each device, and compare the fingerprint shown by the device with the one the
   service printed:
   - **Laptop** (unverified): import `crawdad-root.crt` as a trusted certificate authority. Chrome,
     Chromium and the desktop app on Linux read the NSS database of your user: `~/.pki/nssdb` if it
     exists, otherwise `~/.local/share/pki/nssdb`. Import there with **Settings → Privacy and security →
     Security → Manage certificates** of Chrome, or
     `certutil -d sql:$HOME/.pki/nssdb -A -t "C,," -n "Crawdad root" -i crawdad-root.crt` (with the other
     folder if that is the one). Firefox:
     **Settings → Privacy & Security → Certificates → View Certificates → Authorities → Import**.
     macOS: open the file in Keychain Access and set it to **Always Trust**.
   - **Android** (unverified; menu names differ between vendors): copy the file to the phone, then
     **Settings → Security & privacy → More security settings → Encryption & credentials → Install a
     certificate → CA certificate**. Chrome on Android trusts such a certificate without a warning.
     It does not honour the name limits of the root, so keep `ca.key` safe.
4. Pair: run `$CRAWDAD pair`, scan the QR code or open the printed link, and tap
   **Pair this device**.

Use a stable address for `--host`, such as a DHCP reservation. A device key works only on the address
it was paired on, so a new address needs a new pairing. The root itself covers any private address.

**Replacing the root.** Stop the service, delete `$XDG_DATA_HOME/crawdad/tls/` (by default
`~/.local/share/crawdad/tls/`) and start it again. The service issues a new root. Check that the
root fingerprint it prints now differs from the old one, the one your devices show for the old
root. If it is the same, the root was not replaced: the directory you deleted was not the one the
service uses. Fix that before you go on. Then remove the old root from every device, and install
and check the new one as above. The service never replaces an unusable root by itself: it stops
with a message that names the directory to delete.

## Pairing a second device

Only the first device the service ever has is paired by the code alone. Every device after it, also one
paired again after all the others were revoked, needs the code and a confirmation on a device that is
paired already. A code read over your shoulder is then not enough to pair a stranger's phone.

1. Open Crawdad on a paired device, such as the laptop, and keep it open.
2. Run `$CRAWDAD pair` on the machine and enter the code on the new device. After a second the new
   device shows a check value of four letters, such as `KXRT`, and waits.
3. The open client on the paired device shows a request: the name of the new device, its browser, the
   address it came from and the check value. Confirm only when the check value is the one on the screen
   of the device in your hands. A page opened before the service was updated does not show the request;
   reload it.
4. The new device is paired once you confirm, and every open client shows that it was. If you decline,
   or nobody answers before the five minutes of the code are over, the new device is not paired, and you
   run `$CRAWDAD pair` again.

While a new device waits, `$CRAWDAD pair` gives no new code. When every device is revoked, it gives no code
at all: nobody is left to confirm. Then reset the device list by hand, as below.

## Starting over with no device

When no paired device is left, or you no longer trust any of them, make the next device the first one
again:

1. Stop the agents that run on the machine, then stop the service.
2. Delete `devices.json` from the data directory of the service, `$XDG_DATA_HOME/crawdad/` (by default
   `~/.local/share/crawdad/`).
3. Start the service. It puts every chat and new chats back to a mode that asks before it acts, and
   takes back the trust given to the working folder.
4. Pair the device you have in your hands first: it is paired by the code alone.

## If a phone is lost

1. Remove the phone from the tailnet: in the Tailscale admin console, on the **Machines** page, open
   the phone and remove it. The ACL above still lets in every device of your user, so this is what
   cuts the network path.
2. Revoke its device key on the machine of the service:

   ```sh
   $CRAWDAD devices
   $CRAWDAD revoke <name>
   ```

   `revoke` closes the open connections of that device at once. The device then shows
   "This device was unpaired". `devices --all` also lists revoked devices with the date of revocation.

   Revoke the lost device first, before anything else: until then it can confirm a new device. When it
   was your last paired device, start over as [above](#starting-over-with-no-device).
