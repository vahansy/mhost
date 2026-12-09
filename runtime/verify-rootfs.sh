#!/usr/bin/env bash
set -euo pipefail

# Verify a runtime pack on a Linux arm64 host.
# usage: bash runtime/verify-rootfs.sh build/rootfs-arm64-0.1.0.tar.zst

TARBALL="${1:?usage: verify-rootfs.sh <tarball>}"
TARBALL="$(cd "$(dirname "$TARBALL")" && pwd)/$(basename "$TARBALL")"

TMP="$(mktemp -d)"
cleanup() { sudo umount "$TMP/proc" 2>/dev/null || true; sudo rm -rf "$TMP" 2>/dev/null || true; }
trap cleanup EXIT

echo "==> unpack"
tar -zxf "$TARBALL" -C "$TMP"

echo "==> node"
sudo chroot "$TMP" /usr/local/bin/node -v

echo "==> dsh"
sudo chroot "$TMP" /usr/local/bin/node /usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js --version || true

echo "==> proot"
sudo chroot "$TMP" /usr/local/bin/proot --version || true

echo "==> smoke: node under proot"
sudo mount -t proc proc "$TMP/proc" 2>/dev/null || true
sudo chroot "$TMP" /usr/local/bin/proot -0 -r / -w / \
  -b /proc -b /dev -b /sys \
  /usr/local/bin/node -e 'console.log("node-in-proot", process.version, process.arch); console.log("dsh", require("/usr/local/lib/node_modules/@deepseek-ai/dsh/package.json").version)'

echo OK