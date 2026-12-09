# Mobile Agent Host · 技术路线与架构（v0）

> 目标：在 Android 单机内运行编码 Agent 引擎（首选 DSH）与社区插件，不依赖电脑；
> 差异化不在「功能多」，而在**底座的能力上界**与**对话即插件工厂**的闭环。
>
> 本文档默认：Android 单平台、个人开源、不上架商店、不商用、许可 Apache-2.0。

---

## 0. 阅读方式

| 章节 | 内容 | 读者 |
|---|---|---|
| 1–3 | 为什么这么设计：设计公理、能力包络、与 dsh-Go 的底座差异 | 决策 |
| 4–7bis | 进程模型、六份契约、插件工厂闭环、自举路线 | 实现 |
| 8–11 | 安全模型、存储、预算、技术选型 | 实现 |
| 12–15 | 里程碑、验收测试、非目标、风险 | 执行 |
| 16–17 | 待决策项、技术验证记录 | 执行 |
| 附录 | JSON-RPC 方法表、插件清单示例、术语 | 参考 |

---

## 1. 一句话定义

一个 Android 应用 = **宿主（Host）** + **可插拔运行时（Runtime）** + **可插拔引擎（Engine）** + **插件工厂（Studio）**。

四者之间只通过契约通信。任何一层换实现，另外三层不改代码。

---

## 2. 设计公理

**A1 · 功能是底座的投影。**
底座决定「能力上界集合」，功能只是从这个集合里先挑几个做出来。判断一个需求该不该做，先问：底座里有没有这个坐标？

**A2 · 接口免费，实现昂贵。**
定义一个契约约一天，实现一个后端约两三个月。所以：接口先行，实现按需，空插槽是资产不是负债。

**A3 · 2x 规则。**
只有当第二个真实功能也需要同一个抽象时，才把它抽出来。只有一个实现时，只留接口，不写通用框架。

**A4 · 默认本机，远程只是增强。**
默认路径必须在一台没有电脑、没有 NAS、没有服务器的手机上跑通。远程连接是设置项，不是前置条件。

**A5 · 用户看不见底座，只看见演示。**
底座优势必须翻译成三个「它结构上做不到」的演示，否则等于不存在。

**A6 · 安全是插件的准入条件，不是附加项。**
任何一段 AI 生成的代码，在拿到文件、网络、终端权限之前，必须先过能力声明、静态扫描、沙箱试跑、人工确认四道闸。

---

## 3. 能力包络：六个契约，六个不可逆选择

| 契约 | dsh-Go 的选择 | 被锁死的上界 | 本项目的选择 | 解锁的能力 |
|---|---|---|---|---|
| 运行时 | PRoot 写死 | 用不上硬件虚拟化、无法统一调度远程 | 后端注册表，当前只实现 PRoot，AVF 留空槽 | 将来换后端不改宿主 |
| 引擎 | 只接 DSH | DSH 兴衰即产品兴衰 | 会话协议抽象（ACP 优先），引擎=适配器 | 多引擎并存、按任务选引擎 |
| 插件 | 固定一套原生组件，无版本协商 | DSH 加组件就得改宿主，社区插件易碎 | Schema 注册 + 三档渲染 + 降级 | 插件生态可演进、AI 生成可控 |
| 状态 | 会话绑在「连接」上 | 换设备接不上、无法分支实验、任务不能迁移 | 内容寻址快照，会话与宿主解耦 | 跨端接力、分支、回放 |
| 权限 | 以全局审批为主 | 不敢让 AI 自动装插件 | 声明式能力 + 默认拒绝 + 代理执行 | 插件工厂、自动化 |
| 体积 | 238MB 单体包 | 低端机进不来、迭代成本高 | 双包：瘦宿主 35MB + 离线包按需 | 覆盖面与更新速度 |

> 说明：dsh-Go 的底座不是「差」，是**为单点极致优化的产品底座**。本项目要的是**平台底座**，代价是前期功能更少、交付更慢。

---

## 4. 总体架构

```mermaid
flowchart TB
  subgraph L5["L5 · UI（Kotlin + Compose）"]
    Chat["聊天 / 会话"]
    Files["文件树 / 编辑"]
    Term["终端"]
    Studio["插件工厂"]
    Diag["诊断卡"]
  end

  subgraph L4["L4 · Host Bridge"]
    SessionSvc["SessionService"]
    UiRender["UiRenderer<br/>组件注册表 + 三档渲染"]
    Gate["ApprovalGateway<br/>权限网关"]
    Broker["SecretBroker<br/>密钥代理"]
  end

  subgraph L3["L3 · Engine Adapters"]
    Dsh["DshAdapter"]
    Acp["AcpAdapter（未来）"]
  end

  subgraph L2["L2 · Runtime Backends"]
    Proot["ProotBackend（唯一实现）"]
    Avf["AVFBackend（空槽）"]
    Remote["RemoteBackend（可选增强）"]
  end

  subgraph L1["L1 · Android Shell"]
    Fgs["EngineService<br/>前台服务"]
    Sup["EngineSupervisor<br/>进程守护"]
    Store["SnapshotStore<br/>CAS"]
    Key["Keystore<br/>密钥"]
  end

  L5 --> L4
  L4 --> L3
  L3 --> L2
  L2 --> L1
  Studio --> Gate
  Studio --> Store
```

**分层职责**

| 层 | 只做一件事 | 不该做的事 |
|---|---|---|
| L1 Shell | 进程、存储、密钥、通知、保活 | 不解析 Agent 协议 |
| L2 Runtime | 提供 Linux 用户态与文件/PTY/端口 | 不知道 Agent 存在 |
| L3 Engine | 把引擎的会话语义翻译成统一事件流 | 不碰 UI，不直接读工作区 |
| L4 Bridge | 会话编排、组件渲染、权限裁决、密钥分发 | 不做业务功能 |
| L5 UI | 呈现与输入 | 不直接调 runtime，不直连引擎 |

