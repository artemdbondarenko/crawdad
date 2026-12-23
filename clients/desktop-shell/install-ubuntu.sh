#!/bin/bash
# Installs the desktop app built by ./mvnw verify into /opt/crawdad, owned by root, with the AppArmor
# profile its sandbox needs (APP-23). Run it with sudo after every build you want to use.
# CRAWDAD_ROOT is for the tests of this script only: it puts every path under a folder of their own.
set -euo pipefail

root="${CRAWDAD_ROOT:-}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
target="$root/opt/crawdad"

fail() {
  echo "$1" >&2
  exit 1
}

if [[ -z "$root" && $EUID -ne 0 ]]; then
  fail "Run it with sudo: sudo $0"
fi
# shellcheck disable=SC1091 # the file of the system, not of the repository
if ! (. "$root/etc/os-release" && [[ "$ID" == ubuntu ]]); then
  fail "This installs the app on Ubuntu only."
fi
case "$(uname -m)" in
  x86_64) arch=x64 ;;
  aarch64) arch=arm64 ;;
  *) fail "There is no build of the app for $(uname -m)." ;;
esac
# Only the ordinary build: the test build takes options for tools and is never installed.
build="$here/dist/crawdad-desktop-linux-$arch"
if [[ ! -x "$build/crawdad-desktop" ]]; then
  fail "There is no build in $build. Run ./mvnw verify first."
fi
for license in LICENSE LICENSES.chromium.html; do
  [[ -f "$build/$license" ]] || fail "$build lacks the license file $license of Electron."
done

# The new copy is complete before it replaces the old one.
rm -rf "$target.new"
mkdir -p "$(dirname "$target")"
cp -R --no-preserve=ownership,mode "$build" "$target.new"
chmod -R u=rwX,go=rX "$target.new"
chmod 755 "$target.new/crawdad-desktop" "$target.new/chrome_crashpad_handler"
if [[ -z "$root" ]]; then
  chown -R root:root "$target.new"
fi
rm -rf "$target.old"
if [[ -e "$target" ]]; then
  mv "$target" "$target.old"
fi
mv "$target.new" "$target"
rm -rf "$target.old"

mkdir -p "$root/etc/apparmor.d" "$root/usr/share/applications"
install -m 644 "$here/apparmor/crawdad-desktop" "$root/etc/apparmor.d/crawdad-desktop"
cat > "$root/usr/share/applications/crawdad-desktop.desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=Crawdad
Comment=The client of Crawdad
Comment[ru]=Клиент Crawdad
Exec=/opt/crawdad/crawdad-desktop
Terminal=false
Categories=Development;
DESKTOP
chmod 644 "$root/usr/share/applications/crawdad-desktop.desktop"
if [[ -z "$root" ]]; then
  apparmor_parser -r /etc/apparmor.d/crawdad-desktop
fi
echo "Installed the desktop app into $target. Start it from the menu or with $target/crawdad-desktop."
