# MHost 交接包（HANDOVER）

> 交接日期：2026-12-09 · 当前版本：v0.3.1-walk（versionCode 15）
> 接手者：任意 AI 或人类工程师。本文件 + `docs/architecture.md` + 源码 = 完整上下文。

---

## 1. 一句话项目

在 Android 手机/平板上，免 root、不依赖电脑，运行完整编码 Agent（DeepSeek Harness）：Ubuntu + Node 24 + dsh 0.2.2-rc.5 跑在 PRoot 里，宿主 App 负责进程管理、NDJSON IPC、审批 UI。终局目标是「对话即插件工厂」（见架构 §7/§7bis）。

## 2. 当前状态（诚实版）

| 能力 | 状态 |
|---|---|
| APK 可安装、开箱即用（rootfs+dsh 预装，200MB 单包） | ✅ v0.3.1 已交付，真机部分验证 |
| PRoot + Ubuntu + Node 跑通 | ✅ CI arm64 上 Verify 绿（node-in-proot v24.9.0 arm64） |
| dsh 预装 | ✅ 已打进 rootfs（661 包，检出逻辑以文件系统为准） |
| 原生库 OEM 兼容（lib/arm64 目录问题） | ✅ v0.3.1 修复（运行时枚举），**真机待验证**——这是接手者第一件事 |
| 「发消息」真 dsh 会话 | ❌ 当前仍是回显。接入方案见 §6 |
| 插件宿主 / 插件工厂 / 快照 | ❌ 未来（架构 §6.3/§7） |

**接手后第一件事**：拿到 v0.3.1 真机诊断，确认：a) rootfs 0.3.0 自动重装成功；b) `健康检查` 输出 `node-in-proot v24.9.0 arm64`；c) 握手出现 `dsh: 0.2.2-rc.5`。若 vivo 的 lib/arm64 兼容仍有问题，RuntimeManager.nativeLibDir() 是唯一需要调的地方。

## 3. 资产清单

| 资产 | 位置 |
|---|---|
| GitHub 仓库 | https://github.com/vahansy/mhost （public；CI: build-rootfs.yml） |
| 真机用户 | vivo PA2473 平板，Android 16（sdk 36），arm64，1238×788dp（sw826，双栏布局生效） |
| 本地源码 | `mobile-host/`（Java 源码 host-app/src，契约 contracts/contracts.ts，工具 tools/） |
| rootfs 组装 | `runtime/cross-assembly/`（Windows 零执行组装，README 有完整步骤与校验值） |
| 产物 | `mobile-host/build/MHost-v0.3.1-walk-full.apk`（200MB，sha256 `9498D266…0899D2AD038`） |
| CI 产物 | GitHub Actions run 48306539455 起 Build+Verify 稳定绿；rootfs-20261209-db68ec Release 有 0.2.0 包 |

## 4. 构建链（重要：非 Gradle）

**本项目不用 Gradle/AGP**（起手环境没有这些，特意走的手工链），`tools/build-apk.ps1`：

```
javac(11 target, JDK17) → jar → d8(min26) → aapt2 link(manifest+res) →
aapt add(dex+jniLibs) → .NET ZipArchive 注入 assets/rootfs(STORED) →
zipalign → apksigner(debug keystore)
```

换平台只需替换成等价物：Linux/Mac 上 `javac + d8 + aapt2 + zip + zipalign + apksigner` 全都有官方二进制，命令一一对应。三个平台级注意：MANIFEST 里 `extractNativeLibs="true"`、`targetSdkVersion=28`（W^X，见 §5-P4）、assets 注入必须保留 `.tar.gz` 全名（§5-P6）。

**版本号三处一致**：AndroidManifest.xml / tools/build-apk.ps1 的 version-code+version-name / MainActivity.BuildConfigVersion.VERSION（+ ProotAgent hello）。漏一处不致命但握手信息会骗人。

## 5. 踩坑记录（按时间序，全部真机/实测复现过——这是本包最值钱的部分）

