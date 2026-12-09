"""Slim down the staged node_modules: drop non-linux prebuilds, docs, tests,
large sources; keep package.json intact. Never touches @deepseek-ai packages."""
import os
import shutil

NM = r'D:\Data\TeleAgent的工作空间\mobile-host\build\rootfs-work\dsh-stage\node_modules'
KEEP_PLATFORMS = {'linux-arm64', 'linux-x64', 'linux', 'linux-arm'}
DROP_DIRS = {'docs', 'doc', 'examples', 'example', 'test', 'tests', 'bench',
             'benchmark', 'coverage', '.github', '.nyc_output', '__tests__'}

platform_dirs = 0
drop_dirs = 0
big_files = 0

for root, dirs, files in os.walk(NM, topdown=True):
    for d in list(dirs):
        if d == 'prebuilds':
            for sub in os.listdir(os.path.join(root, d)):
                if sub not in KEEP_PLATFORMS:
                    p = os.path.join(root, d, sub)
                    shutil.rmtree(p, ignore_errors=True)
                    platform_dirs += 1
        if d in DROP_DIRS:
            shutil.rmtree(os.path.join(root, d), ignore_errors=True)
            drop_dirs += 1

for root, dirs, files in os.walk(NM):
    for f in files:
        p = os.path.join(root, f)
        low = f.lower()
        if low.endswith(('.md.map', '.ts.map', '.flow', '.coffee', '.markdown')):
            try:
                os.remove(p)
                big_files += 1
            except OSError:
                pass
        elif low.endswith(('.md', '.ts')) and os.path.getsize(p) > 40 * 1024 and '@deepseek-ai' not in p:
            try:
                os.remove(p)
                big_files += 1
            except OSError:
                pass

total = 0
count = 0
for root, dirs, files in os.walk(NM):
    for f in files:
        try:
            total += os.path.getsize(os.path.join(root, f))
            count += 1
        except OSError:
            pass

print(f'platform_dirs_removed={platform_dirs} drop_dirs={drop_dirs} big_files={big_files}')
print(f'files={count} size_MB={total / 1048576:.1f}')
assert os.path.exists(os.path.join(NM, '@deepseek-ai', 'dsh', 'package.json')), 'dsh package.json lost!'
assert os.path.exists(os.path.join(NM, 'node-pty', 'prebuilds', 'linux-arm64', 'pty.node')), 'pty arm64 lost!'
print('dsh + node-pty(linux-arm64) intact')