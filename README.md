# FireTV Home

一个给 Fire TV 用的简洁主页：没有广告和亚马逊推荐，首页直接显示你 Emby 里的继续观看、下一集、为你推荐和最近添加，点一下就在你的 Emby 客户端里打开详情页。

## 功能

- **Emby 首页**：继续观看（带进度条）、接着看下一集、为你推荐（根据最近看过的片子找相似内容，每 6 小时更新一次）、最近添加。
- **只读、请求少**：本应用不播放视频，只读取片单，然后用深度链接交给你已经在用的 Emby 客户端（官方 Android TV 版或改版）。推荐结果有缓存，对共享服务器友好。
- **手机扫码登录**：电视上显示二维码，手机打开一个由电视提供的局域网页面填写服务器和账号，不用遥控器打字。
- **应用栏**：列出所有已安装应用，按住确认键或按 ≡ 可以固定到最前面。
- **接管 Home 键**。默认识别亚马逊主页窗口并切回。Android 10 及以上还可选择直接响应实体 Home 键，减少画面闪动。Input 由电视处理。
- **自动更新**：启动时检查 GitHub Releases，有新版本时在右上角提示，点一下下载并安装。
- **为低配电视棒优化**：图片按卡片尺寸解码、16 位色、内存缓存上限 20%，可关闭背景大图。

## 安装

稳定下载地址（永远指向最新版）：

```
https://github.com/Explorew/firetv-home/releases/latest/download/firetv-home.apk
```

方式任选其一：

- 电脑：`adb install -r firetv-home.apk`
- 电视上的 Downloader：输入上面的地址（或它的 AFTVnews 短码）
- 手机上用 LocalSend 发到电视

## 第一次设置

1. 打开 FireTV Home → 「手机扫码登录 Emby」，手机扫码填写服务器、用户名、密码。
2. 开启 Home 键接管（Fire OS 隐藏了无障碍设置，需要一次 ADB 授权）：

   ```
   adb connect <电视IP>:5555
   adb shell pm grant io.github.explorew.firetvhome android.permission.WRITE_SECURE_SETTINGS
   ```

   **Fire OS 14（Android 14，例如 2026 年的 TCL Fire TV 电视）还要再加一条**，否则系统的“受限设置”会把自己安装的应用的无障碍服务当场撤销：

   ```
   adb shell appops set io.github.explorew.firetvhome ACCESS_RESTRICTED_SETTINGS allow
   ```

   然后在 FireTV Home → 设置 → 「主页接管服务」按确认键开启，显示「● 运行中」即可。设置页会按你的电视显示需要运行的那一行命令。

   如需减少 Home 键切换时的闪动，在 FireTV Home 的「设置 → 主页接管」里开启「直接响应 Home 键」。此项默认关闭。开启后，无障碍服务会请求接收全局按键事件，只处理 Home，其他按键放行，不记录按键或读取画面。长按会尝试打开快捷设置，实际效果取决于电视固件。关闭此项即可恢复原有的窗口接管方式。

3. 自动更新需要允许安装未知应用：设置 → 我的 Fire TV → 开发者选项 → 安装未知应用 → 打开 FireTV Home。

需要临时用亚马逊主页时：设置 → 「暂时回到亚马逊主页」（5 分钟内不接管）。

### 出问题时

- 应用刚崩溃过的 2 分钟内，Home 键接管会自动暂停，不会卡在崩溃循环里。
- 设置 → 「查看诊断信息」里有最近事件和上次崩溃记录，拍照发给开发者即可。
- 彻底关闭接管：`adb shell settings put secure enabled_accessibility_services ""`，或直接卸载：`adb uninstall io.github.explorew.firetvhome`。

## 开发

**接手开发（人或 coding agent）请先读 [`AGENTS.md`](AGENTS.md)**，再按需读 [`docs/`](docs/)：项目说明、开发与发布流程、架构、Home 键接管、性能经验、决定记录、路线图和调研。

- Kotlin + Jetpack Compose for TV，minSdk 25（Fire OS 6+），无 Google Play 依赖。
- 每次推送到 `main`，GitHub Actions 会运行单元测试、打包签名版 APK 并发布 Release（`v<构建号>`）。
- 签名密钥以加密形式保存在 `signing/release.p12.enc`，解密口令在仓库的 Actions Secret `SIGNING_PASSPHRASE` 里。没有这个口令的构建不会被发布。

```
app/src/main/java/io/github/explorew/firetvhome/
├── core/       纯逻辑（有单元测试）：地址规范化、推荐合并、主页窗口识别…
├── data/       偏好设置、应用列表、网络、诊断日志
├── emby/       Emby API 客户端与深度链接
├── redirect/   Home 键接管服务
├── setup/      扫码登录的局域网页面与二维码
├── update/     自更新
└── ui/         Compose for TV 界面
```