| # | 坑 | 根因与修法 | 版本 |
|---|---|---|---|
| P1 | :engine 进程 12 秒被杀（Connection reset） | 普通后台 Service 未绑定；改 bindService 绑定，优先级继承宿主前台服务 | 0.1.1 |
| P2 | 主动「停止」被误判掉线重连 | 加 userClosed 标记，close() 前置 | 0.1.1 |
| P3 | 诊断文件看不到用户操作与引擎事件 | UI 动作与 engine.log 全部改走 EngineBus（快照统一），加 uptimeMs/lastEventAgoMs/chatChars 三字段 | 0.1.2 |
| P4 | PRoot 无法 exec rootfs 内二进制 | Android 10+ W^X：targetSdk≥29 禁止执行私有目录文件 → **targetSdk 必须钉 28**（Termux 同款做法） | 0.2.0 |
| P5 | APK 崩溃无堆栈 | MHostApp 全局 UncaughtExceptionHandler 落盘 + 启动面包屑 + 红屏「复制错误」 | 0.2.2 |
| P6 | assets 里 rootfs 文件名变 `…-0.2.0.tar`（.gz 丢了） | Windows aapt add 走 8.3 短名截断；改 .NET ZipArchive 直写（STORED，不再压缩） | 0.2.6 |
| P7 | Android 11+ 文件管理器进不去 Android/data，rootfs 没法放 | ACTION_OPEN_DOCUMENT 系统选择器导入 + 最终方案：rootfs 打进 APK assets，零外部文件 | 0.2.3/0.2.6 |
| P8 | 下载 rootfs「SecurityException: missing INTERNET permission」 | **Manifest 从第一版就漏了 INTERNET 权限**（此前下载失败也叠加了此因） | 0.2.8 |
| P9 | 「装dsh」点完黑盒 | npm 输出改流式逐行回传（engine.log 事件，10 行抽 1）+ dshInstalled 改以文件系统为准 | 0.2.9 |
| P10 | 按钮丢失（布局重构挤掉「装dsh/健康检查」） | 教训：加按钮时截图确认再发版 | 0.2.7 修复 |
| P11 | OEM 原生库目录差异：vivo Android 16 是 `lib/arm64` 而非 `lib/arm64-v8a` | RuntimeManager.nativeLibDir() 运行时枚举（nativeLibraryDir → 同级 → sourceDir/lib/*，以含 libproot.so 为准） | 0.3.1 |
| P12 | 覆盖安装不换 rootfs（握手仍报旧包） | isReadyFor(packName) 校验 etc/mhost-release 版本，不符自动重装 | 0.3.1 |
| P13 | Windows 写 .sh 出现 CRLF → bash `pipefail\r` 报错 | 一切跨平台文件用 Python `newline='\n'` 或先 `io.open(...,newline='\n')` | CI 修复 |
| P14 | PowerShell Set-Content UTF8 带 BOM → javac 报「非法字符 \ufeff」 | 落盘后去 BOM；统一用 Python 写文件 | 0.3.x |
| P15 | GitHub 登录页/网页（github.com、objects.githubusercontent.com 大部分资产域）在被墙环境不可达，仅 api.github.com、uploads.github.com 通 | 一切自动化走 API：Contents API 传文件、Releases API 发资产、Actions API 触发与查状态；**日志回传**：失败时 CI 把日志 base64 后 PUT 回仓库（FAILURE.log/VERIFY.log） | 全程 |
| P16 | HttpURLConnection 不跟随跨域重定向 | 手动跟 302（≤6 跳）；但 v0.2.6 起 rootfs 打进 assets，在线下载已是备用路径 | 0.2.5 |
| P17 | [95%] 日志刷屏 | 进度回调 5% 一档去重 | 0.2.8 |
| P18 | dsh 依赖树体积 | 661 包未压缩 626MB；瘦身只删非 linux prebuilds/测试/超大文档，**别删 @deepseek-ai 任何子包** | 0.3.0 |
| P19 | Termux 的 proot 二进制依赖 | `proot → libtalloc.so.2 + libandroid-shmem.so + libc.so(bionic)`；loader 也要带（PROOT_LOADER）。全部进 APK jniLibs（392KB） | 0.2.0 |
| P20 | Android 模拟器在此 Windows 云电脑不可用 | 三重锁：WHPX 关（启用需重启）、x86_64 镜像拒绝 TCG、forced TCG 后 QEMU 冻结。**本项目验证策略 = G1 静态 + 真机全程**，别浪费时间再试模拟器 | 0.1.x |

## 6. 下一步：接真 dsh 会话（v0.3 下半场方案）

**目标**：「发消息」→ dsh 真回答（流式）。改动集中在 `:engine` 进程：

1. `ProotAgent` 加持久进程模式：spawn `proot … node /usr/local/lib/node_modules/@deepseek-ai/dsh-sdk-app` （或 dsh CLI 的 headless 入口），stdin/stdout = JSON-RPC（NDJSON 同构，正好复用 EngineClient 的读写循环）。
2. 宿主 `session.send` 翻译成 sdk-app 的方法调用；sdk-app 的事件流翻译回 AgentEvent（assistant.delta/tool.call/approval.request——映射关系在 contracts/contracts.ts，架构 §6.2）。
3. 模型 Key：设置页录入 → Keystore 存 → 引擎启动时经环境变量注入（不要落盘明文，架构 §8.2）。DeepSeek API 域（api.deepseek.com）国内可达。
4. **先探测再接入**：不确定 sdk-app 0.2.2-rc.5 的方法面。第一版实现前，先用现成的 `runtime.exec` 在 PRoot 里跑 `/usr/bin/dsh --help` 与 sdk-app 入口探测参数（--inspect / 子命令），把真实输出的方法名抄下来再写适配层。禁止按想象写协议。
5. 验收：平板上问「列出 /workspace 的文件」，得到真实工具调用与回答。

注意 dsh-acp/dsh-headless/dsh-web-app 的**最新版本线是 npm restricted**（外部不可安装），能用的是 0.2.2-rc.5 公开线——这条已在架构 §17-V3/V4 记录，升级前先查 `publishConfig.access`（纪律见 CONTRIBUTING，未写文件，见此条即可）。

## 7. 工作流约定（已验证高效，建议沿用）

1. **真机即 CI**：每个 APK 先过 G1 静态（build 脚本自带 badging 输出），直接发用户（云电脑无模拟器，见 P20）。
2. **诊断文件驱动的迭代**：App 内置「导出诊断」（EngineBus 快照 + 设备信息 + uptime/lastEvent/chatChars），用户导出回传；每个根因都已靠这个闭环（P1/P8/P9/P11 全是）。
3. 版本号格式 `0.x.y-walk`；每版 ACCEPTANCE.md 记录改动与真机结果。
4. 用户对话即可触发完整构建（在云电脑环境），换平台后按 §4 换工具链。
5. APK 分发走 GitHub Release（用户平板可直接打开 releases 页；api 上传资产不被墙，84MB≈40s）。Release tag 规则：`apk-vX.Y.Z`。

## 8. 仓库里的文件地图

```
contracts/contracts.ts   六契约唯一真相（TS 定义；宿主接口照此）
docs/architecture.md     架构 v0（768 行：六契约/工厂/自举/验证记录/UI 断点）
host-app/                Android 宿主（无第三方依赖，纯 android.* APIs）
  src/io/mhost/host/       UA/前台服务/引擎管理/IPC 客户端/事件总线/崩溃捕获
  src/io/mhost/engine/     :engine 进程：EngineRuntimeService + Agent(M|Proot)
  src/io/mhost/host/runtime/  RuntimeManager(rootfs 生命周期)/TarExtract(自写 tar 解包)/ProotCommand(argv 构造，含 JVM 单测)
host-app/jniLibs          PRoot 五件套（Termux 二进制，MIT/GPL 注意：proot GPLv2）
runtime/                  CI 构建脚本（GitHub arm64）+ cross-assembly（Windows 组装）
tools/                    build-apk.ps1 手工链 / smoke-emulator.ps1(不再用，见P20) / push-to-github.ps1(Contents API 上传)
.github/workflows         build-rootfs.yml（arm64 runner，已稳定绿；发布步骤用 python-stdlib 版）
```

## 9. 许可与第三方

- 自有代码：拟 Apache-2.0（架构 §16-D3，未最终拍板）。
- dsh 系：MIT。Ubuntu base/Node：各自上游许可。
- **PRoot：GPL-2.0**（通过 Termux 分发）。动态链接到 App 的含义需要法务判断——个人项目/不开源商用前无碍；若未来商用需重审（或参考 dsh-Go 如何处理 AGPL + PRoot 组合）。

## 10. 给接手 AI 的三句话

1. 先读本文件 + architecture.md，再动代码；架构文档是契约不是散文。
2. 任何「我以为 dsh 是这样工作的」都要先用 runtime.exec 实测（§6.4），这一条纪律省过我们三次返工。
3. 用户是真机验收者不是测试员：给他的每一步操作都要能在日志里看到回声（EngineBus），否则返工的是你。