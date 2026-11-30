#!/bin/sh
# Downloads the pinned Arduino CLI into bundle/bin and verifies it against the release checksums.
# Linux and macOS. On Windows use fetch-arduino-cli.ps1.
set -e
cd "$(dirname "$0")"
VERSION="$(tr -d ' \r\n' < arduino-cli.version)"
case "$(uname -s)" in
  Linux)  PLAT=Linux ;;
  Darwin) PLAT=macOS ;;
  *) echo "Unsupported OS. On Windows run fetch-arduino-cli.ps1."; exit 1 ;;
esac
case "$(uname -m)" in
  x86_64|amd64)  CPU=64bit ;;
  arm64|aarch64) CPU=ARM64 ;;
  *) echo "Unsupported CPU: $(uname -m)"; exit 1 ;;
esac
ASSET="arduino-cli_${VERSION}_${PLAT}_${CPU}.tar.gz"
BASE="https://github.com/arduino/arduino-cli/releases/download/v${VERSION}"
TMP="$(mktemp -d)"
curl -fsSL -o "$TMP/$ASSET" "$BASE/$ASSET"
curl -fsSL -o "$TMP/checksums.txt" "$BASE/$VERSION-checksums.txt"
EXPECTED="$(awk -v a="$ASSET" '{f=$2; sub(/^\*/, "", f); if (f == a) print $1}' "$TMP/checksums.txt")"
if command -v sha256sum >/dev/null 2>&1; then
  ACTUAL="$(sha256sum "$TMP/$ASSET" | cut -d' ' -f1)"
else
  ACTUAL="$(shasum -a 256 "$TMP/$ASSET" | cut -d' ' -f1)"
fi
if [ -z "$EXPECTED" ] || [ "$EXPECTED" != "$ACTUAL" ]; then
  echo "Checksum mismatch or missing for $ASSET. Nothing installed."
  exit 1
fi
tar -xzf "$TMP/$ASSET" -C "$TMP"
mkdir -p bin
cp "$TMP/arduino-cli" bin/arduino-cli
chmod +x bin/arduino-cli
rm -rf "$TMP"
echo "Installed arduino-cli $VERSION to bundle/bin/arduino-cli"