---

## 5. 进程模型与生命周期

### 5.1 进程拓扑

```
mhost (主进程：Compose UI + L4 Bridge)
  └── :engine (独立进程：EngineSupervisor)
        └── proot
              └── dsh (node 24)
                    └── plugins (子进程，按需)
```

**为什么引擎单独进程**：Node OOM 或引擎崩溃不能带走 UI；引擎可独立重启；`/proc` 与内存统计好隔离。代价是一次 IPC 往返，约 1–3ms，可接受。

**IPC**：Unix domain socket，位于应用私有目录 `files/ipc/engine.sock`（PRoot 内 bind 为 `/run/mhost.sock`），协议为换行分隔 JSON（NDJSON）。权限 `0600`，仅同 UID 可连。

### 5.2 启动序列

1. `Application.onCreate`：读 `boot.json`（上次会话、上次 profile），不阻塞主线程。
2. 校验运行时完整性（rootfs 清单哈希），失败则进入「修复」流程。
3. 首次运行：解包 rootfs（带进度与可取消），预算 ≤ 90s。
4. 启动 `EngineService`（前台服务，通知文案「引擎运行中」）。
5. 拉起 `:engine`，握手 `host.hello`，上报能力与版本。
6. 引擎健康检查通过后，恢复上次会话的快照引用，渲染 UI 骨架。
7. 插件注册表加载，标记失效插件（版本不兼容/校验失败）为「停用」。

### 5.3 空闲与恢复

- 会话结束且 10 分钟无输入：`snapshot` → 优雅停止引擎 → 释放内存。
- 用户再次进入：`restore` 快照 → 引擎冷启（预算 ≤ 8s）。
- 低内存模式（设备 RAM ≤ 6GB 或系统 `onTrimMemory` 达 CRITICAL）：立刻快照并停引擎，UI 显示「已休眠」。

### 5.4 崩溃恢复

- 监听到 socket EOF → 收集引擎退出码 + 最近 200 行日志 → 退避重启（1s/4s/12s，最多 3 次）。
- 三次失败 → 不重启，弹「诊断卡」：失败阶段、最后错误、一键导出诊断包（日志 + 配置 + 版本，脱敏后）。
- 插件导致的崩溃：按 `pluginId` 归因，自动停用该插件并回滚到上一版本。

### 5.5 Android 限制清单

| 限制 | 应对 |
|---|---|
| Android 14+ 前台服务类型强制声明 | 使用 `specialUse` 并写明用途；启动前检查 `FOREGROUND_SERVICE_SPECIAL_USE` |
| Doze / 厂商省电杀后台 | 引导加入电池优化白名单；会话中持有短时 wake lock（仅 CPU） |
| 后台启动限制 | 所有入口由用户前台触发；通知栏提供「继续任务」按钮 |
| 存储配额 | 首次安装预留 1.5GB；低于 300MB 时禁止安装插件 |
| 编译产物与 ABI | 仅 `arm64-v8a`（v0）；`x86_64` 仅用于模拟器调试 |

---

## 5bis. UI 适配：手机与平板同一套代码

**目标**：手机竖屏、手机横屏、平板横屏、分屏四种形态都能用，不做两套 App。

| 断点 | 判定 | 布局 |
|---|---|---|
| 紧凑（<600dp） | 手机竖屏 / 小折叠 | 单栏：状态 → 对话 → 按钮 → 日志（占满剩余高度） |
| 中等（600–839dp） | 平板竖屏 / 手机横屏 | 单栏加宽，对话高度改为权重，边距 22dp |
| 展开（≥840dp） | 平板横屏（3096×2048 ≈ 1032dp） | 双栏：左「状态+对话+按钮」右「日志」，比例 3:2 |

**实现约束**

1. 断点只判 `smallestScreenWidthDp`，不判机型、不判分辨率像素值。
2. 布局重建放在 `onConfigurationChanged`，状态与日志从 `EngineBus` 回放，不丢。
3. 所有尺寸走 `dp()`，禁止裸像素；字号用 sp 语义（12/14/22）。
4. 平板双栏时对话区高度用 weight，不用固定 150dp。
5. 验收矩阵：1080×2340/420dpi（手机）、2560×1600/320dpi（平板横屏）、分屏。

> 第 2 周迁移到 Compose 时保持同一断点表；UI 框架可换，断点与信息层级不换。

## 6. 六份契约

### 6.1 RuntimeBackend（运行时）

```ts
export type BackendId = 'proot' | 'avf' | 'remote';

export interface RuntimeProbe {
  backend: BackendId;
  available: boolean;
  androidSdk: number;
  abi: 'arm64-v8a' | 'x86_64';
  reasons: string[];   // 不可用原因，直接展示在诊断卡
  limits: { maxProcs: number; memoryMbMax: number; gpu: false; nesting: false };
}

export interface RuntimeProfile {
  id: string;                    // 'ubuntu-24.04-node24'
  rootfs: { url?: string; sha256: string; sizeBytes: number; bundled: boolean };
  node: '24.x';
  packs: string[];               // 'git' | 'python' | 'rust'
}

export interface StartOptions {
  profile: RuntimeProfile;
  workspace: string;             // 宿主侧绝对路径，映射到 guest /workspace
  env: Record<string, string>;   // 不含密钥，密钥走 SecretBroker
  network: 'host' | 'none';
  memoryMb?: number;
}

export interface RuntimeHandle {
  id: string;
  backend: BackendId;
  guestHome: string;
  endpoints: { exec: string; pty: string };
  startedAt: number;
}

export interface RuntimeBackend {
  readonly id: BackendId;
  probe(): Promise<RuntimeProbe>;
  prepare(p: RuntimeProfile, onProgress: (pct: number, stage: string) => void): Promise<void>;
  start(o: StartOptions): Promise<RuntimeHandle>;
  exec(h: RuntimeHandle, argv: string[], o?: ExecOptions): Promise<ExecResult>;
  pty(h: RuntimeHandle, o?: PtyOptions): Promise<PtyChannel>;
  fs(h: RuntimeHandle): RuntimeFs;                 // read/write/list/stat/watch
  forward(h: RuntimeHandle, guestPort: number): Promise<number>;
  snapshot(h: RuntimeHandle): Promise<string>;     // 返回快照 ID
  stop(h: RuntimeHandle, mode: 'graceful' | 'kill'): Promise<void>;
}
```

