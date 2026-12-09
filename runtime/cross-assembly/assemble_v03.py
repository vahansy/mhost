"""Assemble rootfs 0.3.0: ubuntu base + node24 + preinstalled dsh node_modules.
Everything is file-copy only; no arm64 code executes on this Windows host."""
import gzip
import hashlib
import io
import json
import os
import tarfile
import time

W = os.path.dirname(os.path.abspath(__file__))
NM = os.path.join(W, 'dsh-stage', 'node_modules')
OUT = os.path.join(os.path.dirname(W), 'rootfs-arm64-0.3.0.tar.gz')
MANIFEST = os.path.join(os.path.dirname(W), 'rootfs-arm64-0.3.0.manifest.json')
NODE_TOP = 'node-v24.9.0-linux-arm64'
PACK = 'rootfs-arm64-0.3.0'

assert os.path.exists(os.path.join(NM, '@deepseek-ai', 'dsh', 'package.json'))

added = set()
out = tarfile.open(OUT, 'w:gz', compresslevel=6, format=tarfile.GNU_FORMAT)


def put(m, name, fileobj=None, linkname=None):
    if name in added:
        return
    added.add(name)
    if linkname is not None:
        ti = tarfile.TarInfo(name)
        ti.type = m.type if m else tarfile.SYMTYPE
        ti.mode = m.mode if m else 0o777
        ti.size = 0
        ti.linkname = linkname
    else:
        ti = tarfile.TarInfo(name)
        ti.type = m.type if m else tarfile.REGTYPE
        ti.mode = m.mode if m else 0o644
        ti.size = m.size if m else (len(fileobj.read()) if fileobj else 0)
        if fileobj:
            fileobj.seek(0)
    ti.mtime = int(m.mtime) if m else int(time.time())
    ti.uid = ti.gid = 0
    ti.uname = ti.gname = 'root'
    out.addfile(ti, fileobj)


def add_dir(name, mode=0o755):
    if name in added:
        return
    ti = tarfile.TarInfo(name)
    ti.type = tarfile.DIRTYPE
    ti.mode = mode
    ti.mtime = int(time.time())
    ti.uid = ti.gid = 0
    ti.uname = ti.gname = 'root'
    added.add(name)
    out.addfile(ti)


def add_bytes(name, data, mode=0o644):
    ti = tarfile.TarInfo(name)
    ti.size = len(data)
    ti.mode = mode
    ti.mtime = int(time.time())
    ti.uid = ti.gid = 0
    ti.uname = ti.gname = 'root'
    added.add(name)
    out.addfile(ti, io.BytesIO(data))


# ---- Ubuntu base ----
u = tarfile.open(os.path.join(W, 'ubuntu-base.tar.gz'), 'r:gz')
for m in u.getmembers():
    name = m.name
    if name.startswith('dev/') and name != 'dev':
        continue
    if m.isdev() or m.isfifo():
        continue
    if name in ('etc/resolv.conf', 'etc/apt/sources.list', 'etc/hostname', 'etc/hosts'):
        continue
    f = u.extractfile(m) if m.isfile() else None
    if m.issym() or m.islnk():
        put(m, name, linkname=m.linkname)
    else:
        put(m, name, f)
    if f:
        f.close()
u.close()

for d in ['usr', 'usr/local', 'usr/local/bin', 'usr/local/lib',
          'usr/local/lib/node_modules', 'usr/local/etc', 'root', 'workspace',
          'etc/apt', 'tmp', 'var', 'var/tmp']:
    add_dir(d)

# ---- Node 24 ----
nt = tarfile.open(os.path.join(W, 'node.tar.xz'), 'r:xz')
for m in nt.getmembers():
    if not m.name.startswith(NODE_TOP):
        continue
    rel = m.name[len(NODE_TOP):].lstrip('/')
    if not rel:
        continue
    name = 'usr/local/' + rel
    if m.issym():
        put(m, name, linkname=m.linkname)
    elif m.isdir():
        add_dir(name, m.mode)
    elif m.isfile():
        f = nt.extractfile(m)
        put(m, name, f)
        f.close()
nt.close()

for link, target in [('usr/bin/node', '/usr/local/bin/node'),
                     ('usr/bin/npm', '/usr/local/bin/npm'),
                     ('usr/bin/npx', '/usr/local/bin/npx'),
                     ('usr/bin/dsh', '/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js')]:
    if link not in added:
        ti = tarfile.TarInfo(link)
        ti.type = tarfile.SYMTYPE
        ti.linkname = target
        ti.mode = 0o777
        ti.mtime = int(time.time())
        ti.uid = ti.gid = 0
        ti.uname = ti.gname = 'root'
        added.add(link)
        out.addfile(ti)

# ---- dsh node_modules (preinstalled) ----
count = 0
for root, dirs, files in os.walk(NM):
    rel_root = os.path.relpath(root, NM).replace('\\', '/')
    if rel_root == '.':
        target_root = 'usr/local/lib/node_modules'
    else:
        target_root = 'usr/local/lib/node_modules/' + rel_root
    add_dir(target_root)
    for d in dirs:
        add_dir(target_root + '/' + d)
    for f in files:
        src = os.path.join(root, f)
        dst = target_root + '/' + f
        with open(src, 'rb') as fh:
            put(None, dst, fh)
        count += 1
print('node_modules files:', count)

# ---- symlinks inside @deepseek-ai/dsh (npm bin links) ----
dsh_bin = os.path.join(NM, '@deepseek-ai', 'dsh', 'lib', 'bin.js')
assert os.path.exists(dsh_bin), 'dsh bin.js missing'

# ---- configs ----
add_bytes('etc/resolv.conf', b'nameserver 223.5.5.5\nnameserver 119.29.29.29\n')
add_bytes('etc/apt/sources.list',
          b'deb https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/ noble main universe\n'
          b'deb https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/ noble-updates main universe\n')
add_bytes('usr/local/etc/npmrc',
          b'registry=https://registry.npmmirror.com\nfund=false\naudit=false\n')
add_bytes('etc/mhost-release', json.dumps({
    'pack': PACK, 'ubuntu': '24.04.5', 'node': 'v24.9.0',
    'proot': '5.1.107.104', 'dsh': '0.2.2-rc.5', 'abi': 'arm64-v8a',
}, indent=2).encode())

out.close()

size = os.path.getsize(OUT)
sha = hashlib.sha256()
with open(OUT, 'rb') as f:
    for chunk in iter(lambda: f.read(1 << 20), b''):
        sha.update(chunk)
digest = sha.hexdigest()
with open(MANIFEST, 'w') as f:
    json.dump({'schema': 1, 'pack': PACK,
               'builtAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
               'abi': 'arm64-v8a', 'ubuntu': '24.04.5', 'node': 'v24.9.0',
               'proot': '5.1.107.104', 'dsh': '0.2.2-rc.5',
               'sha256': digest, 'sizeBytes': size}, f, indent=2)
print('OK', OUT, f'{size/1048576:.1f}MB', digest)
print('entries', len(added))