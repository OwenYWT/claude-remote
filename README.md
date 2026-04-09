# Claude Code Remote Control

通过 Android 手机远程监控和控制 Mac 上运行的 Claude Code 会话。

---

## 自动部署指南

> **本文件面向 AI Agent 自动执行。** 按顺序执行以下步骤即可完成部署，无需人工干预。
>
> **前置要求**:
> - macOS（Intel 或 Apple Silicon）
> - Node.js 18+（`node -v` 验证）
> - 一台 Android 手机（Android 8.0+），与 Mac 在同一 WiFi 网络
> - （可选）ADB 已安装（用于自动推送 APK 到手机）

### Step 1: 构建并启动 Bridge Server

```bash
cd bridge-server
npm install
npm run build
node dist/index.js
```

启动成功后终端会打印配对信息和 QR 码：

```
╔══════════════════════════════════════════════╗
║     Claude Code Remote Control — Bridge      ║
║  Server:     http://0.0.0.0:3100             ║
║  Pair Code:  850725                          ║
║  FCM:        disabled (no push)              ║
║  Hook Auth:  enabled                         ║
╚══════════════════════════════════════════════╝

Scan QR code with the Android app (local network):
  http://192.168.1.100:3100#850725

  ▄▄▄▄▄▄▄...（QR 码）
```

**手机可以直接扫描终端显示的 QR 码完成配对**，无需手动输入。也可以记录 **Pair Code**（6位数字）手动输入。

后台运行方式：

```bash
nohup node dist/index.js > bridge.log 2>&1 &
```

### Step 2: 配置 Claude Code Hooks

> **关键步骤**。Hooks 让 Claude Code 在工具执行前/后通知 Bridge Server，实现实时监控和远程审批。
> 手机未连接时所有工具调用自动放行，不影响终端正常使用。

#### 2a. 读取 Hook Secret

Bridge Server 首次启动时自动生成 Hook Secret 并持久化。读取方式：

```bash
cat ~/.claude-remote/bridge-state.json | python3 -c "import sys,json; print(json.load(sys.stdin)['hookSecret'])"
```

记录输出的字符串值，下一步需要。

#### 2b. 写入 hooks 配置到 `~/.claude/settings.json`

> **重要**: 如果 `~/.claude/settings.json` 已有内容，需要 **合并** `hooks` 字段到现有配置，不要覆盖已有的其他配置项（如 `env`、`effortLevel` 等）。如果文件不存在或为空，直接写入即可。

将下面 JSON 中的 `{{HOOK_SECRET}}` 全部替换为 Step 2a 中获取的实际值。

> **Hook 类型说明**: 使用 Claude Code 原生的 `type: "http"` Hook。Claude Code 自动将工具调用信息作为 HTTP POST body 发送到 Bridge Server。
> - `PreToolUse` timeout 设为 300000ms（5分钟），因为远程审批模式下需等待手机端用户操作
> - `PostToolUse` 和 `Stop` timeout 设为 3000ms，它们只做通知不需要等待

```json
{
  "hooks": {
    "PreToolUse": [
      {
        "matcher": "",
        "hooks": [
          {
            "type": "http",
            "url": "http://localhost:3100/hooks/pre-tool-use?secret={{HOOK_SECRET}}",
            "timeout": 300000
          }
        ]
      }
    ],
    "PostToolUse": [
      {
        "matcher": "",
        "hooks": [
          {
            "type": "http",
            "url": "http://localhost:3100/hooks/post-tool-use?secret={{HOOK_SECRET}}",
            "timeout": 3000
          }
        ]
      }
    ],
    "Stop": [
      {
        "matcher": "",
        "hooks": [
          {
            "type": "http",
            "url": "http://localhost:3100/hooks/stop?secret={{HOOK_SECRET}}",
            "timeout": 3000
          }
        ]
      }
    ]
  }
}
```

#### 2c. 验证 hooks 生效

```bash
curl -s http://localhost:3100/health | python3 -c "import sys,json; d=json.load(sys.stdin); print('Bridge Server OK' if d.get('status')=='ok' else 'ERROR')"
```

验证 settings.json 写入正确：

```bash
python3 -c "
import json
with open('$HOME/.claude/settings.json') as f:
    s = json.load(f)
hooks = s.get('hooks', {})
expected = ['PreToolUse', 'PostToolUse', 'Stop']
missing = [h for h in expected if h not in hooks]
if missing:
    print(f'ERROR: 缺少 hooks: {missing}')
else:
    print('Hooks 配置正确')
"
```

### Step 3: 安装 Android App

**方式 A: 使用预编译 APK（推荐）**

```bash
# 如果电脑已连接手机（USB 调试）
adb install release/claude-remote.apk
```