**当前实现**：`ProotBackend`（PRoot + Ubuntu 24.04 arm64 minimal + Node 24 + git）。
**空槽**：`AvfBackend` 只实现 `probe()` 返回 `available:false`，UI 不显示该项，其余方法 `throw new UnsupportedError()`。这 40 行代码就是「未来可换后端」的全部成本。

### 6.2 AgentAdapter（引擎）

```ts
export interface AgentCapabilities {
  streaming: boolean;
  tools: boolean;
  approvals: boolean;
  plugins: boolean;
  subagents: boolean;
  resume: boolean;
}

export type AgentEvent =
  | { t: 'assistant.delta'; seq: number; text: string }
  | { t: 'assistant.done';  seq: number; messageId: string }
  | { t: 'tool.call';       seq: number; callId: string; name: string; argsRef: string }
  | { t: 'tool.result';     seq: number; callId: string; ok: boolean; preview: string }
  | { t: 'approval.request'; seq: number; req: ApprovalRequest }
  | { t: 'plugin.ui';       seq: number; pluginId: string; node: UiNode }
  | { t: 'session.usage';   seq: number; tokensIn: number; tokensOut: number }
  | { t: 'error';           seq: number; code: string; message: string };

export interface AgentAdapter {
  readonly id: string;          // 'dsh' | 'acp:claude-code'
  readonly version: string;
  capabilities(): AgentCapabilities;
  boot(rt: RuntimeHandle, cfg: EngineConfig): Promise<void>;
  createSession(o: CreateSessionOptions): Promise<SessionRef>;
  send(s: SessionRef, input: UserInput): AsyncIterable<AgentEvent>;
  respondApproval(s: SessionRef, id: string, d: 'allow' | 'allow_once' | 'deny'): Promise<void>;
  cancel(s: SessionRef): Promise<void>;
  close(s: SessionRef): Promise<void>;
}
```

**DSH 接入方式**：走 `@deepseek-ai/dsh-sdk-app`（stdio JSON-RPC + 进程生命周期，public、MIT），宿主以 JSON-RPC 驱动引擎，与我们宿主 IPC（独立进程 + NDJSON）同构。

> ⚠️ 2026-12-09 验证：官方 `dsh-acp` / `dsh-headless` / `dsh-web-app` 的**最新版本线均为 `publishConfig.access: restricted`（外部不可安装）**，且 dsh-acp 标注 Automation-only、仅 0.0.1-rc.1。可安装的只有 0.2.2-rc.5 公开线。因此：**钉住 0.2.2-rc.5 线接入，不直接依赖这些 bundle 包名的新版本**；若能力有缺口，写宿主侧 DSH 插件补齐，**不 fork 引擎、不重写引擎**——这是「社区插件免费兼容」的唯一来源。

**事件背压**：`seq` 单调递增，UI 侧按 30fps 合帧；丢弃只允许发生在 `assistant.delta`，其余事件不可丢。

### 6.3 PluginContract（插件）

**清单（manifest.json）**

```json
{
  "schemaVersion": 1,
  "id": "com.example.translate",
  "name": "划词翻译",
  "version": "0.1.0",
  "engines": { "dsh": ">=0.2.2-rc.5 <0.3" },
  "entry": { "node": "dist/index.js", "ui": "dist/ui.json" },
  "capabilities": {
    "fs": { "read": ["$WORKSPACE/**"], "write": ["$WORKSPACE/.cache/**"] },
    "net": { "domains": ["api.example.com"], "methods": ["POST"] },
    "exec": [],
    "ui": { "components": ["markdown", "form", "status"], "island": false }
  },
  "secrets": ["TRANSLATE_API_KEY"],
  "activation": "onDemand"
}
```

**UI 协议**

```ts
export interface UiNode {
  type: 'markdown' | 'text' | 'code' | 'diff' | 'table' | 'list'
      | 'form' | 'status' | 'image' | 'file' | 'terminal' | 'island';
  props: Record<string, unknown>;
  children?: UiNode[];
  on?: Record<string, { action: string; payload?: unknown }>;
}
```

**三档渲染**

| 档位 | 适用 | 实现 | 成本 |
|---|---|---|---|
| 原生组件 | AI 生成的插件（强制）、高频社区插件 | Compose 组件，schema 校验后渲染 | 低 |
| 声明式降级 | 组件未注册但结构兼容 | 就近映射到 `text` / `list` / `code` | 极低 |
| Web 岛 | 社区复杂插件兜底 | 仅插件面板内，独立进程 + 禁网默认 + 只允许 postMessage | 中 |

> 注意：Web 岛不是把整个 App 做成 WebView。它只是一个**隔离舱**，且默认关闭，只能由用户为单个插件开启。

