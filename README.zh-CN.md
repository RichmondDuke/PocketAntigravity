# PocketAntigravity

[English](README.md) | **简体中文**

基于 Antigravity 官方远程控制协议构建的纯原生 Android 客户端（Unofficial Native Android Client for Antigravity，基于 Jetpack Compose）。

无需在移动端内嵌 WebView，也无需在桌面端额外部署常驻插件或第三方代理服务；直接接入本机 Google 账号鉴权与官方 Remote Control 协议栈（Boq HTTP/2 RPC + Connect-RPC 二进制 Protobuf + WebRTC `mesh-dc` DataChannel），在 Android 手机端完成远程对话、实时步骤追踪、代码变更审查、产物预览下载与命令审批。

---

## 目录

- [核心特性](#核心特性)
- [仓库结构](#仓库结构)
- [协议与架构概览](#协议与架构概览)
- [开发环境与本地构建](#开发环境与本地构建)
- [仓库忽略规则说明](#仓库忽略规则说明)
- [版权信息](#版权信息)
- [开源协议（License）](#开源协议license)
- [免责声明](#免责声明)

---

## 核心特性

- **原生 Google 账号鉴权与多账号切换**
  - 通过 Android `AccountManager` / Google Play Services 读取并调用设备已登录的 Google 账号；当受调试签名或授权策略限制时，自动携带选中账号作为 `login_hint` 拉起 Chrome Custom Tabs 完成 OAuth 2.0 + PKCE 回环授权并自动刷新 `refresh_token`。
  - 支持导入外部 Bearer Token / Refresh JSON / 1P Cookie（`SAPISIDHASH`），支持多账号存储及按配对链接或主机绑定邮箱自动切换。
- **官方链接解析与 P2P / 中继双通道传输**
  - 自动发现同账号在线桌面实例（`ListInstances`），支持直接输入或扫码导入官方链接（`https://antigravity.google.com/r/<instanceId>`、`accounts.google.com/AccountChooser` 重定向链接及裸实例 UUID）。
  - 优先协商 WebRTC P2P DataChannel（`"mesh-dc"`，ECDSA P-256 DTLS 指纹通道绑定认证、分片重组及 `x-cancel-request` 取消）；受 NAT/防火墙阻断或关闭 P2P 优先选项时无缝切换或直走 HTTP/2 Boq `ProxyCommand` / `StreamProxyCommand` 中继。
- **纯原生 Compose 对话工作区与调度控制**
  - **富文本与流程折叠**：原生渲染 Markdown（表格、代码块复制/自动换行、提示块、数学公式、本地文件链接点击预览）；默认将思考过程、执行步骤与任务阶段卡片折叠归并展示（可在设置中切换默认展开）。
  - **交互与调度**：支持消息队列模式（排队 `QUEUE` / 引导 `STEER`）、离线 Outbox 持久化和断网对账重发、`@` 工作区文件搜索、`/` 实时斜杠指令、本地图片自动压缩与文本/文件附件上传。
  - **右侧工具抽屉与配额统计**：集中收纳代码变更（Diff 查看、Git 暂存/取消暂存/还原与 Commit/Push）、产物列表预览与下载至系统目录（`Download/PocketAntigravity`）、按共享配额池汇总展示 Gemini 与 Claude/Codex 的 5 小时与周额度进度及重置倒计时、脱敏连接诊断日志导出。
  - **模型分组与 Orchestrator 配置**：按模型家族与思考程度分级选择，支持设置执行器模型、Agent/只读模式、自主连续执行、AI Credits 切换及期望回复语言。
- **后台保活、通知栏快捷审批与双语设置**
  - 前台保活服务（`AgyKeepAliveService`）持有 `PARTIAL_WAKE_LOCK` 与 `WifiLock`，结合 `ConnectivityManager.NetworkCallback` 与切回前台生命周期回调实现断线自愈刷新；高/标准/低风险操作分级提示并支持通知栏直接放行或拒绝。
  - 首页聚合跨会话待审批卡片与批量放行，内置「跟随系统 / 简体中文 / English」实时无重启切换及连接、保活、通知、快捷词条与草稿清理设置。

---

## 仓库结构

```text
PocketAntigravity/
├── .gitignore                        # Git 忽略规则（仅追踪源码、README.md 与 README.zh-CN.md）
├── LICENSE                           # MIT License 开源许可证
├── README.md                         # 英文说明文档（默认）
├── README.zh-CN.md                   # 简体中文说明文档
└── android-app/                      # 核心工程：纯原生 Android 客户端 (Jetpack Compose)
    ├── build.gradle / settings.gradle / gradle.properties
    ├── gradlew / gradlew.bat / gradle/wrapper/
    └── app/
        ├── build.gradle              # compileSdk 33 / minSdk 26 / targetSdk 33（applicationId 暂保留 com.agyclient.app）
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml
            │   ├── res/              # 启动图标、网络配置与多语言资源
            │   └── java/com/agyclient/app/   # 为保持覆盖安装兼容，包名暂维持 com.agyclient.app
            │       ├── auth/         # 本机 GMS 与 OAuth PKCE 多账号鉴权
            │       ├── crypto/       # ECDSA P-256 Mesh 通道绑定签名
            │       ├── data/         # 数据模型、主机/快捷词条与 Outbox 持久化
            │       ├── diag/         # 诊断日志脱敏采集与产物下载导出
            │       ├── i18n/         # 中英双语实时切换与系统设置契约
            │       ├── proto/        # Connect-RPC Wire 编解码与 Antigravity 协议解析
            │       ├── protocol/     # 断连恢复、实例轮转匹配与操作风险分级
            │       ├── remote/       # Boq HTTP/2、DirectCloud 与 WebRTC Mesh 客户端
            │       ├── service/      # 前台保活服务与通知栏快捷审批响应
            │       └── ui/           # HomeScreen / WorkspaceScreen / SettingsScreen / ViewModel
            └── test/                 # JUnit 4 本地单元测试（协议编解码、鉴权、双语等）
```

---

## 协议与架构概览

1. **认证与发现层**：读取设备 Google 账号或完成系统浏览器 PKCE 授权获取访问令牌，调用 `ListInstances` 拉取当前在线桌面实例，或解析分享链接提取 `instanceUuid` 与预设账号提示。
2. **双通道传输层**：`AntigravityRpcClient` 封装统一 RPC 调用入口，在后台建立 `MeshWebRtcClient` P2P 数据通道；遇到网络切换、休眠断开或用户禁用 P2P 时，自动切回 `BoqApiClient` / `DirectCloudClient` HTTP/2 中继通道。
3. **协议与状态投影层**：`WireCodec` 与 `AntigravityProto` 直接编解码流式状态与文件/终端/Diff 数据；`TimelineProjector` 将离散执行步骤、吸收的思考内容与审批门控投影为 Jetpack Compose 时间线。

---

## 开发环境与本地构建

### 环境要求

- **JDK**：Java 11 或更高版本
- **Android SDK**：`compileSdk 33`、`minSdk 26`、`targetSdk 33`（Gradle Wrapper 使用 `7.6.4`，AGP `7.4.2`，Kotlin `1.8.22`）
- **开发工具**：Android Studio 或命令行 `gradlew`
- **注**：仓库不包含机器相关的 `local.properties`；使用命令行构建前请在 `android-app/local.properties` 配置 `sdk.dir=<你的 Android SDK 路径>`（或设置环境变量 `ANDROID_HOME`）。

### 可选配置：OAuth 2.0 客户端凭证（`local.properties` / 环境变量）

出于开源仓库安全合规要求，本项目不在源码中硬编码 Google OAuth 客户端参数。在 `android-app/local.properties`（或系统环境变量 / Gradle 属性 `-P`）中添加以下可选字段：

```properties
sdk.dir=<你的 Android SDK 路径>
AGY_OAUTH_CLIENT_ID=<你的_OAuth_Client_ID>
AGY_OAUTH_CLIENT_SECRET=<你的_OAuth_Client_Secret>
```

**不配置这两项时的功能影响边界**：

- **可正常使用**：
  - 粘贴官方分享链接（`/r/<instanceId>`、`AccountChooser` 跳转链接、裸 UUID）与二维码扫描识别、主机保存。
  - 通过应用右上角「导入令牌（钥匙图标）」手动导入 `ya29...` OAuth Bearer Token 或 `SAPISID=...` Google Cookie 后，所有桌面发现、WebRTC / HTTP/2 通信、对话与审批功能均可正常使用。
  - 本机 Google Play Services（GMS `GoogleAuthUtil`）直接取票逻辑本身不依赖上述参数，仅校验构建 APK 的包名与签名证书 SHA-1。
- **会受影响（需配置后才可用）**：
  - 浏览器一键 OAuth PKCE 登录（Chrome Custom Tabs）。
  - 基于 `refresh_token` 的后台自动无感续期（未配置时访问令牌过期需重新手动导入或触发登录）。
  - 当测试版签名未在 GCP 白名单放行导致 GMS 回退至浏览器 OAuth 时，会提示先配置上述参数或改用手动导入 Token/Cookie。

### 构建、测试与 Lint

**Windows (PowerShell)**：

```powershell
$env:JAVA_HOME = "<你的 JDK 路径>"
$env:ANDROID_HOME = "<你的 Android SDK 路径>"
cd android-app
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --no-daemon
```

**macOS / Linux**：

```bash
export JAVA_HOME="<你的 JDK 路径>"
export ANDROID_HOME="<你的 Android SDK 路径>"
cd android-app
./gradlew testDebugUnitTest assembleDebug lintDebug --no-daemon
```

构建完成后，Debug APK 默认生成于 `android-app/app/build/outputs/apk/debug/app-debug.apk`（该路径已被 `.gitignore` 排除，不会提交至 Git 仓库）。

---

## 仓库忽略规则说明

根目录 [`.gitignore`](.gitignore) 按照以下原则配置，确保上传至 GitHub 的仅包含源码与工程必要脚本：

- **文档仅保留根目录中英文 README**：全局忽略 `*.md`、`*.txt`、`*.pdf`、`*.doc`、`*.docx`、`docs/` 等一切其他文档文件，仅通过 `!/README.md` 与 `!/README.zh-CN.md` 保留双语说明文档。
- **排除所有编译中间产物与最终产物**：忽略 `.gradle/`、`**/build/`、`*.apk`、`*.aab`、`*.dex`、`*.class`、`*.so`、`*.aar`、`*.jar`（仅保留运行 Gradle Wrapper 所需的 `android-app/gradle/wrapper/gradle-wrapper.jar`）及包管理缓存目录。
- **排除本机配置、密钥与运行日志**：忽略 `local.properties`、`*.jks`、`*.keystore`、`google-services.json`、`.env*`、`*.log`、`hs_err_pid*`、`replay_pid*`、`.idea/`、`*.iml` 与 `.vscode/`。

---

## 版权信息

Copyright (c) 2026 RichmondDuke (`https://github.com/RichmondDuke/PocketAntigravity`). All rights reserved.

本项目原创源代码及资源归上述版权所有者保留所有权利，并依据仓库根目录 [LICENSE](LICENSE)（MIT License）向公众授权使用。仓库中包含或引用的第三方开源库（如 OkHttp、AndroidX Jetpack Compose、WebRTC Android SDK、ZXing、Google Play Services Auth 等）分别遵循其各自原始开源许可证。

---

## 开源协议（License）

本项目以 **MIT License** 开源发布，详见 [LICENSE](LICENSE)：

```text
MIT License

Copyright (c) 2026 RichmondDuke

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 免责声明

1. **非官方性质声明**：`PocketAntigravity` 为独立第三方开源客户端实现（原工程标识 `AgyClient`，底层包名 `com.agyclient.app`），与 Google LLC 或 Antigravity 官方团队之间不存在任何隶属、授权、认可、赞助或合作关系。文中提及的 `Google`、`Android`、`Google Play`、`Antigravity` 及相关名称与标识均归其各自商标权利人所有。
2. **协议兼容性与“现状”提供**：本软件依据用户本地自行测试与观察到的协议行为编写，严格按“现状（AS IS）”提供，不保证对官方服务端或桌面端未来更新的长期兼容，亦不作任何明示或暗示的适销性、特定用途适用性或无故障保证。
3. **凭证安全与远程控制风险**：本客户端仅在用户设备本地保存其自主授权或导入的访问凭证，不会向第三方服务器回传账号数据；鉴于客户端具备向远端桌面转发命令、读写文件及触发 Git 操作的审批与交互能力，请务必妥善保管设备解锁安全并仔细审阅每一项终端/权限确认请求，因使用或误操作造成的任何数据损毁、代码变更、配额消耗或服务异常均由使用者自行承担全部责任。
4. **合法合规使用**：本项目仅限用户在拥有合法使用权与明确控制授权的自有账号及桌面主机之间开展个人开发协同与技术交流；使用者应自行确保其使用方式符合目标平台服务条款及所在地法律法规，严禁将本软件用于任何未经授权的访问、入侵、数据窃取或破坏性活动。
