# Mobile Agent Host（代号 MHost）

在 Android 单机上运行编码 Agent 引擎（首选 DSH）与社区插件，不依赖电脑。
底座由六份契约组成，差异化在「对话即插件工厂」。

## 当前状态

**第 1 周 · 走查骨架（walking skeleton）** — 可安装包：`build/MHost-v0.1.1-walk.apk`（28.4KB）

已完成：UI + 前台服务 + 独立引擎进程（bindService 绑定保活）+ NDJSON IPC + 断线重连 + 流式事件 + 审批卡演示 + 诊断导出 + 手机/平板双布局。
未完成：PRoot rootfs（需 Linux arm64，见 `runtime/`）、真实 DSH 引擎接入、插件宿主。

> 本机没有 Gradle/Kotlin/Compose 工具链，第一周用 `javac + aapt2 + d8` 直编，目的是用最小链路验证「进程 / IPC / 服务 / 事件流」。
> UI 层与逻辑层已分离（`EngineBus` 只暴露事件，不暴露 View），第 3 周换 Compose 不动下层。
> 验证方式：G1 静态校验已过；模拟器在本机被虚拟化限制锁死，经确认改为真机验收（见 ACCEPTANCE.md）。

## 目录

```
docs/architecture.md        架构文档（六契约 / 插件工厂 / 自举路线 / 验证记录）
contracts/contracts.ts      契约 v0 的 TypeScript 定义（唯一真相）
host-app/                   Android 宿主（Java 走查版）
  src/io/mhost/host/          UI、前台服务、事件总线、IPC 客户端
  src/io/mhost/host/contract/ RuntimeBackend / AgentAdapter 接口
  src/io/mhost/engine/        :engine 进程内的模拟引擎（后续换 PRoot + dsh）
runtime/                    PRoot rootfs 构建与校验脚本（Linux arm64）
tools/build-apk.ps1         手工链构建脚本（javac + aapt2 + d8 + apksigner）
.github/workflows/          rootfs 构建流水线
ACCEPTANCE.md               第 1 周真机验收清单
```

## 构建（当前云电脑）

```powershell
powershell -ExecutionPolicy Bypass -File tools\build-apk.ps1
```

产物：`build/mhost-debug.apk`。

## 构建（rootfs，Linux arm64）

```bash
bash runtime/build-rootfs.sh          # 产出 build/rootfs-arm64-<version>.tar.zst + manifest.json
bash runtime/verify-rootfs.sh build/rootfs-arm64-<version>.tar.zst
```

## 许可

Apache-2.0（待最终确认，见架构文档 §16 D3）。