**版本协商**：`schemaVersion` 不匹配 → 拒绝激活并提示；组件缺失 → 走降级链，不崩溃。

### 6.4 StateContract（状态）

```ts
export interface SessionState {
  id: string;
  engineId: string;        // 'dsh@0.2.2-rc.5'
  workspace: string;       // 树哈希（SHA-256，内容寻址；JDK 自带，零依赖）
  pluginSet: string;       // 排序后的 pluginId@version 集合的哈希
  transcript: string;      // 追加式日志引用
  createdAt: number;
  // 关键：没有 hostRef —— 会话不绑定任何一台设备
}

export interface SnapshotStore {
  putTree(dir: string): Promise<string>;          // 返回树哈希（SHA-256），自动去重
  materialize(hash: string, dest: string): Promise<void>;
  diff(a: string, b: string): Promise<ChangeSet>;
  gc(keep: { days: number; maxBytes: number }): Promise<void>;
}
```

**会话迁移算法（跨端接力的基础）**

1. 停源端引擎 → 取 `workspace` 树哈希 + `transcript` 末尾 N 条。
2. 目标端 `materialize(workspace)`。
3. 目标端按 `pluginSet` 校验插件版本，缺则降级或拒绝。
4. 重放 transcript 作为上下文（不重放工具副作用）。
5. 重建会话并续跑。滚动位置与草稿由 UI 层单独持久化。

### 6.5 CapabilityContract（权限）

```ts
export interface CapabilityGrant {
  pluginId: string;
  caps: {
    fs?: { read: string[]; write: string[] };
    net?: { domains: string[]; methods?: string[] };
    exec?: { binaries: string[] };
    ui?: { island: boolean };
  };
  grantedAt: number;
  expiresAt?: number;
}

export interface ApprovalRequest {
  id: string;
  kind: 'fs' | 'net' | 'exec' | 'install' | 'irreversible';
  summary: string;      // 一句话人话：「读取你的工作区文件」
  detail: string;
  risk: 'low' | 'medium' | 'high';
  rememberable: boolean;
}
```

**执行分三级，按插件来源区分**

| 级别 | 适用 | 强制方式 |
|---|---|---|
| D · 声明 | 社区插件（首次运行） | 清单声明 + 静态扫描 + 用户确认，事后审计 |
| P · 代理 | **AI 生成的插件（一律）** | 所有 fs/net/exec 必须经 `@mhost/plugin-sdk` 走宿主 RPC，未声明即拒绝 |
| V · 虚拟机 | 将来（AVF） | 真隔离，当前不做 |

> 这是本文档最重要的安全决策：**你自己生成的代码，没有「信任」这个选项，必须走代理。** 社区插件反而可以走声明，因为它们有作者声誉与源码可审。

### 6.6 BuildContract（构建与分发）

| 产物 | 内容 | 体积预算 |
|---|---|---|
| `mhost-<ver>-host.apk` | 宿主 + 运行时下载器（在线模式） | ≤ 35MB |
| `mhost-<ver>-offline.apk` | 宿主 + 内置 rootfs（离线模式） | ≤ 220MB |
| `runtime-pack-<ver>.tar.zst` | rootfs + node + dsh + node_modules 预打包 | ≤ 180MB |

- 首次启动只解包，不 `npm install`；`node_modules` 打成镜像层，安装插件时才增量写。
- 签名：自签 keystore，公钥指纹写进 README；不追求商店签名。
- 更新：`update.json` + `SHA256SUMS`，应用内检查但**默认不自动下载**（个人项目，避免流量与事故）。

---

## 7. 插件工厂闭环

### 7.1 状态机

```
draft → generated → validated → sandboxed → installed → active
                         │            │           │
                         └────────────┴───────────┴──→ failed → rolled_back
```

### 7.2 七步与四道闸

| 步 | 动作 | 闸门 | 失败处理 |
|---|---|---|---|
| 1 | 自然语言 → 骨架（manifest + handler + ui.json + 测试） | — | 重试一次，仍失败则展示模板让用户改 |
| 2 | Schema 校验（manifest / ui / TS 语法） | G1 | 把错误回喂模型自动修，最多 2 轮 |
| 3 | 安全扫描（危险 API、下载执行、路径逃逸、eval、child_process） | G2 | 命中即拒，不可覆盖 |
| 4 | 沙箱试跑（断网、只读工作区、5s 超时、mock 宿主） | G3 | 标记失败，展示堆栈 |
| 5 | 权限确认（一句话说明它要什么） | G4 | 用户拒绝则停在 installed 不激活 |
| 6 | 原子安装（版本目录 + registry 指针原子切换） | — | 指针不切换，旧版本不受影响 |
| 7 | 热激活（HMR + UI 树重绘） | — | 3 次启动失败或 5 分钟内崩溃 2 次 → 自动回滚 |

### 7.3 生成侧的工程约束

- 只允许 `import '@mhost/plugin-sdk'`，其余依赖走白名单。
- 把 SDK 的 `.d.ts` 作为**唯一真相**塞进系统提示，而不是写自然语言文档（文档会漂，类型不会）。
- 固定模板 3 套：纯工具（无 UI）、面板型（有 UI）、事件型（监听会话）。模型只能填槽，不能改结构。
- 生成产物必须自带一条 `smoke.test.ts`，沙箱阶段跑它。

---

## 7bis. 自举路线（用软件造软件）

> 目标：v1 之后，日常功能补足与插件迭代全部在本 App 的对话框内完成，不再依赖任何外部 AI 客户端。
> 前提：推理仍走模型 API（本机 4B 为可选降档），「不依赖外部客户端」不等于「不联网」——摆脱的是客户端，不是模型。

### 7bis.1 三个圈：先画边界，再谈自举

