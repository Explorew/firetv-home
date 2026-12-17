# 开发、验证与发布

## 1. 最重要的一点：构建只在 CI 里跑

到目前为止，所有开发都在云端沙箱里完成：沙箱连不上 Google Maven，也就没法在本地编译 Android 工程。流程是这样的：

```
改代码 → 推送 → GitHub Actions 运行：单元测试 + Paparazzi 截图 → 签名构建 → 发布 Release
                                       ↓
                        截图强推到 screenshots 分支 → 拉下来查看
```

如果你的环境能联网、装了 JDK 17 和 Gradle 8.11.1，也可以在本地运行 `gradle :app:recordPaparazziDebug`。

## 2. CI（`.github/workflows/build.yml`）

1. 用 Secret `SIGNING_PASSPHRASE` 解密 `signing/release.p12.enc`（openssl aes-256-cbc，pbkdf2，250000 次迭代）。如果没有这个 Secret，就不签名，也不发布。
2. 运行 `gradle :app:recordPaparazziDebug`：执行所有单元测试，并渲染截图。
3. 把截图和 `app/build/phone-preview/*.html` 强推到截图分支：`main` 推到 `screenshots`，`ui/**` 分支推到 `screenshots-ui`。
4. 运行 `gradle :app:assembleRelease -PversionCode=<run_number> -PversionName=0.1.<run_number>`。
5. 只在 `main` 上、并且已签名时：执行 `gh release create v<run_number> firetv-home.apk --latest`。
6. 每次推送构建结束，都把结果写进一个分支的 `STATUS` 文件：`main` 写 `ci-log`，`ui/**` 写 `ci-log-ui`（内容是 `success 或 failure、提交、分支、run number`）。失败时还会附上 Gradle 输出的结尾、`e:` 开头的编译错误和测试结果（含签名口令的行会先去掉）。沙箱里读不到 Actions 日志，看这两个分支就知道构建是否通过、错在哪。

**Pull request**（例如 `push-receiver` → `main`）也会跑完整的测试、截图和 release 构建，但不发布。同一个仓库里开的 PR，截图会强推到 `screenshots-pr` 分支：Actions 的 artifact 要从 Azure Blob 下载，沙箱访问不了，所以改用分支。用 REST 开 PR：`gh api repos/Explorew/firetv-home/pulls -f title=… -f head=<分支> -f base=main`（沙箱里 `gh pr create` 走 GraphQL，会被拒）；合并用 `gh api -X PUT repos/Explorew/firetv-home/pulls/<n>/merge -f merge_method=squash`。

推到 `ui/**` 分支会跑完整的测试、截图和 release 构建，但不发布。大的界面改动先推到这样的分支，确认截图没问题，再快进合到 `main`。分支构建也会占用 run number，所以 `main` 上的版本号会跳号，但只增不减。

Maven Central 在 CI 里曾经返回过 429（被限流），所以 `settings.gradle.kts` 里优先使用 Google 的镜像 `maven-central.storage-download.googleapis.com/maven2/`。

## 3. 查看截图

```sh
git fetch origin screenshots && git worktree add /tmp/shots origin/screenshots   # 或者单独克隆这个分支
```

截图文件名形如 `io.github.explorew.firetvhome.ui_WalkthroughTest_<测试名>_<场景名>.png`。分辨率按 Fire TV 1080p 设置（960×540 dp，2 倍密度）。手机端页面（扫码登录、手机输入搜索）会以 HTML 文件的形式放在同一个分支里，可以用无界面 Chrome 渲染成图片查看：

```sh
google-chrome --headless=new --no-sandbox --window-size=390,760 --force-device-scale-factor=2 --screenshot=out.png phone_login.html
```

## 4. 截图测试（`app/src/test/.../ui/WalkthroughTest.kt`）

- 每个界面状态对应一个 `@Test`，调用 `snap(name, focus = ..., scroll = ...)`。
- Paparazzi 里无法真正移动焦点，所以界面代码通过几个 CompositionLocal 来配合预览，定义在 `ui/Preview.kt`：
  - `LocalPreviewImages`：用本地图片代替网络图片；
  - `LocalPreviewFocus`：指定哪张卡片显示成“有焦点”，通过 `previewKey` 匹配，例如 `item:<id>`、`setting:takeover`、`key:S`；
  - `LocalPreviewScroll`：指定列表的初始滚动位置；
  - `LocalPreviewMenu`：直接画出长按菜单。
