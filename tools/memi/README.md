# memi 调试 CLI

> 给桌面端 Agent 用的 Android 调试入口：通过 debug 包内的回环调试桥驱动真实服务层，
> 也支持 UI 驱动、只读 SQL 和场景断言。

## 能做什么

- **跑完整对话**：`chat send` 触发 Agent 的感知、召回、规划、工具、生成、校验、落库，拿到完整事件流。
- **隔离测试数据**：`test begin` 先备份真实数据，`test end` 原样恢复；测试期间不污染正常数据。
- **控制时间与模型**：`time set/advance` 调整虚拟时钟；`model mock` 按 Prompt label 返回脚本化结果。
- **读写服务层**：记忆、人格、成长、目标、意图、主动建议、回忆、计时器、动作卡、技能、审计。
- **脚本化工具**：`tools mode scripted` 下日历/计时器只记账，不写系统日历、不排真实闹钟。
- **驱动 UI**：截图、UI 树、按文本/描述点击、滑动、输入、等待与断言，走 adb + uiautomator。
- **查询与断言**：只读 SQL 查 SQLite；`scenario run` 把准备、操作、SQL/状态/UI 断言串起来。

## 何时使用

- 要复现或验收 Agent 的一轮完整对话、记忆召回/整理、人格成长、主动建议、工具/HITL，用服务层命令。
- 要确认界面文案、导航或动作卡真的出现在页面上，用 `ui` 命令配合截图。
- 要把「准备数据 → 操作 → SQL/状态/UI 断言」变成可重复检查，用 `scenario run`。
- 不建议用来替代单元测试；它验证的是 debug 包里的真实集成行为。

## 前置条件

- 已连接 Android 设备，`adb devices` 可见；
- 安装 **debug 包**（`FLAG_DEBUGGABLE`，`run-as` 可用）；
- Python 3.9+，只用标准库，无需安装依赖。

首次使用：

```bash
./gradlew :androidApp:installDebug
python tools/memi/memi.py doctor
```

Windows 可用 `tools\memi\memi.cmd` 代替 `python tools/memi/memi.py`。

## 快速开始

```bash
# 1. 检查设备、debug 包和调试桥
python tools/memi/memi.py doctor

# 2. 备份真实数据，进入测试模式并清空业务数据
python tools/memi/memi.py test begin --fresh

# 3. 跑一轮对话
python tools/memi/memi.py chat send "今天有点累" --json

# 4. 看状态、Prompt 和 SQL
python tools/memi/memi.py state
python tools/memi/memi.py traces --limit 1 --full
python tools/memi/memi.py sql query "select count(*) as n from chat_message"

# 5. 恢复真实数据
python tools/memi/memi.py test end
```

测试会话必须成对使用 `test begin` / `test end`；测试期间设备上看到的是测试数据。

## 命令速查

### 环境与测试

| 命令 | 作用 |
|---|---|
| `doctor` | 检查 adb、设备、debug 包、tar/run-as、调试桥 |
| `start` / `stop` / `status` | 启动、停止、查看 App 与桥状态 |
| `health` / `capabilities` | 当前健康信息 / 调试桥命令清单 |
| `test begin [--fresh] [--force]` | 快照真实数据并进入测试模式；`--fresh` 清空业务数据 |
| `test end` / `test status` | 恢复快照 / 查看当前测试会话 |
| `reset [--hard] [--no-restart]` | 软清空业务数据；`--hard` 慎用 |

### 对话与诊断

| 命令 | 作用 |
|---|---|
| `chat send "..." [--session ID] [--timeout 180]` | 发一条消息，默认跟随 Job 到完成 |
| `jobs list/get/cancel` | 查看或取消长任务 |
| `state` / `logs` / `traces` | 状态摘要 / 诊断日志 / LLM 调用现场 |
| `data dump --only ... [--out FILE]` | 导出业务数据 |
| `raw <command> --args JSON` | 直接调用调试桥命令，例如 `raw chat.cancel`、`raw chat.consolidate` |

### 记忆、人格与成长

| 命令 | 作用 |
|---|---|
| `memory list/seed/recall/update/delete/maintenance` | 记忆查询、写入、召回、修改、删除、整理 |
| `vectors status/rebuild` | 向量索引状态 / 补建 |
| `persona get/set` | 读取或修改人格、头像、心情、亲密度、成长阶段 |
| `growth evaluate` | 跑一次成长评估 |

### 目标、意图与主动

| 命令 | 作用 |
|---|---|
| `goals list/seed/complete/sanitize/set-status` | 目标账本、写入、完成、清理计时器脏数据、改状态 |
| `intentions list/seed/set-status` | 偏好/惯例画像 |
| `proactive scan/list/set-status` | 立即扫描、查看建议、改建议状态 |
| `recollections list/generate` | 回忆列表 / 生成一段回忆 |
| `audits list` | 最近审计 |

### 工具、HITL 与技能

