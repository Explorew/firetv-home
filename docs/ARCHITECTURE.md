# 架构与代码地图

根包：`app/src/main/java/io/github/explorew/firetvhome/`

```
├── App.kt              Application：Coil ImageLoader（统一加 Emby token 请求头，rgb565，内存缓存上限 20%）、崩溃处理器
├── MainActivity.kt     singleTask；同时注册为 LAUNCHER、LEANBACK_LAUNCHER、HOME；onResume 时恢复 Home 键接管、撤掉过渡遮罩
├── HomeViewModel.kt    首页状态：内容行、应用、更新、收藏/看过/不感兴趣（乐观更新，失败回滚）
├── SearchViewModel.kt  搜索状态：本地索引匹配 → 380ms 防抖后补充服务器搜索和演员搜索
├── RowEdits.kt         纯函数：收藏、看过、不感兴趣之后各行怎么变
├── core/               纯逻辑，全部有单元测试
│   ├── ServerUrl       服务器地址规范化和校验
│   ├── FormCodec       局域网页面的表单解析和 HTML 转义
│   ├── HomeWindowMatcher  判断一个窗口是不是“亚马逊主页”（排除设置、搜索、弹窗等）
│   ├── ReleaseVersion  从 Release 标签 v<N> 解析出版本号
│   ├── Recommender     多组推荐结果轮流穿插
│   ├── PushQueue       “待看”队列的纯规则：QueueEntry、增删、去重、上限 60 条、链接白名单、30 天过期、提示文字
│   ├── Initials        拼音首字母（多音字最多 8 种组合；英文单词取首字母；数字保留；全角转半角）
│   └── SearchMatcher   索引条目 IndexedTitle 和打分规则（见下）
├── data/
│   ├── Prefs           SharedPreferences 封装（键见下）
│   ├── Http            共用的 OkHttp 客户端
│   ├── Diagnostics     事件日志和崩溃记录（lastCrashAt 用 commit 同步写）
│   ├── AppsRepository  已安装应用、启动、系统设置、应用信息、卸载、startSafely
│   └── SearchIndex     filesDir/search_index.json；整个片库的片名索引；24 小时后视为过期；原子写入
├── emby/
│   ├── EmbyClient      所有 Emby 接口调用（见下）
│   ├── EmbyLauncher    检测有哪些 Emby 客户端，并按顺序尝试打开深度链接
│   └── EmbyModels      EmbyItem、UserData、Recommendations……
├── push/               推送接收端（见第 8 节）
│   ├── HubClient       中枢的 tv 频道：取消息、ack、配对时试连
│   ├── HubConfig       配对信息：中枢地址放 Prefs，令牌用 SecretBox 加密后放 Prefs；解析“连接码”
│   ├── SecretBox       Android Keystore 里的 AES-GCM 密钥（别名 firetvhome.hub）
│   └── PushRepository  同步、匹配片库、“待看”行、占位卡、打开链接；队列存 filesDir/push_queue.json
├── redirect/           Home 键接管（详见 HOME_TAKEOVER.md）
│   ├── HomeRedirectService  无障碍服务
│   ├── RedirectControl      开启、检测、恢复接管；生成 adb 命令；系统版本标签
│   └── TakeoverReceiver     开机和应用更新后重新开启接管
├── setup/
│   ├── LanServer           通用的局域网 HTTP 小服务器（带一次性 token、页面样式）
│   ├── PhoneSetupServer    手机扫码登录，端口 8765
│   ├── PhoneSearchServer   手机输入搜索，端口 8766（输入停 250ms 后提交，等中文输入法确认后才发）
│   ├── PushSetupServer     推送配对，端口 8767（一个“连接码”输入框）
│   └── QrCode              zxing 生成二维码
├── update/Updater      查 GitHub 最新 Release → 下载（带进度）→ 通过 FileProvider 安装（必要时先引导开启“允许安装未知应用”）
└── ui/                 Compose for TV 界面（见第 5 节）
```

## 1. 首页数据流

- `HomeViewModel.onResume()` 按间隔刷新：
  - 应用列表：10 分钟；
  - 内容行：90 秒；
  - 检查更新：6 小时；
  - 推荐：单独缓存 6 小时，存在 `Prefs.recommendationsJson` 里。
- 内容行的顺序：待看（有推送时才有）、继续观看、接着看下一集、我的收藏（标题“我的收藏”）、为你推荐、最近添加。被点过“不感兴趣”的片子会被过滤掉。
- 内容行整体缓存在 `filesDir/rows_cache.json`，冷启动时先显示缓存。
- 收藏、看过、不感兴趣都是**乐观更新**：先由 `RowEdits` 改界面，再调接口，失败就回滚并弹出提示（toast，通过 `messages` 这个 SharedFlow 发出）。
- 登录或退出时会清空搜索索引（`SearchIndex.clear`）。

## 2. Emby 接口（都在 `/emby` 下）

