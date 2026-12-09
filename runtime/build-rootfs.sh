#!/usr/bin/env bash
set -euo pipefail

# MHost runtime pack builder.
# MUST run on Linux arm64 (e.g. GitHub Actions ubuntu-24.04-arm).
# Output: build/rootfs-arm64-<version>.tar.zst + manifest.json

UBUNTU_BASE_URL="${UBUNTU_BASE_URL:-https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz}"
NODE_VERSION="${NODE_VERSION:-24.9.0}"
DSH_VERSION="${DSH_VERSION:-0.2.2-rc.5}"
PACK_VERSION="${PACK_VERSION:-0.1.0}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${WORK:-$ROOT/build/work}"
OUT="${OUT:-$ROOT/build}"
ROOTFS="$WORK/root"

SUDO=""
if [ "$(id -u)" -ne 0 ]; then SUDO="sudo"; fi

for bin in curl tar zstd sha256sum python3; do
  command -v "$bin" >/dev/null || { echo "missing: $bin"; exit 1; }
done

rm -rf "$WORK"
mkdir -p "$ROOTFS" "$OUT"

echo "==> download ubuntu base"
curl -fL --retry 3 "$UBUNTU_BASE_URL" -o "$WORK/ubuntu-base.tar.gz"
$SUDO tar -xzf "$WORK/ubuntu-base.tar.gz" -C "$ROOTFS"

echo "==> chroot prep"
$SUDO cp /etc/resolv.conf "$ROOTFS/etc/resolv.conf"
cat <<EOF | $SUDO tee "$ROOTFS/etc/apt/sources.list" >/dev/null
deb http://ports.ubuntu.com/ubuntu-ports noble main universe
deb http://ports.ubuntu.com/ubuntu-ports noble-updates main universe
deb http://ports.ubuntu.com/ubuntu-ports noble-security main universe
EOF

mount_chroot() {
  $SUDO mount -t proc proc "$ROOTFS/proc" 2>/dev/null || true
  $SUDO mount -t sysfs sys "$ROOTFS/sys" 2>/dev/null || true
  $SUDO mount -o bind /dev "$ROOTFS/dev" 2>/dev/null || true
}
umount_chroot() {
  $SUDO umount "$ROOTFS/proc" 2>/dev/null || true
  $SUDO umount "$ROOTFS/sys" 2>/dev/null || true
  $SUDO umount "$ROOTFS/dev" 2>/dev/null || true
}
trap umount_chroot EXIT
mount_chroot

echo "==> base packages"
$SUDO chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get update -qq
$SUDO chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get install -y -qq \
  ca-certificates curl git xz-utils zstd less procps \
  libseccomp2 libtalloc2 libselinux1

echo "==> node ${NODE_VERSION}"
curl -fL --retry 3 \
  "https://nodejs.org/dist/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-arm64.tar.xz" \
  -o "$WORK/node.tar.xz"
$SUDO tar -xJf "$WORK/node.tar.xz" -C "$ROOTFS/usr/local" --strip-components=1
$SUDO ln -sf /usr/local/bin/node /usr/bin/node
$SUDO ln -sf /usr/local/bin/npm /usr/bin/npm

echo "==> dsh ${DSH_VERSION} (MIT)"
$SUDO chroot "$ROOTFS" /usr/bin/env npm install -g "@deepseek-ai/dsh@${DSH_VERSION}" \
  --no-audit --no-fund --loglevel=error
$SUDO chroot "$ROOTFS" /usr/bin/env node -v
$SUDO chroot "$ROOTFS" /usr/bin/env dsh --version || echo "warn: dsh --version non-zero"

echo "==> proot from source"
$SUDO chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get install -y -qq \
  build-essential libtalloc-dev libseccomp-dev uthash-dev pkg-config
$SUDO chroot "$ROOTFS" /usr/bin/env bash -lc '
  set -e
  git clone --depth 1 https://github.com/proot-me/proot.git /tmp/proot
  make -C /tmp/proot/src -j2
  install -m755 /tmp/proot/src/proot /usr/local/bin/proot
  rm -rf /tmp/proot
'

echo "==> cleanup"
$SUDO chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get purge -y -qq \
  build-essential libtalloc-dev libseccomp-dev pkg-config uthash-dev || true
$SUDO chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get autoremove -y -qq || true
$SUDO chroot "$ROOTFS" /usr/bin/env apt-get clean
$SUDO rm -rf "$ROOTFS/var/lib/apt/lists/"* "$ROOTFS/tmp/"* "$ROOTFS/usr/share/doc/"*
$SUDO rm -f "$ROOTFS/etc/resolv.conf"
umount_chroot

echo "==> pack"
NODE_VER="$($SUDO chroot "$ROOTFS" /usr/local/bin/node -v)"
MANIFEST="$OUT/rootfs-arm64-${PACK_VERSION}.manifest.json"
cat > "$MANIFEST" <<EOF
{
  "schema": 1,
  "pack": "rootfs-arm64-${PACK_VERSION}",
  "builtAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)",
  "abi": "arm64-v8a",
  "ubuntu": "24.04",
  "node": "${NODE_VER}",
  "dsh": "${DSH_VERSION}",
  "proot": "proot-me/proot@master"
}
EOF

TARBALL="$OUT/rootfs-arm64-${PACK_VERSION}.tar.gz"
tar --numeric-owner --exclude=./root --exclude=./etc/shadow --exclude=./etc/gshadow --exclude=./etc/gshadow- --exclude=./etc/passwd- --exclude=./etc/.pwd.lock --exclude=./etc/security/opasswd --exclude=./etc/ssl/private --exclude=./var/log/btmp --exclude=./var/log/wtmp --exclude=./var/log/lastlog --exclude=./var/cache/apt/archives/lock --exclude=./var/cache/apt/archives/partial --exclude=./var/cache/ldconfig --exclude=./var/cache/debconf/passwords.dat --exclude=./var/lib/dpkg/lock* --exclude=./var/lib/dpkg/triggers -cf - -C "$ROOTFS" . | gzip -1 > "$TARBALL"
SHA="$(sha256sum "$TARBALL" | awk '{print $1}')"
SIZE="$(stat -c%s "$TARBALL")"
python3 - "$MANIFEST" "$SHA" "$SIZE" <<'PY'
import json, sys
path, sha, size = sys.argv[1], sys.argv[2], int(sys.argv[3])
with open(path) as f:
    m = json.load(f)
m["sha256"] = sha
m["sizeBytes"] = size
with open(path, "w") as f:
    json.dump(m, f, indent=2)
PY

echo "OK  $TARBALL"
echo "sha256 $SHA"
echo "size   $SIZE"