- 新增可以获得焦点的组件时，记得给它一个 `previewKey`，并在组件内部读取 `LocalPreviewFocus`。
- 测试用的示例数据和图片：
  - 图片在 `app/src/test/resources/art/`，全部是原创图，没有真实片名或品牌，由 `tools/make_art.py` 生成（需要 pycairo 和 Noto CJK 字体）；
  - 示例数据是 lazy 加载的：如果在 companion 的 init 里解码图片，会在 Paparazzi 加载之前触发 `UnsatisfiedLinkError`；
  - 收藏用的 id 以 `fav-` 开头，“待看”行里片库条目的 id 以 `q-` 开头，`art()` 会去掉这两个前缀来复用同一张图；推送占位卡的 id 以 `queue:` 开头，没有图。
- 测试里的 `FakeActions`、`NoSettings`、`NoSearch` 实现了界面需要的全部接口。界面接口新增方法时，要同步更新它们。

## 5. 单元测试

`core/` 下的纯逻辑都有测试：
- `ServerUrlTest`；
- `CoreLogicTest`：FormCodec、HomeWindowMatcher、ReleaseVersion、Recommender；
- `SearchTest`：Initials、SearchMatcher；
- `RowEditsTest`；
- `PushQueueTest`：推送队列的增删、去重、上限、链接白名单、过期，以及连接码解析（`HubConfig.parse`）。

改动这些逻辑时，一定要补充测试。

## 6. 签名

- `signing/release.p12.enc` 是加密后的 PKCS12 密钥库，别名 `firetvhome`。证书 SHA-256 的开头是 `7B:84:EB:EF`。
- 解密口令只存在两个地方：GitHub Secret 和用户的密码管理器。**任何地方都不要写出这个口令。**
- 安卓要求更新包的签名必须和已安装的一致。所以如果密钥丢了，用户只能卸载重装，接管需要的 adb 授权也要重新做一遍。

## 7. 工具（`tools/`）

| 脚本 | 用途 |
|---|---|
| `make_art.py OUT_DIR` | 生成截图测试用的原创海报、横幅和大图（需要 pycairo） |
| `make_icons.py OUT_DIR` | 生成应用图标和 TV 横幅（需要 Pillow） |
| `inspect_apk.py firetv-home.apk` | 检查发布出来的 APK：版本、权限、组件、签名证书（需要 androguard） |

下载最新 APK：`gh release download -R Explorew/firetv-home --pattern firetv-home.apk`。

## 8. 常见的坑

- Paparazzi 的设备配置里应该写 `Keyboard.NOKEY`，不存在 `Keyboard.NOKEYS`。
- 不能在 `remember {}` 里读取 `LocalXxx.current`，会报 “@Composable invocations…”。要先在外面读出来，存成一个 val。
- 用到 `BringIntoViewSpec`、`LocalBringIntoViewSpec` 时，需要加 `@OptIn(ExperimentalFoundationApi::class)`。
- compileSdk 固定为 34：Paparazzi 1.3.5 不支持 35。
- R8 开启了压缩和资源裁剪。新增依赖如果会用到反射或序列化，要在 `app/proguard-rules.pro` 里加 keep 规则（参考 pinyin4j 的写法）。
- 遥控器长按确认键：抬起那一下会落到菜单的第一项上。`ActionMenu` 用一个 armed 标记吞掉这次抬起；`dpadClickable` 也会忽略没有对应按下的抬起。两道都别删。
- 所有能获得焦点的卡片都用 `TvCard`，它自己画焦点效果、自己处理确认键。不要再叠加 tv-material 自带的缩放或边框。

## 9. 发布前检查清单

- [ ] CI 全绿，单元测试和截图都通过
- [ ] 改过的界面都看过截图，长按菜单、设置、搜索这些场景没有被意外改坏
- [ ] 没有新增常驻后台任务，也没有新增每帧都要重算的效果
- [ ] 没有提交任何密钥、地址或个人信息
- [ ] 提交说明写清楚了改了什么、为什么；必要时更新 `docs/`