| 圈 | 内容 | 能否在对话框内改 | 生效方式 |
|---|---|---|---|
| **插件层** | 新工具、新面板、新交互、新数据源、已有插件的新版本 | 能 | 工厂七步（§7.2）+ 热激活 |
| **数据层** | 主题、布局、默认值、提示词、技能包、快捷指令 | 能 | Schema 校验 + 运行时替换，宿主零改动 |
| **宿主壳** | Compose 代码、六份契约、工厂自身、权限网关 | 默认不能（无 APK 编译能力） | 只能走 7bis.4 外环 |

**三条设计纪律**

1. **插件优先**：任何新功能默认做成插件，除非能举出插件层做不到的具体理由。这条写进 CONTRIBUTING，也写进你自己的肌肉记忆。
2. **壳要无聊**：宿主的职责上限是「渲染 + 编排 + 裁决」，不承载任何业务功能。越无聊，冻结得越安心。
3. **表达力优先**：`UiNode` 每多一种节点类型，宿主就少一次改动。UiNode 的表达力是宿主的第一优先级 KPI，不是「以后再说」。

### 7bis.2 冻结核心（那 10%）

以下模块编译进宿主，**不接受插件注入，也不接受工厂修改**：

| 冻结项 | 为什么 | 实现约束 |
|---|---|---|
| Schema 注册表 | 它定义「什么 UI 合法」 | 只读表，运行时不可增删 |
| ApprovalGateway | 它裁决「谁能做什么」 | 管理 API 不接受 pluginId 调用（调用栈校验） |
| SecretBroker | 它是密钥唯一出口 | 不向插件暴露原始 key，只发 5 分钟令牌 |
| PluginRegistry 指针与审计日志 | 它决定「哪个版本在跑」 | 只有宿主进程可原子切换 |
| 工厂四道闸 | 它们批准 AI 改东西 | 闸门逻辑不可被生成物覆盖 |

一句话：**AI 可以改一切，唯独不能改「批准 AI 改东西」的那部分。**

### 7bis.3 启动顺序（不能倒）

| 阶段 | 时间 | 动作 | 通过标准 |
|---|---|---|---|
| 1 · 吃狗粮 | 第 4–5 周 | 插件宿主一通，日常缺什么就用工厂生成什么 | 一周内至少 3 个自产插件进入日常使用 |
| 2 · 可回滚 | 第 6 周 | 快照 + 回滚就绪，才敢让 AI 大胆改 | 故意装坏 3 个插件，全部 30 秒内复原 |
| 3 · 插件自迭代 | 第 7 周 | AI 修改已安装插件的下一版，走同一套闸门 | 同一插件连续 3 个 AI 版本，无需手改代码 |
| 4 · 外环打通 | v1 | git → CI → 自更新全线闭环 | 在 App 内改一行宿主文案，20 分钟内新版装回手机 |
| 5 · 完全体 | — | 需求即对话，对话即版本 | 连续 30 天不为一功能开电脑 |

**两个反模式**，犯一个就会卡死：先让 AI 改宿主、后建闸门（顺序倒置）；先做主题工作室、后做插件宿主（把外围当核心）。

### 7bis.4 外环管线（宿主壳的合法演进通道）

```mermaid
flowchart LR
  A["对话框：给侧栏加 X"] --> B["PRoot 内：改源码 + 跑单测"]
  B --> C["git commit / push（App 内）"]
  C --> D["GitHub Actions：构建 + 签名 APK"]
  D --> E["update.json + SHA256SUMS"]
  E --> F["App 内检查更新 → 下载"]
  F --> G["唤起安装器 → 新版启动"]
  G --> A
```

**前置条件**

| 条件 | 要求 |
|---|---|
| git 凭据 | 存 Keystore，细粒度 token（只对单一仓库 write），可随时吊销 |
| 产物校验 | 强制校验 sha256 + 签名指纹，不匹配拒绝安装 |
| 回滚通道 | 保留上一版 APK；安装失败或启动失败时提示一键回退 |
| 灰度 | 先装 `.run` 独立包名的自测包，稳定后再覆盖正式包 |
| 失败可见 | CI 失败日志经 GitHub API 拉回，进诊断卡 |

> 优先级提醒：外环是 v1 之后的事。插件都写不稳的时候让 AI 改宿主，等于让它直接动手术台。

### 7bis.5 三条安全线

| 线 | 规则 | 违反后果 |
|---|---|---|
| **冻结核心** | 插件与管理 API 物理隔离，调用栈校验 | 拒装 + 审计记录 |
| **自改不豁免** | AI 生成的「修改已有插件」版本同样过四道闸，同样可回滚 | 不通过则停留在旧版，不影响在用版本 |
| **分级熔断** | 5 分钟内崩溃 2 次自动停用；同类再犯加一道人工审查 | 连续两次触发则禁用该插件族 |

### 7bis.6 自举是否成立：四个可验证信号

| 信号 | 阈值 | 不达标的含义 |
|---|---|---|
| 新功能里插件占比 | ≥ 80% | 7bis.1 的边界画错了，壳太重 |
| 「说一句」到「能用」 | ≤ 3 分钟 | 工厂链路太长，或模型质量不够 |
| 改坏后恢复 | ≤ 30 秒 | 快照/回滚没做对，自举不安全 |
| 连续不碰电脑 | ≥ 30 天 | 外环没通，仍是个「客户端」 |

四个信号里，前三个在 v1 前就必须达标，第四个是 v1 的门槛。

---

## 8. 安全模型

### 8.1 威胁与缓解

