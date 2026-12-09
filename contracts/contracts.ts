/**
 * MHost 契约 v0 —— 唯一真相
 *
 * 规则：
 * 1. 任何一层跨层通信只能经由这里的类型；
 * 2. 新增字段必须可选（向后兼容），删除/改语义必须升 schemaVersion；
 * 3. 宿主的 Kotlin/Java 实现以本文件为准，插件 SDK 的 .d.ts 由本文件生成。
 */

/* ========================= 运行时 ========================= */

export type BackendId = 'proot' | 'avf' | 'remote';

export interface RuntimeProbe {
  backend: BackendId;
  available: boolean;
  androidSdk: number;
  abi: 'arm64-v8a' | 'x86_64';
  reasons: string[];
  limits: { maxProcs: number; memoryMbMax: number; gpu: false; nesting: false };
}

export interface RuntimeProfile {
  id: string;
  rootfs: { url?: string; sha256: string; sizeBytes: number; bundled: boolean };
  node: '24.x';
  packs: string[];
}

export interface StartOptions {
  profile: RuntimeProfile;
  workspace: string;
  env: Record<string, string>;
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

export interface ExecResult { code: number; stdout: string; stderr: string; }

export interface PtyChannel {
  write(data: string): void;
  resize(cols: number, rows: number): void;
  onData(cb: (data: string) => void): void;
  onExit(cb: (code: number) => void): void;
  close(): void;
}

export interface RuntimeFs {
  read(path: string): Promise<Uint8Array>;
  write(path: string, data: Uint8Array): Promise<void>;
  list(path: string): Promise<{ name: string; dir: boolean; size: number }[]>;
  stat(path: string): Promise<{ size: number; mtime: number; mode: number }>;
  watch(path: string, cb: (ev: { path: string; type: 'add' | 'change' | 'unlink' }) => void): () => void;
}

export interface RuntimeBackend {
  readonly id: BackendId;
  probe(): Promise<RuntimeProbe>;
  prepare(p: RuntimeProfile, onProgress: (pct: number, stage: string) => void): Promise<void>;
  start(o: StartOptions): Promise<RuntimeHandle>;
  exec(h: RuntimeHandle, argv: string[], o?: { cwd?: string; env?: Record<string, string>; timeoutMs?: number }): Promise<ExecResult>;
  pty(h: RuntimeHandle, o?: { cols?: number; rows?: number; cwd?: string }): Promise<PtyChannel>;
  fs(h: RuntimeHandle): RuntimeFs;
  forward(h: RuntimeHandle, guestPort: number): Promise<number>;
  snapshot(h: RuntimeHandle): Promise<string>;
  stop(h: RuntimeHandle, mode: 'graceful' | 'kill'): Promise<void>;
}

/* ========================= 引擎 ========================= */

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
  | { t: 'assistant.done'; seq: number; messageId: string }
  | { t: 'tool.call'; seq: number; callId: string; name: string; argsRef: string }
  | { t: 'tool.result'; seq: number; callId: string; ok: boolean; preview: string }
  | { t: 'approval.request'; seq: number; req: ApprovalRequest }
  | { t: 'plugin.ui'; seq: number; pluginId: string; node: UiNode }
  | { t: 'session.usage'; seq: number; tokensIn: number; tokensOut: number }
  | { t: 'error'; seq: number; code: string; message: string };

export interface EngineConfig {
  home: string;
  workspace: string;
  model: { provider: string; model: string; apiKeyRef: string };
  plugins: string[];
}

export interface AgentAdapter {
  readonly id: string;
  readonly version: string;
  capabilities(): AgentCapabilities;
  boot(rt: RuntimeHandle, cfg: EngineConfig): Promise<void>;
  createSession(o: { workspace: string; name?: string }): Promise<{ id: string }>;
  send(session: string, input: { text: string }): AsyncIterable<AgentEvent>;
  respondApproval(session: string, id: string, d: 'allow' | 'allow_once' | 'deny'): Promise<void>;
  cancel(session: string): Promise<void>;
  close(session: string): Promise<void>;
}

/* ========================= 插件 ========================= */

export interface PluginManifest {
  schemaVersion: 1;
  id: string;
  name: string;
  version: string;
  engines: Record<string, string>;
  entry: { node: string; ui?: string };
  capabilities: {
    fs?: { read: string[]; write: string[] };
    net?: { domains: string[]; methods?: string[] };
    exec?: { binaries: string[] };
    ui?: { components: string[]; island: boolean };
  };
  secrets?: string[];
  activation: 'onDemand' | 'onStartup';
}

export type UiNodeType =
  | 'markdown' | 'text' | 'code' | 'diff' | 'table' | 'list'
  | 'form' | 'status' | 'image' | 'file' | 'terminal' | 'island';

export interface UiNode {
  type: UiNodeType;
  props: Record<string, unknown>;
  children?: UiNode[];
  on?: Record<string, { action: string; payload?: unknown }>;
}

/* ========================= 状态 ========================= */

export interface SessionState {
  id: string;
  engineId: string;
  workspace: string;   // SHA-256 树哈希
  pluginSet: string;   // 排序后的 pluginId@version 集合哈希
  transcript: string;
  createdAt: number;
  // 关键：没有 hostRef —— 会话不绑定任何设备
}

export interface SnapshotStore {
  putTree(dir: string): Promise<string>;
  materialize(hash: string, dest: string): Promise<void>;
  diff(a: string, b: string): Promise<{ path: string; kind: 'add' | 'mod' | 'del' }[]>;
  gc(keep: { days: number; maxBytes: number }): Promise<void>;
}

/* ========================= 权限 ========================= */

export interface CapabilityGrant {
  pluginId: string;
  caps: PluginManifest['capabilities'];
  grantedAt: number;
  expiresAt?: number;
}

export interface ApprovalRequest {
  id: string;
  kind: 'fs' | 'net' | 'exec' | 'install' | 'irreversible';
  summary: string;
  detail: string;
  risk: 'low' | 'medium' | 'high';
  rememberable: boolean;
}