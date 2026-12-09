# rootfs 交叉组装（Windows 上无需执行任何 arm64 代码）

产出 `rootfs-arm64-0.3.0.tar.gz`（199.7MB，Ubuntu 24.04.5 + Node v24.9.0 + dsh 0.2.2-rc.5 预装）。

## 步骤（在 Windows / 任何有 Python3 与 Node 的机器上）

```powershell
$w = "build\rootfs-work"
New-Item -ItemType Directory -Force $w

# 1) 下载三个源（全部国内可达）
curl.exe -L -o "$w\ubuntu-base.tar.gz" "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz"
curl.exe -L -o "$w\node.tar.xz" "https://registry.npmmirror.com/-/binary/node/v24.9.0/node-v24.9.0-linux-arm64.tar.xz"
# PRoot 不进 rootfs，走 APK jniLibs：proot 5.1.107.104 / libtalloc 2.5.0 / libandroid-shmem 0.7
#   源：https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/p/proot/ 等（.deb 解包取 .so）

# 2) 用宿主 Node 布局 dsh 依赖树（npmmirror；纯 JS 布局，平台二进制均为 prebuilds 多平台包）
npm install --omit=dev --omit=optional --ignore-scripts "@deepseek-ai/dsh@0.2.2-rc.5"

# 3) 瘦身：去非 linux prebuilds / 测试 / 超大文档
python slim.py        # 输入 dsh-stage\node_modules

# 4) 装配 tar（ubuntu + node + node_modules + 配置 + /usr/bin/dsh 符号链接）
python assemble_v03.py
```

## 校验值

| 项 | 值 |
|---|---|
| rootfs-arm64-0.3.0.tar.gz | sha256 `47511bf964d7706a93c5d3953b1564de0fae3e33985cbcbc2dec0c40e40cc3ba`，199.7MB |
| rootfs-arm64-0.2.0.tar.gz（无 dsh 版） | sha256 `a811947048ab3ee03c8858c1922ebdd9e89b5f14507892b5eaddc3a7567f0415`，83.8MB |

## 关键事实

- Node/npm 声明 platform=linux arch=arm64 的 .npmrc 配置 npm 会警告且**不生效**，但无碍：全部原生依赖（node-pty 等）用 prebuilds 多平台目录，linux-arm64 二进制就在包里，直接整树搬运即可。
- `@deepseek-ai` 命名空间未压缩 452MB 是 dsh 的真实体积（91 个官方子包），不是冗余。
- gzip 压缩后 199.7MB；APK 打包时该文件用 **STORED**（不再二次压缩）。