| 威胁 | 具体场景 | 缓解 |
|---|---|---|
| 密钥外泄 | 插件读取环境变量或配置文件 | 密钥只在宿主 Keystore，插件经 SecretBroker 取短时令牌（TTL 5 分钟、绑定 pluginId） |
| 越界读文件 | 插件 `fs.read('/data/...')` | 代理层 `realpath` 后比对白名单；拒绝符号链接逃逸 |
| 外联 C2 | 插件连任意域名 | 域名白名单 + DNS 由宿主解析；未声明域名直接拒绝 |
| 破坏性命令 | AI 生成 `rm -rf` | 默认只读；写操作先快照；`exec` 需显式授予 |
| 供应链投毒 | 社区 npm 包被替换 | lockfile 固定 + 完整性校验 + 首次运行人工确认 |
| 无障碍滥用 | 模拟点击支付 | 无障碍能力默认不给插件，仅宿主内置流程可用 |

### 8.2 密钥与凭据

- 存储：Android Keystore（AES-GCM），密文落盘。
- 使用：引擎启动时解密到 `$HOME/.mhost/secrets`（`0600`），进程退出即删。
- 绝不通过环境变量传递（`/proc/<pid>/environ` 对同 UID 可读）。
- 插件拿到的永远是代理令牌，不是原始 key。

### 8.3 审计

- 追加式 `audit.jsonl`：谁（pluginId/宿主）、何时、申请了什么能力、批没批、执行结果。
- 保留 30 天或 50MB，环形清理。
- 用户可在「诊断卡」里导出最近 200 条。

---

## 9. 存储布局与预算

```
/data/data/<pkg>/files/
  rootfs/            只读，哈希校验           ~450MB（解包后）
  overlay/           可写层                  ~50MB 起
  home/              DSH_HOME / 配置 / 密钥    ~20MB
  workspace/<proj>/  用户项目                 用户决定
  snapshots/objects/ CAS 对象（SHA-256 分片）  ~1.2× 工作区
  plugins/<id>/<ver>/ 已安装插件               ~2–20MB/个
  ipc/engine.sock
  logs/              环形 5MB × 3
```

**首次安装占用预算：约 900MB–1.3GB**（含 rootfs、node_modules 预打包、日志与快照余量）。安装前明确告知，并提供「仅在线模式」（不下 rootfs，约 40MB）。

---

## 10. 性能与体积预算

| 指标 | 目标 | 测量方式 |
|---|---|---|
| UI 冷启到可输入 | ≤ 2.5s | Macrobenchmark |
| 引擎就绪（热） | ≤ 1s | `host.hello` 往返 |
| 引擎就绪（冷） | ≤ 8s | 进程拉起到握手 |
| 首次准备（解包） | ≤ 90s | 进度打点 |
| 工具调用附加延迟 | ≤ 150ms | 宿主代理往返 |
| PTY 回显 | ≤ 60ms | 按键到字节回显 |
| 常驻内存（空闲 / 会话中） | ≤ 350MB / ≤ 1.2GB | `dumpsys meminfo :engine` |
| 增量快照（100MB 工作区） | ≤ 1.5s | CAS 去重后写入 |
| 安装一个插件 | ≤ 10s | 含校验与激活 |

**低端机降级策略**：RAM ≤ 6GB 时关闭 Web 岛、限制并发会话为 2、插件安装前先 GC 快照。

---

## 11. 技术选型

| 决策点 | 选择 | 理由 | 备选 |
|---|---|---|---|
| UI | **Kotlin + Jetpack Compose**（v0 默认） | 无第二运行时、体积小、前台服务/无障碍/文件直连；流式事件高频刷新无桥接成本 | Flutter（若 12 个月内确定上 iOS/鸿蒙，可换；只影响 L5） |
| 运行时 | PRoot + Ubuntu 24.04 arm64 minimal | 免 root、覆盖 API 26+ 全设备 | AVF（空槽） |
| 引擎 | 官方 `@deepseek-ai/dsh`（MIT） | 社区插件兼容免费获得 | Claude Code / opencode（后续适配器） |
| IPC | Unix domain socket + NDJSON | 简单、可调试、无端口冲突 | gRPC（过重） |
| 元数据 | SQLite（Room） | 会话、插件注册表、审计索引 | 文件 + JSON（查询差） |
| 快照 | SHA-256 CAS + zstd 导出 | 去重、增量快、可移植；JDK 自带 MessageDigest（blake3 的 JVM 生态不健康，见 §17） | tar 全量（慢、占空间） |
| 密钥 | Android Keystore AES-GCM | 系统级、免自造 | — |
| 构建 | Gradle + GitHub Actions | 公开、可复现 | 本地脚本 |
| 日志 | 环形缓冲 + 一键导出 | 真机排障必需 | Logcat 直读（不脱敏） |

> **UI 层的决定不影响任何契约。** 这是分层最大的好处：换 UI 不用动 L1–L4。

---

## 12. 里程碑（8 周，单人）

| 周 | 交付 | 验收 |
|---|---|---|
| 1 | PRoot rootfs 构建脚本、Node 24、dsh 启动、终端回显 | 平板上离线起引擎，`dsh --version` 与一次对话成功 |
| 2 | 六份契约 v0（接口 + 错误语义）、EngineSupervisor、前台服务、健康检查 | 杀进程能自动重启；三次失败出诊断卡 |
| 3–4 | Compose 聊天壳、会话服务、审批卡、文件树、终端 | 完整一轮：读文件 → 改文件 → 跑命令 → 出 diff，全程可批准 |
| 5 | 插件宿主：安装一个社区插件、原生组件渲染 8 个、Web 岛降级 | 插件出现在界面并能交互 |
| 6 | 状态契约：CAS 快照、会话解耦 | 杀引擎 → 恢复 → 草稿与滚动位置都在 |
| 7 | 插件工厂：生成 → 校验 → 沙箱 → 安装 → 热更 → 回滚 | 对话说一句 → 30 秒后插件可用 → 一键退回 |
| 8 | 体积、后台存活、崩溃恢复、README 与架构文档 | 两个包都达标；切后台 10 分钟不被杀 |

