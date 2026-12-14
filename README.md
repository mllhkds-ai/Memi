# Memi（米米）

Memi 是一个住在 Android 手机里的陪伴型 Agent。她不是通用助手：有人格、有长期记忆，会记住你说过的小事，也能替你盯着时间。

> 当前版本：0.3.2（versionCode 6）  
> Android：minSdk 26 / targetSdk 37  
> 技术栈：Kotlin Multiplatform + Jetpack Compose  
> 许可：Apache License 2.0

## 下载

最新 Release APK：[github.com/mllhkds-ai/Memi/releases](https://github.com/mllhkds-ai/Memi/releases)

## 能做什么

- **像朋友一样聊天**：人格、语气、关系阶段和心情都会影响回复，不是客服腔。
- **真的记得**：分层记忆 + 向量召回 + 会话巩固，记得偏好、承诺和最近发生的事。
- **替你记时间**：支持「10 分钟后」「明天早上 7 点」「下午三点」；时间说不清时先问，不猜。
- **主动想起你**：承诺到期、日程临近、很久没聊，会主动递一句话。
- **照顾你的生活**：把通知收成摘要、留意屏幕时间；打开系统健康连接后，还能看到步数、运动、心率和睡眠，手表/手环同步的数据也会汇总过来。
- **想叫什么叫什么**：助手昵称贯穿对话、生活页、通知和提示词，不会在某个角落退回默认名字。
- **桌面上也有陪伴**：响应式小组件支持 2×1、2×2 等尺寸，显示提醒倒计时、今日步数、昨晚睡眠和消息通知数；点不同区域可直达对话、事件箱或生活页。
- **隐私优先**：聊天、记忆、图片默认只留在本机；API Key 用 Android Keystore 加密。

## 技术栈

| 层 | 选型 |
|---|---|
| 共享业务 / Agent | Kotlin Multiplatform |
| Android UI | Jetpack Compose + MVI |
| 异步 | Kotlin Coroutines / Flow |
| 本地存储 | SQLDelight + sqlite-vec |
| 依赖注入 | Koin |
| 网络 | Ktor Client |
| 序列化 / 时间 | kotlinx.serialization / kotlinx-datetime |
| 模型 | DeepSeek / OpenAI 兼容接口 |

## 工程结构

```text
androidApp/          Android 壳：Activity、DI、通知/闹钟、权限
shared/
  domain/            领域模型、Repository 接口、Agent 契约
  platform/          Keystore、通知、时间等平台能力边界
  data/              SQLDelight 持久化与 Repository 实现
  network/           模型 API 客户端
  agent/             Agent Loop、记忆、人格、感知、规划、路由、提醒、卡片
features/
  chat/              对话页、动作卡、卡片浮窗与事件箱
  memory/            记忆管理
  persona/           人格与成长
  settings/          设置、模型配置、审计
  onboarding/        首次启动
  backup/            本地备份与恢复
  core-ui/           主题、通用组件
  debug/             调试页
  debugbridge/       仅 debug 包可用的回环调试桥
tools/memi/          桌面端 Python 调试 CLI
tools/persona-loop/  人设调优：真机取样 → 盲审 → 出分
```

## 构建

前置：

- JDK 17+
- Android SDK（本项目使用 compileSdk 37.1）
- 一台 Android 8.0+ 设备或模拟器

```bash
# local.properties（不要提交）
sdk.dir=/path/to/Android/Sdk

# 安装 debug 包
./gradlew :androidApp:installDebug
```

打开 App 后，在设置里填入模型 API Key（默认使用 DeepSeek 的 OpenAI 兼容接口）。

Release 构建需要 `keystore.properties`（签名信息不入库）：

```bash
./gradlew :androidApp:assembleRelease
```

一键打包并生成带版本号的 APK 与校验文件：

```powershell
# Windows
./scripts/package-release.ps1
```

```bash
# macOS / Linux
./scripts/package-release.sh
```

产物在 `dist/`：`Memi-v0.3.2.apk` 和对应的 `.sha256`。`dist/` 不进版本库，APK 作为 GitHub Release 附件发布。

## 分支与发布

本地有两条分支，内容一致，差的是历史：

| 分支 | 角色 | 提交 |
|---|---|---|
| `dev` | 日常开发，所有细碎提交都在这 | 全部 |
| `main` | 只对外发布，一次发版一条提交；与 `origin/main` 同步 | 每次发布 +1 |

`main` 是当初压缩出来的快照，和 `dev` 没有共同祖先，所以不能直接合并或推送。
发版时用脚本把 `dev` 的当前内容做成 `main` 上的一条提交再推：

```powershell
./scripts/sync-main.ps1              # 读 versionName 生成提交信息并推送
./scripts/sync-main.ps1 -DryRun      # 只看会发布什么
./scripts/sync-main.ps1 -NoPush      # 只提交，不推
```

脚本会在工作区不干净、分支缺失时拒绝执行；`main` 和 `dev` 内容相同时什么都不做。

## 测试

```bash
./gradlew :shared:domain:jvmTest :shared:agent:jvmTest :features:debugbridge:testDebugUnitTest
```

实机调试 CLI 只对 debug 包可用：

```bash
python tools/memi/memi.py doctor
python tools/memi/memi.py test begin --fresh
python tools/memi/memi.py scenario run --file tools/memi/scenarios/reminder-clarify.json
python tools/memi/memi.py test end
```

更多命令见 [tools/memi/README.md](tools/memi/README.md)。

## 数据与隐私

- 聊天、记忆、人格、提醒和图片默认只存在本机；卸载或清除数据会一起删除。
- 通知只留 7 天、只统计消息通知；验证码不保存内容。运动与健康只从系统健康连接读取汇总，不保存原始记录、不上传、不进备份。
- API Key 保存在 Android Keystore 加密的偏好里，不写日志、不入库。
- 诊断包不包含 API Key、Authorization 或图片本体。
- `.log/`、`.memi/`、`local.properties`、`keystore*` 已在 `.gitignore`。
- 对话会发送到你配置的模型服务（默认 `api.deepseek.com`）；请避免在聊天里输入密码等敏感信息。

## 状态

这是一个仍在快速迭代的个人项目，数据库表、Prompt 和接口都可能变化。欢迎提 Issue，但请先确认内容不含隐私数据。

## 许可

本项目使用 [Apache License 2.0](LICENSE) 开源。

Copyright 2026 Memi contributors

除非适用法律要求或书面同意，软件按“现状”提供，不附带任何明示或暗示的担保。