或将 `release/claude-remote.apk` 通过任意方式传到手机安装（微信文件传输、蓝牙、USB 拷贝等）。

**方式 B: 从源码编译**

需要 Android SDK（JDK 17+）：

```bash
cd android-app
./gradlew assembleDebug
# 产物: app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/debug/app-debug.apk
```

### Step 4: 手机连接

告知用户执行以下操作：

**方式 A: 扫描二维码（推荐）**

1. 打开 Claude Remote App
2. 点击「扫描二维码」
3. 对准 Mac 终端上显示的 QR 码
4. 自动填入地址和配对码并连接

**方式 B: 手动输入**

1. 打开 Claude Remote App
2. **服务器地址**填 Mac 的局域网 IP + 端口，格式 `http://IP:3100`
   - 获取 Mac IP：`ipconfig getifaddr en0`（WiFi）或 `ipconfig getifaddr en1`
3. **配对码**填 Step 1 终端显示的 6 位数字
4. 点击「连接」

连接成功后自动进入控制台，显示当前运行的 Claude Code 会话列表。

> **注意**：手机和 Mac 需要在同一局域网（同一 WiFi）。

---

## 功能列表

| 功能 | 说明 |
|------|------|
| **二维码扫描配对** | 手机扫描终端 QR 码一键连接，无需手动输入地址和配对码 |
| **实时会话监控** | 查看所有运行中的 Claude Code 会话，实时显示 AI 输出（用户消息、助手回复、工具调用、工具结果） |
| **远程权限审批** | 远程模式下，Claude Code 工具执行需手机审批（允许/拒绝），终端等待手机决定。使用 `hookSpecificOutput.permissionDecision` 格式，审批后终端不再重复询问 |
| **远程回答问题** | Claude 的 AskUserQuestion 交互可以从手机选择选项回答，答案通过 `updatedInput.answers` 传回，无需回到终端 |
| **远程发送指令** | 从手机向 Claude Code 会话发送文本指令 |
| **文件变更预览** | Edit/Write 工具调用时显示文件路径和 diff 预览（红删绿增） |
| **自动审批规则** | 设置页配置规则，匹配的工具调用自动允许/拒绝，无需手动审批 |
| **会话成本统计** | 实时显示每个会话的 Token 用量和估算费用（基于 Claude Opus 4 定价） |
| **远程创建会话** | 从手机远程创建新的 Claude Code 会话 |
| **无连接自动放行** | 手机未连接 Bridge Server 时，所有工具调用自动放行，不影响终端正常使用 |
| **推送通知** | Claude Code 完成任务时发送 FCM 推送（需配置 google-services.json） |

## 两种控制模式

在 App 控制台页面通过开关切换：

| 模式 | 行为 |
|------|------|
| **监控模式**（默认，开关关闭） | 手机显示会话和输出，权限由终端处理，手机不收到权限通知。工具调用不被拦截 |
| **远程控制**（开关打开） | 权限请求发到手机审批（允许/拒绝），终端挂起等待手机决定。审批通过后终端直接执行，不再二次确认。超时 5 分钟自动拒绝 |

## 架构概览

```
┌─────────────┐        WebSocket         ┌──────────────────┐       HTTP Hooks        ┌─────────────┐
│ Android App │ <----------------------> │  Bridge Server   │ <---------------------> │ Claude Code │
│  (手机端)   │    ws://mac:3100/ws      │  (Mac:3100)      │  localhost:3100/hooks/* │  (终端)     │
└─────────────┘                          └──────────────────┘                         └─────────────┘
                                                │
                                                v
                                    ~/.claude-remote/bridge-state.json
                                         (持久化状态)
```

**数据流**:
1. Claude Code 执行工具前 -> 通过 HTTP Hook 发送 `PreToolUse` 到 Bridge Server
2. Bridge Server 判断:
   - 无手机连接 -> 返回空响应 `{}`，终端按默认行为处理
   - 监控模式 -> 返回空响应 `{}`，同时通过 WebSocket 推送给手机显示
   - 远程模式 -> 挂起请求，通过 WebSocket 推送给手机等待审批
3. 手机审批 -> Bridge Server 返回 `hookSpecificOutput.permissionDecision: "allow"/"deny"`
4. Claude Code 收到 `"allow"` -> 跳过终端权限提示，直接执行工具
5. 工具执行完毕 -> `PostToolUse` Hook 将结果转发给手机显示

**Hook 响应格式（重要）**:

PreToolUse Hook 必须使用 `hookSpecificOutput` 格式（非已废弃的顶层 `decision` 字段）：