| 用途 | 接口 |
|---|---|
| 登录 | `Users/AuthenticateByName` |
| 继续观看、下一集、最近添加 | `Users/{id}/Items/Resume`、`Shows/NextUp`、`Users/{id}/Items/Latest` |
| 推荐 | `Items/{id}/Similar` |
| 收藏 | `Users/{id}/Items?Filters=IsFavorite` |
| 改收藏、看过 | `Users/{id}/FavoriteItems/{item}`、`PlayedItems/{item}`：POST 添加，DELETE 删除；如果 DELETE 不行，退回 `POST …/Delete` |
| 搜索 | `Items?SearchTerm=`、`Persons`、`Items?PersonIds=`、`Items?Ids=`；索引用分页拉取，每页 4000，最多 6 万 |

- 请求头：`X-Emby-Authorization: Emby UserId=…, Client="FireTV Home", Device="Fire TV", DeviceId=…, Version=…`，另加 `X-Emby-Token`。
- 图片地址：`posterUrl`、`thumbUrl`、`backdropUrl`、`logoUrl`，统一按卡片的像素尺寸请求，避免下载大图再缩小。
- 错误提示都是中文，会直接显示给用户。

## 3. 打开影片（`EmbyLauncher.open`）

按顺序尝试：
1. `embyatv://tv.emby.embyatv/play/{itemId}`：改版 Android TV 客户端，打开详情页；
2. `emby://items/{serverId}/{itemId}`；
3. 直接启动客户端 App。

用户可以在设置里指定用哪个客户端。`<queries>` 里声明了 `embyatv` 和 `emby` 这两个 scheme，否则 Android 11 以上看不到这些 App。

## 4. 搜索打分（`SearchMatcher`）

| 匹配方式 | 分数 |
|---|---|
| 首字母完全相同 | 120 |
| 首字母前缀 | 100 |
| 去掉空格和标点后的前缀 | 95 |
| 包含（关键词至少 2 个字符） | 70 / 60 |
| 中文查询：前缀 | 100 |
| 中文查询：包含 | 80 |

分数相同时依次比较：首字母更短的优先、年份更新的优先、最后按名字。

## 5. 界面（`ui/`）

| 文件 | 内容 |
|---|---|
| `AppRoot` | 页面切换：HOME、SEARCH、SETTINGS、PHONE_LOGIN、MANUAL_LOGIN、PUSH_SETUP、TMDB |
| `HomeScreen` | 顶栏、标题区（底边固定在 278dp，向上生长）、内容行列表；「接着看」在界面层合并 RESUME 和 NEXT_UP；长按菜单的目标 `MenuTarget` 和 `ItemMenu`（搜索页也复用）；≡ 键也能打开菜单（`menuKey`） |
| `Backdrop` | 全屏背景：暗角在后台线程画进位图，换图时交叉淡入；没有背景图的片子用海报模糊成的色场 |
| `TmdbArt` | 可选的 TMDb 横版图（默认关闭，用用户自己的密钥）：每部片都先用 TMDb 的背景图，取不到再用 Emby 的。查找顺序：背景停住的片 → 屏幕上的卡片（3 个并行）→ 其余的（主页在前台、屏幕上 1.5 秒没有查询后逐个查）。缓存规则见 `art/ArtRules.kt` 的 `ArtCachePolicy`；查找记录在“设置 → 诊断”和 logcat 的 `FireTvArt` 里 |
| `TmdbScreen` | 设置 → TMDb 横版图：扫码在手机上填密钥（`setup/TmdbSetupServer`，端口 8768），开关、更换、删除 |
| `Cards` | `TvCard`（自己画焦点：放大 1.06、卡片外的白色描边环；自己处理遥控器确认键 `dpadClickable`）、`PosterCard`、`WideCard`、`AppCard`、`ActionCard`、`RemoteImage`、`FocusMemory` |
| `Motion` | 动效时长和缓动曲线（对应设计稿的「动效」板） |
| `ScrollSpecs` | 横向行只在焦点接近边缘时才滚动，并忽略卡片放大带来的尺寸变化 |
| `ActionMenu` | 长按菜单：画在页面里的右侧面板，滑入滑出，焦点关在面板里 |
| `SearchScreen` | 首字母键盘、手机二维码、结果网格、演员作品 |
| `SettingsScreen` | 设置和诊断信息；每 1.5 秒重新读取一次接管状态 |
| `LoginScreens` | 手机扫码登录和手动登录 |
| `HomeActions` | 界面到 ViewModel 的接口，方便测试时替换成假的实现 |
| `Preview` | 截图测试用的 CompositionLocal |

`art/`（不依赖界面）：

| 文件 | 内容 |
|---|---|
| `TmdbClient` | 只读的 TMDb v3 客户端：查背景图、`/find`（IMDb、TVDB 编号）、搜索、验证密钥。“API 读访问令牌”放在请求头，“API 密钥”作为 `api_key` 参数；都不写进日志 |
| `ArtRules` | 纯函数：Emby 条目对应哪部 TMDb 片（`ProviderIds` → `/find` → 片名加年份的严格搜索）、挑哪张背景图、图片地址、缓存条目的格式和有效期 |
| `TmdbConfig` | 开关和密钥。密钥用 `SecretBox`（Keystore）加密后存在电视上，不在代码、APK 或仓库里 |

