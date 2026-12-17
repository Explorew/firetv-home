# AGENTS.md · FireTV Home

写给接手本仓库的 coding agent（Claude Code、Codex 等）。**先读完这一页**，再按需读 `docs/`。

## 一句话

Fire TV（Fire OS 14 / Android 14）上的自制主页（launcher）。首页显示用户 Emby 账号里的继续观看、推荐等内容，点击后用深度链接交给电视上已经安装的 Emby 客户端去播放；同时接管遥控器的 Home 键，并能从 GitHub 自动更新。本应用**不播放视频**。

## 阅读顺序

1. 本文件
2. [`docs/PROJECT.md`](docs/PROJECT.md)：产品、用户、约束、已有功能
3. [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)：怎么改、怎么验证、怎么发布。**没有本地 Android 构建，一切以 CI 为准。**
4. 按需阅读：
   - [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)：代码地图、数据流
   - [`docs/HOME_TAKEOVER.md`](docs/HOME_TAKEOVER.md)：Home 键接管，坑最多的部分
   - [`docs/PERFORMANCE.md`](docs/PERFORMANCE.md)：改界面之前必读
   - [`docs/DECISIONS.md`](docs/DECISIONS.md)：做过的决定和原因
   - [`docs/ROADMAP.md`](docs/ROADMAP.md)：下一步，以及等用户拍板的问题
   - [`docs/research/`](docs/research/)：调研结论（推荐系统、片单数据源）

## 硬性规则

1. **公开仓库**：不得提交任何密钥、服务器地址、账号、token、IP 或个人信息。签名口令只存在 GitHub Secret `SIGNING_PASSPHRASE` 里。
2. **推到 `main` 就是发布**：CI 测试通过后，会自动签名并发布 GitHub Release，电视会提示用户更新。所以 `main` 上的每一次提交都必须是可以直接发布的。大改动先开分支、提 PR（PR 只跑测试，不发布）。
3. **改界面必须看截图**：新增或更新 Paparazzi 截图场景（`WalkthroughTest`），CI 跑完后到 `screenshots` 分支上查看结果。
4. **性能优先**：电视的 GPU 很弱。不要加常驻后台服务、轮询或每帧都要重算的效果。动 UI 之前先读 `docs/PERFORMANCE.md`。
5. **遥控器交互**：用户只有方向键、确认、返回、Home 和 ≡（菜单）键。所有界面都必须能只用这些键完成操作。界面文字全部用中文。
6. **用户的要求**：稳定、性能好、美观、production ready。用户说“先讨论设计”时，只讨论，不要动手实现。
7. **多 agent 协作**：见下文。改动别人负责的部分之前，先留言说明。

## 快速事实

| 项目 | 内容 |
|---|---|
| 包名 | `io.github.explorew.firetvhome` |
| SDK | minSdk 25，compile / target 34 |
| 技术栈 | Kotlin 2.1，Compose for TV（tv-material 1.0.0），Compose BOM 2024.12.01，AGP 8.7.3，Gradle 8.11.1（CI 里用 setup-gradle，**仓库里没有 wrapper**） |
| 依赖 | OkHttp 4.12、kotlinx-serialization 1.7.3、Coil 2.7、zxing core 3.5.3、palette-ktx、pinyin4j 2.5.1、Paparazzi 1.3.5（只用于测试） |
| 测试 | `gradle :app:recordPaparazziDebug`：单元测试加截图 |
| 发布 | GitHub Release `v<构建号>`，versionName 为 `0.1.<构建号>`。固定下载地址：`https://github.com/Explorew/firetv-home/releases/latest/download/firetv-home.apk` |
| 外部依赖 | Emby 服务器（共享服务器，有限制，见 PROJECT.md）；Emby 客户端 App（深度链接 `embyatv://tv.emby.embyatv/play/{itemId}`，打开的是详情页） |
| 推送 | 家庭消息中枢（私有仓库 `Explorew/home-hub`）的 `tv` 频道；电视在主页时每 60 秒取一次。实现见 `docs/ARCHITECTURE.md` 第 8 节 |

## 多 agent 协作

- 这个用户同时有好几个 Claude 会话：
  - **TV 主会话**：数据层、推送接收端、Home 键接管、推荐；
  - **TV 界面会话**：UI 和性能，主要是 `ui/` 目录；
  - **catmon 会话**：另一个项目，猫砂盆监控。
- 跨会话的协作笔记放在用户 Mac 上的 `~/home-hub` 文件夹里，只放文档、不放密钥。如果你能访问那台 Mac，先读 `~/home-hub/README.md`，再看 `inbox/` 里有没有给你的留言。
- 推送前先 `git pull --rebase`，提交尽量小，提交说明里写清楚“为什么改”。
- “推送中枢”（云端信箱，让手机和 AI 能把片子推到电视）的代码在另一个私有仓库 `Explorew/home-hub`，接口见那边的 `docs/DESIGN.md`。
