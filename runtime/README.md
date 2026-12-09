# Runtime Pack（rootfs）

## 产物

| 文件 | 大小 | SHA-256 |
|---|---|---|
| `build/rootfs-arm64-0.2.0.tar.gz` | 83.8 MB | `f9f9e4a38ecb0277ccfe12a321d1039347487463f41f4999b8a98fd012e2af5f` |
| `build/rootfs-arm64-0.2.0.manifest.json` | — | 同上 |

内容：Ubuntu 24.04.5 arm64 base + Node v24.9.0 arm64（/usr/local）+ 基础配置。9,611 个条目。

## 组装原理（在 Windows 上完成，未执行任何 arm64 代码）

源包本身就是 arm64 成品，组装只需要「按权限与符号链接搬运」：

1. 读 Ubuntu base tar.gz 的成员，逐项写入新 tar（跳过 `dev/*` 设备节点，保留符号链接与模式位）；
2. 读 Node tar.xz，去掉顶层目录 `node-v24.9.0-linux-arm64/`，挂到 `/usr/local/`；
3. 追加 `/usr/bin/node|npm|npx` 符号链接、`/etc/resolv.conf`、`/usr/local/etc/npmrc`（指向 npmmirror）；
4. gzip 压缩，计算 sha256，写 manifest。

脚本：`build/rootfs-work/assemble.py`（Python 标准库，无第三方依赖）。

## 来源

| 件 | 源 |
|---|---|
| ubuntu-base-24.04.5-base-arm64 | mirrors.tuna.tsinghua.edu.cn |
| node-v24.9.0-linux-arm64 | registry.npmmirror.com |
| proot 5.1.107.104 / libtalloc 2.5.0 / libandroid-shmem 0.7 | packages.termux.dev |

## APK 侧要求（下一版 v0.2 必须满足）

1. **targetSdk = 28**。Android 10+ 的 W^X 规则禁止 targetSdk≥29 的应用执行应用私有目录中的文件；PRoot 需要 exec rootfs 内的 Node。
2. 原生库目录需包含（bionic 二进制，来自 Termux 包）：
   - `libproot.so`（执行入口）
   - `libproot-loader.so`（PROOT_LOADER 指向它）
   - `libtalloc.so.2`（同时保留同内容 `libtalloc.so`）
   - `libandroid-shmem.so`
3. 运行环境：
   - `PROOT_LOADER=<nativeLibraryDir>/libproot-loader.so`
   - `PROOT_TMP_DIR=<files>/tmp`
   - `LD_LIBRARY_PATH=<nativeLibraryDir>`
4. 启动顺序：下载/导入 → 校验 sha256 → 解包到 `files/rootfs` → `proot -0 -r rootfs -b /dev -b /proc -b /sys -w / /usr/local/bin/node -v` 健康检查 → `npm i -g @deepseek-ai/dsh@0.2.2-rc.5`（走 npmmirror）→ 引擎握手。

## 已知局限（v0.2 先接受）

- 未预装 git、Python、Rust；dsh 核心可跑，部分插件若依赖这些会失败。
- `etc/ssl/certs` 不存在；Node 24 用内置 CA，npm HTTPS 正常，但 curl 之类暂不可用。
- apt 源已指向清华镜像，可后续按需安装，但首次安装慢。
- 首次 npm 安装 dsh 需要网络；这是「解包后自安装」，不是「预装」。

## 复现

```powershell
python build\rootfs-work\assemble.py
python build\rootfs-work\verify_rootfs.py
```