**关键顺序原则**：第 7 周之前不要碰插件工厂。工厂依赖前六周的会话、权限、快照三套机制，提前做会全部返工。

---

## 12bis. 交付关口（每个阶段的 APK 必过）

**任何 APK 在交付真机前，必须先过前两关。**

| 关口 | 在哪跑 | 内容 | 不过的后果 |
|---|---|---|---|
| G1 静态 | 云电脑，构建脚本内 | 包名/版本/SDK/权限/label/dex/签名 | 不予打包交付 |
| G2 模拟器 | 云电脑，每次交付前 | 安装、启动、启动引擎、流式、审批、导出、旋转、双配置 | 不交付真机 |
| G3 真机 | 你的平板（当前） | ROM 差异、排版观感、触摸手感 | 记录问题，进下一阶段 |

**G2 的双配置**（手机竖屏 / 平板横屏）是硬性要求：「模拟器过了 ≠ 真机过」，但「模拟器都不过 = 一定不能交付」。

> **2026-12-09 实测记录**：本云电脑无法运行 Android 模拟器——WHPX 未启用（需重启）、x86_64 镜像拒绝 TCG、强制 TCG 后 QEMU 内核不启动。经确认改为**真机全程验收**；G2 在仓库上 GitHub 后由 KVM runner 补齐（workflow 待加）。这条记录的目的不是免责，而是把「能力边界」写进底座档案。

## 13. 验收测试（五个反向 demo）

| 编号 | 测什么 | 怎么做 | 证明了什么 |
|---|---|---|---|
| T1 | 运行时插槽 | 注入一个 `FakeBackend`，不改宿主跑通会话 | 运行时契约是真的，不是口号 |
| T2 | 引擎插槽 | 接一个 mock ACP 引擎，聊天界面照常工作 | 不被 DSH 锁死 |
| T3 | 会话迁移 | 本机会话 → 杀引擎 → 快照恢复 → 续跑 | 状态不绑宿主 |
| T4 | 插件工厂 | 「做个划词翻译」→ 装上 → 能用 → 回滚 | 权限 + 插件 + 工厂闭环 |
| T5 | 低端机 | 6GB / Android 12 真机跑完上述四项 | 覆盖不是纸面数字 |

T3 与 T4 是发布时的主演示，各配一段 60 秒录屏。

---

## 14. 非目标（v0 明确不做）

- 在手机上构建 Android APK（JDK + SDK + 内存不现实）。
- AVF 实现（只留空槽）。
- 完全离线的大模型（默认 API；本机小模型列为 v1 可选项）。
- iOS / 鸿蒙版本（架构不排斥，v0 不做）。
- 应用商店上架与商用授权。
- 多用户、团队协作、云端同步。

---

## 15. 风险登记册

| 风险 | 概率 | 影响 | 缓解 |
|---|---|---|---|
| DSH 协议漂移（当前 0.2.2-rc.5） | 高 | 插件与适配器反复返工 | 钉版本 + 兼容矩阵 + 组件收敛到 8 个高频件 |
| PRoot 在个别 ROM 失效 | 中 | 部分设备无法启动 | 启动自检 + 诊断包 + 明确的设备支持表 |
| 内存不足 / 发热 | 高 | 长任务中断、体验差 | 快照休眠、并发限制、内存水位告警 |
| AI 生成插件质量差 | 高 | 工厂形同虚设 | 模板化 + 类型即文档 + 沙箱 + 自动回滚 |
| 插件安全事件 | 中 | 用户数据受损 | 代理执行 + 默认只读 + 能力确认 + 审计 |
| 单人维护跟不上 | 高 | issue 积压、口碑下滑 | 明确「个人项目」，限定支持范围，模板化答疑 |
| 被指「套壳 dsh-Go」 | 中 | 社区信任受损 | 公开架构差异与契约、保留上游致谢、聚焦工厂差异化 |
| 官方接入包版本线分裂 | 高 | 主包升级后 bundle 变 restricted，适配器失效 | 钉 0.2.2-rc.5 公开线；升级前先查 npm publishConfig.access；适配层只依赖 dsh-sdk-app 接口面 |
| HMR 文件监听在 PRoot 退化 | 中 | 插件热装变成轮询，延迟与耗电上升 | dsh-hmr 基于 chokidar，PRoot 内 inotify 需真机首验；必要时退化为轮询并设上限频率 |
| ACP 不可用导致交互事件缺失 | 中 | 审批/UI 事件流不全 | dsh-sdk-app 的 JSON-RPC 方法面要先盘点；缺口用宿主侧 DSH 插件补 |

---

## 16. 待决策项（需要你拍板）

| 编号 | 问题 | 选项 | 建议 |
|---|---|---|---|
| D1 | 模型放哪 | A 云端 API / B 本机 4B / C 混合 | **A**，先跑通体验；B 作为 v1 离线模式 |
| D2 | UI 技术栈 | Compose / Flutter | **Compose**（v0）；若确定 12 个月内跨端，改 Flutter |
| D3 | 许可证 | Apache-2.0 / MIT / AGPL | **Apache-2.0**（含专利授权，适合底座类项目） |
| D4 | DSH 版本策略 | 钉 0.2.2-rc.5 / 跟随 latest | **钉版本 + 每月评估一次升级** |
| D5 | 项目代号与包名 | — | 待定，不要用 `dsh`、`dshgo` 开头，避免混淆 |

---