```json
// 允许工具执行，跳过终端权限提示
{
  "hookSpecificOutput": {
    "hookEventName": "PreToolUse",
    "permissionDecision": "allow"
  }
}

// 拒绝工具执行
{
  "hookSpecificOutput": {
    "hookEventName": "PreToolUse",
    "permissionDecision": "deny",
    "permissionDecisionReason": "User denied from phone"
  }
}

// AskUserQuestion 远程回答：需同时提供 updatedInput 和 answers
{
  "hookSpecificOutput": {
    "hookEventName": "PreToolUse",
    "permissionDecision": "allow",
    "updatedInput": {
      "questions": [...],
      "answers": {
        "问题文本": "用户选择的答案"
      }
    }
  }
}

// 无意见，让终端按默认行为处理
{}
```

**会话发现**: Bridge Server 每 3 秒扫描 `~/.claude/sessions/*.json`，自动发现运行中的 Claude Code 会话（通过 PID 存活检查）。

**对话同步**: 从 `~/.claude/projects/<hash>/<sessionId>.jsonl` 读取完整对话记录，包括用户消息、助手回复和 Token 用量数据。

## 环境变量

均为可选，有默认值：

| 变量 | 默认值 | 说明 |
|------|--------|------|
| `BRIDGE_PORT` | `3100` | 服务端口 |
| `BRIDGE_HOST` | `0.0.0.0` | 监听地址 |
| `BRIDGE_HOOK_SECRET` | 自动生成并持久化 | Hook 认证密钥。首次启动自动生成存入 `~/.claude-remote/bridge-state.json`，后续启动复用 |
| `BRIDGE_JWT_SECRET` | 自动生成并持久化 | JWT 签名密钥。首次启动自动生成存入 `~/.claude-remote/bridge-state.json`，后续启动复用。设置环境变量可覆盖 |
| `BRIDGE_APPROVAL_TIMEOUT_MS` | `300000` (5分钟) | 远程模式下权限审批超时时间（毫秒） |
| `BRIDGE_FCM_SERVICE_ACCOUNT` | 无 | Firebase 服务账号 JSON 路径，用于 FCM 推送。不设置则推送功能禁用 |
| `BRIDGE_STATE_FILE` | `~/.claude-remote/bridge-state.json` | 持久化状态文件路径 |
| `BRIDGE_OUTPUT_BUFFER_SIZE` | `500` | 每个会话缓存的最大输出事件数 |

> **说明**: Hook Secret 和 JWT Secret 均在首次启动时自动生成并持久化到 `~/.claude-remote/bridge-state.json`，重启后自动复用，无需手动配置。

## 项目结构

```
claude-remote/
├── bridge-server/                    # Node.js Bridge Server (TypeScript + ESM)
│   ├── src/
│   │   ├── index.ts                  # 入口：Express + WebSocket + 定时任务 + QR码生成
│   │   ├── hook-handler.ts           # Hook 路由：pre/post-tool-use, stop（hookSpecificOutput格式）
│   │   ├── ws-handler.ts             # WebSocket 协议：认证、消息路由、连接状态检测
│   │   ├── claude-manager.ts         # 会话管理：发现、创建、JSONL同步、Token统计
│   │   ├── session-store.ts          # 运行时状态：权限审批、订阅、自动规则、控制模式
│   │   ├── auth.ts                   # 配对码 + JWT 认证
│   │   ├── config.ts                 # 环境变量加载
│   │   ├── notification.ts           # FCM 推送（可选）
│   │   ├── types.ts                  # 全部 TypeScript 类型定义
│   │   └── persistence/
│   │       ├── file-store.ts         # 状态持久化（原子写入 JSON）
│   │       └── types.ts              # 持久化数据结构
│   ├── package.json
│   └── tsconfig.json
├── android-app/                      # Android 客户端 (Kotlin + Jetpack Compose)
│   └── app/src/main/java/com/clauderemote/
│       ├── MainActivity.kt           # 导航路由（Pair -> Dashboard -> Session -> Settings）
│       ├── ui/screen/
│       │   ├── PairScreen.kt         # 配对连接页（支持扫码 + 手动输入）
│       │   ├── DashboardScreen.kt    # 控制台：会话列表、模式切换、权限卡片
│       │   ├── SessionScreen.kt      # 会话详情：实时输出、聊天气泡、diff预览、指令输入
│       │   └── SettingsScreen.kt     # 设置：设备信息、推送状态、自动审批规则
│       ├── ui/theme/Theme.kt         # Material 3 浅色主题（iOS 风格）
│       ├── viewmodel/AppViewModel.kt # UI 状态管理 + WebSocket 消息处理
│       ├── data/
│       │   ├── WebSocketClient.kt    # OkHttp WebSocket 客户端（自动重连）
│       │   └── TokenStore.kt         # 加密本地存储（配对Token、服务器地址）
│       ├── model/Models.kt           # 数据模型（kotlinx-serialization）
│       └── notification/             # FCM 推送处理
├── release/
│   └── claude-remote.apk            # 预编译 APK，可直接安装到手机
└── README.md
```