## 6. 偏好设置（`Prefs`）

- Emby 会话：`embyServer`、`embyUserId`、`embyUserName`、`embyToken`、`embyServerId`、`deviceId`
- 偏好：`embyClientPackage`、`favoriteApps`（固定的应用）、`showBackdrops`
- 接管：`redirectEnabled`、`redirectPausedUntil`、`bootLaunchedFor`
- 推荐：`recommendationsJson`、`recommendationsTime`、`dismissedIds`（最多 500 个）
- 推送：`hubUrl`、`hubTokenSealed`（Keystore 加密后的令牌，不是明文）、`hubLastSyncAt`、`hubLastError`
- 其他：`recentSearches`（最多 8 条）、`lastCrashAt`

## 7. 权限（Manifest）

| 权限 | 用途 |
|---|---|
| `INTERNET` | 访问 Emby、GitHub |
| `REQUEST_INSTALL_PACKAGES` | 自动更新 |
| `REQUEST_DELETE_PACKAGES` | 从长按菜单卸载应用 |
| `WRITE_SECURE_SETTINGS` | 自己开启无障碍服务；需要用 adb 授权 |
| `RECEIVE_BOOT_COMPLETED` | 开机后恢复接管 |

另外还有：一个无障碍服务（只监听亚马逊启动器），一个 FileProvider（`${applicationId}.files`，只开放 `cache/updates/`）。

## 8. 推送接收端（`push/`）

中枢的接口和消息格式见私有仓库 `Explorew/home-hub` 的 `docs/DESIGN.md`（第 5.1、6、7 节）。

- **什么时候取**：`HomeViewModel.onResume()` 调一次 `syncPush()`；`MainActivity` 在 RESUMED 期间每 60 秒再调一次。离开主页后什么都不跑，没有后台服务。
- **同步**（`PushRepository.sync`，有互斥锁）：最多翻 5 页，每页 100 条。每页先交给 `PushQueue.apply`，**写进文件以后**才 ack 这一页的游标（至少送达一次，不会丢）。之后对新条目匹配片库。
- **匹配片库**：先按 IMDb 编号、再按 TMDB 编号（`AnyProviderIdEquals`），都不行再按片名完全相同（`SearchMatcher.normalize`）加年份相差不超过 1 年。没匹配上的 6 小时后重试；每次同步最多发 10 个 Emby 请求。链接不做匹配。
- **去重**：先按消息 `id`（同一条消息可能收到两次）；再按内容（`PushQueue.sameTitle`）：链接比链接；两边都有 IMDb 或 TMDB 编号时比编号（编号不同就算不同的片，比如同名翻拍）；否则比规范化后的片名，年份要相同或者有一边缺失。重复的不新增卡片，而是把原来那张挪到最前面，并补上新消息里多出来的编号和备注，不弹提示。
- **来源显示**：`from` 是中枢上的令牌名，电视映射成 `claude`→Claude、`chatgpt`→ChatGPT、`phone`→iPhone、`muse`→Muse，其他名字原样显示（`PushQueue.sourceLabel`）。行的副标题是“来自 Claude、iPhone”；新推送弹出“Claude 推来了《……》”，一次来了多条就弹“收到 N 条推送”。
- **“待看”行**（`RowKind.QUEUE`，排第一）：匹配上的是正常的 `EmbyItem`；匹配不上的和链接是占位卡（`type` 为 `Queued` / `QueuedLink`，`id` 以 `queue:` 开头，没有图片地址）。在 Emby 里标记为看过的会自动移出；占位卡 30 天后过期。
- **安全**：
  - 令牌只存加密后的形式，不进日志；Keystore 的密钥没了就要求重新配对。
  - 只认 `tv.queue.add` 和 `tv.queue.remove`，其他类型直接忽略。字段在电视端会再校验一遍。
  - 链接只接受 https 的 YouTube / B站 域名，只交给白名单里的 App 打开，不会用浏览器打开。
  - 推送永远不会自动播放、安装或改设置。
- **配对**：设置 → 推送 → 二维码，打开 `PushSetupServer` 的页面，填“连接码”（`https://<中枢>#<令牌>`）。电视先用 `limit=1` 试取一次（不移动游标），成功才保存。用户步骤见共享笔记 `~/home-hub/hub/PUSH_SETUP.md`；每个客户端（Claude、ChatGPT、iPhone、Muse）怎么接中枢，见私有仓库 `Explorew/home-hub` 的 `docs/CLIENTS.md`。
- **测试**：`PushQueueTest`（增删、去重、上限、链接白名单、过期、连接码解析）；截图场景 23 到 29 是“待看”行、两种长按菜单、设置里的推送行、配对页、状态页和出错状态。