## 17. 技术验证记录（2026-12-09）

开工前对文档关键假设的源码级核查，均为一手查证（GitHub / npm registry）。

| # | 假设 | 验证结果 | 对文档的影响 |
|---|---|---|---|
| V1 | PRoot + Ubuntu + Node 24 免 root 跑 Android | ✅ dsh-Go v1.7.0（内置 PRoot 5.1.107.104，单版 APK 下载 89,985 次）；DSHA 3,914★；tiny_container 4,472★；DroidDesk 4,995★ | 无需修改 |
| V2 | @deepseek-ai/dsh 主包可公开安装 | ✅ 0.2.2-rc.5，MIT，public，引擎要求 Node ≥ 24.9 | 无需修改；运行时规格维持 Node 24 |
| V3 | **走 ACP 接入 DSH** | ❌ dsh-acp 最新 0.0.1-rc.1 为 `access: restricted`（外部不可装），且标注 Automation-only | **§6.2 已改**：接入走 dsh-sdk-app（stdio JSON-RPC，public MIT）|
| V4 | dsh-headless / dsh-web-app 可用作宿主 | ⚠️ 最新版本线同样 restricted；仅 0.2.2-rc.5 公开线可用 | §6.2 已加钉版本约束 |
| V5 | dsh-hmr 可做插件热装 | ✅ 0.1.6-alpha.2，public MIT，基于 chokidar | ⚠️ PRoot 内 inotify 可靠性待真机首验（§15 已登记风险） |
| V6 | dsh-plugin-manager 可用 | ✅ public MIT（0.1.6-alpha.2），CLI/Web/agent 共用 | 无需修改 |
| V7 | blake3 用于宿主侧 CAS | ❌ JVM 生态不健康（blake3-jni 仅 7★、2022 停更） | **已改 SHA-256**（JDK 自带，零依赖）；blake3 仅在 Linux 侧可用 |
| V8 | 存在更优运行时可选项 | 📌 DSHA 宣称所用 proroot fork「零 ptrace 开销」 | 列为调研项：PRoot 调优前先实测 proroot 与官方 PRoot 的差异 |
| V9 | rootfs 必须由 Linux/CI 构建 | ✅ 已证伪：在 Windows 上以 tar→tar 交叉组装产出 `rootfs-arm64-0.2.0.tar.gz`（83.8MB，9,611 项，sha256 校验通过），全程未执行 arm64 代码。源：清华 Ubuntu 镜像、npmmirror Node 24、Termux 包源 proot 5.1.107.104 | §12 里程碑与 runtime/README 更新；CI 不再是唯一路径 |
| V10 | 可以直接以 targetSdk 34 运行 PRoot | ❌ Android 10+ W^X：targetSdk≥29 禁止 exec 应用私有目录中的文件 | **v0.2 起 targetSdk 必须为 28**（侧载前提下）；Play 上架策略另行评估 |

> 复查节奏：每次升级 DSH 版本前，先查目标包 `publishConfig.access` 与版本线，再决定跟进——这条纪律写进 CONTRIBUTING。

---

## 附录 A · JSON-RPC 方法表

| 方法 | 方向 | 说明 |
|---|---|---|
| `host.hello` | 引擎 → 宿主 | 版本、能力、插件清单摘要 |
| `runtime.prepare` | 宿主 → 引擎 | 解包进度 |
| `runtime.start` / `runtime.stop` | 宿主 → 引擎 | 生命周期 |
| `engine.boot` | 宿主 → 引擎 | 加载引擎与配置 |
| `session.create` / `session.send` / `session.cancel` | 双向 | 会话主链路 |
| `session.event` | 引擎 → 宿主 | `AgentEvent` 流 |
| `approval.request` / `approval.respond` | 双向 | 权限裁决 |
| `plugin.list` / `plugin.install` / `plugin.activate` / `plugin.rollback` | 双向 | 插件生命周期 |
| `ui.render` | 引擎 → 宿主 | 组件树增量 |
| `fs.read` / `fs.write` / `fs.watch` | 插件 → 宿主 | 代理文件访问 |
| `net.fetch` | 插件 → 宿主 | 代理网络访问 |
| `secret.token` | 插件 → 宿主 | 短时令牌 |
| `log.tail` / `diag.export` | 宿主 → 引擎 | 排障 |

## 附录 B · 最小插件示例（AI 生成的目标形态）

```
translate/
  manifest.json
  src/index.ts        # 只 import '@mhost/plugin-sdk'
  src/ui.ts           # 返回 UiNode 树
  smoke.test.ts
```

```ts
import { definePlugin, ui, fs, net } from '@mhost/plugin-sdk';

export default definePlugin({
  id: 'com.example.translate',
  async onAction(ctx, { text }) {
    const res = await net.post('https://api.example.com/translate', { text });
    return ui.markdown(`**译文**：${res.data.text}`);
  },
});
```

## 附录 C · 术语

| 词 | 含义 |
|---|---|
| 底座 | 六份契约及其实现的集合，决定能力上界 |
| 契约 | 跨层唯一通信方式，有版本、有错误语义 |
| 空槽 | 只实现 `probe()` 的后端/适配器，用于保留未来可能性 |
| 插件工厂 | 自然语言 → 插件 → 校验 → 安装 → 回滚的闭环 |
| 代理执行 | 插件所有敏感操作经宿主 RPC，未声明即拒绝 |
| 树哈希 | 工作区内容的 blake3 摘要，内容寻址的基础 |
| 反向 demo | 专挑竞品结构上做不到的能力做演示 |

---

*文档版本 v0 · 2026-12-09 · 依据：DSH 0.2.2-rc.5（MIT）、dsh-Go v1.7.0 公开架构与更新日志。*