## Hook 端点详情

Bridge Server 在 `/hooks/*` 路径提供以下端点，所有请求需携带 `secret` 查询参数或 `x-bridge-hook-secret` Header：

| 端点 | 触发时机 | 行为 |
|------|----------|------|
| `POST /hooks/pre-tool-use` | Claude Code 执行工具前 | 无手机连接时自动放行；安全工具（Read/Glob/Grep等）自动放行；检查自动审批规则；监控模式直接放行；远程模式挂起等待手机审批。返回 `hookSpecificOutput.permissionDecision` |
| `POST /hooks/post-tool-use` | Claude Code 执行工具后 | 转发工具调用信息到手机（含 Edit/Write 的 diff 数据）|
| `POST /hooks/stop` | Claude Code 会话停止 | 更新状态为 idle，发送 FCM 推送（如已配置）|

**自动放行的安全工具**: `Read`, `Glob`, `Grep`, `WebSearch`, `WebFetch`, `TaskList`, `TaskGet`, `TaskCreate`, `TaskUpdate`

## 自动审批规则

在 App 设置页可配置自动审批规则，规则在 `pre-tool-use` 阶段优先于控制模式判断：

- **工具名**: 指定工具（如 `Bash`、`Edit`）或 `*` 匹配所有
- **动作**: `allow`（允许）或 `deny`（拒绝）
- **路径匹配**（可选）: glob 模式匹配文件路径，如 `src/**/*.ts`

示例：自动允许所有 `Edit` 操作 -> 工具=Edit, 动作=允许, 路径=空

## Token 费用计算

基于 Claude Opus 4 定价：

| Token 类型 | 单价 |
|-----------|------|
| 输入 (Input) | $15 / M tokens |
| 输出 (Output) | $75 / M tokens |
| 缓存读取 (Cache Read) | $1.5 / M tokens |
| 缓存写入 (Cache Write) | $18.75 / M tokens |

费用数据来自 JSONL 对话文件中的 `message.usage` 字段。

## 故障排查

| 问题 | 排查方法 |
|------|----------|
| 手机连接不上 | 确认同一 WiFi；确认填的是 Mac IP 不是 localhost；`curl http://<mac-ip>:3100/health` 测试连通性 |
| 连接后看不到会话 | 会话发现依赖 `~/.claude/sessions/*.json`，确认 Claude Code 正在运行且版本支持该目录 |
| 看不到用户消息 | 对话同步依赖 JSONL 文件，每 3 秒同步一次，稍等片刻 |
| 终端权限提示消失 | 检查是否误开了远程控制模式（此模式下终端挂起等手机审批） |
| 手机审批后终端还要再次确认 | Hook 响应格式错误。确保返回的是 `hookSpecificOutput.permissionDecision: "allow"` 而非已废弃的顶层 `decision: "allow"`。更新到最新版 Bridge Server |
| Hooks 不生效 | 运行 `cat ~/.claude-remote/bridge-state.json \| python3 -c "import sys,json;print(json.load(sys.stdin)['hookSecret'])"` 确认 hookSecret；对比 `~/.claude/settings.json` 中的值是否一致 |
| 配对码不对 | 配对码一次性使用。已配对的设备重启服务器后会自动保持配对（JWT Secret 已持久化） |
| 远程模式审批超时 | 默认 5 分钟超时自动拒绝。可通过 `BRIDGE_APPROVAL_TIMEOUT_MS` 调整 |
| 发送指令无反应 | 检查 Bridge Server 终端是否有错误日志；确认会话状态不是 "stopped" |
| Bridge Server 启动后终端操作被拦截 | 手机未连接时所有请求自动放行。如果被拦截说明手机已连接且在远程模式，切换到监控模式或断开手机连接 |

## FCM 推送配置（可选）

如需 Claude Code 完成任务时向手机发推送通知：

1. 在 Firebase Console 创建项目，下载服务账号 JSON
2. 将 JSON 文件放到 Mac 上，启动时设置环境变量：
   ```bash
   export BRIDGE_FCM_SERVICE_ACCOUNT=/path/to/firebase-service-account.json
   ```
3. 在 Android 项目的 `android-app/app/` 目录下放置 `google-services.json`
4. 重新编译 APK：`cd android-app && ./gradlew assembleDebug`

不配置 FCM 时所有功能通过 WebSocket 实时推送正常工作，仅当 App 不在前台时无法收到系统推送通知。