| 命令 | 作用 |
|---|---|
| `tools mode real|scripted` | 切换真实/脚本工具执行器 |
| `tools mock-calendar --file FILE` | 配置脚本日历事件和写入结果 |
| `tools calls/state` | 查看脚本调用 / 当前脚本状态 |
| `cards list/confirm/cancel` | 查看、确认、取消动作卡 |
| `timers list/cancel-all` | 查看、取消全部计时器 |
| `skills list/set/route` | 技能目录、开关、路由 |

### 确定性

| 命令 | 作用 |
|---|---|
| `model mock --file FILE` | 按 Prompt label 返回脚本化模型结果 |
| `model requests` | 查看捕获的模型调用 |
| `time set --at ISO` | 设定固定时间 |
| `time advance --by 1h` | 推进虚拟时钟 |
| `time reset` | 恢复系统时间 |

### UI、SQL 与场景

| 命令 | 作用 |
|---|---|
| `ui screenshot/tree/activity/screen` | 截图、UI 树、当前 Activity、屏幕信息 |
| `ui tap/tap-text/tap-desc/swipe/scroll-to` | 点击、滑动、滚动到目标 |
| `ui wait/assert` | 等待或断言文本/描述/id |
| `ui text/key/back/home/launch` | 输入、按键、返回、桌面、启动 App |
| `sql tables/schema/query` | 只读查看表、列定义、执行 SELECT/WITH/EXPLAIN |
| `scenario run --file FILE` | 执行场景步骤与断言 |

## 典型流程

### 1. 脚本化对话

```bash
python tools/memi/memi.py test begin --fresh
python tools/memi/memi.py model mock --file mock.json
python tools/memi/memi.py time set --at 2026-12-05T10:00:00+08:00
python tools/memi/memi.py chat send "下午想喝点什么" --json
python tools/memi/memi.py traces --limit 1 --full
python tools/memi/memi.py test end
```

### 2. 写入记忆并确认召回

```bash
python tools/memi/memi.py memory seed --file memories.json
python tools/memi/memi.py memory recall "美式"
python tools/memi/memi.py sql query "select content from memory_item where status = 'ACTIVE'"
```

### 3. 假日历与 HITL 卡片

```bash
python tools/memi/memi.py tools mode scripted
python tools/memi/memi.py tools mock-calendar --file calendar.json
python tools/memi/memi.py chat send "帮我约明天下午3点的牙医" --json
python tools/memi/memi.py cards list
python tools/memi/memi.py cards confirm <messageId>
python tools/memi/memi.py tools calls
```

### 4. UI 导航与断言

```bash
python tools/memi/memi.py ui screenshot --output .memi/ui.png
python tools/memi/memi.py ui tap-desc "打开侧边栏"
python tools/memi/memi.py ui wait --text "记忆" --timeout 5
python tools/memi/memi.py ui tap-text "记忆"
python tools/memi/memi.py ui assert --text "她懂你"
```

### 5. 场景断言

```bash
python tools/memi/memi.py test begin --fresh
python tools/memi/memi.py scenario run --file tools/memi/scenarios/smoke.json --json
python tools/memi/memi.py scenario run --file tools/memi/scenarios/ui-nav.json --json
python tools/memi/memi.py test end
```

内置场景在 `tools/memi/scenarios/`：

- `smoke.json`：记忆写入、召回、SQL/state/vector 断言；
- `timer-hitl.json`：脚本计时器 + 卡片断言；
- `reminder-ambiguous.json`：歧义钟点（「一点」）只问、不排闹钟；
- `reminder-clarify.json`：澄清后只排一个「今天 13:00」，卡片时间同步；
- `reminder-truncated-clarify.json`：回答被截断成「今天下」也要排上 17:00 并出卡；
- `ui-nav.json`：侧边栏 → 记忆页 + UI 断言。

场景默认拒绝在真实数据上运行；只读场景可加 `--allow-real`。

## 限制与注意事项

- **仅 debug 包可用**：release 包无法 `run-as`，也连不上调试桥。
- **UI 文本输入**：`ui text` 走 `adb input text`，对中文和输入法 composition 不稳定；中文内容优先用 `chat send`。
- **UI 树读取**：每次 dump 约 1–2 秒；页面转场慢时加大 `ui wait --timeout`。
- **SQL 只读**：只允许 `SELECT/WITH/EXPLAIN`，写关键字和第二条语句会被拒绝；BLOB 以 `base64:` 返回。
- **快照与 API Key**：快照包含 API Key 密文，但 Android Keystore 密钥不随快照恢复；卸载/重装后需在设置页重新填写。
- **归档隐私**：`.memi/` 含聊天、记忆和图片归档，已加入 `.gitignore`，不要外传。
- **输出**：默认人类可读；加 `--json` 得到单个 `{ok,data,meta}` 或 `{ok,error,meta}`。

实现细节见 [调试 CLI 方案](../../docs/调试CLI方案.md)。
