# Home 键接管

Fire OS 不允许第三方应用成为真正的 Home 应用：按 Home 键永远会打开亚马逊的启动器（`com.amazon.tv.launcher`）。我们的做法是用一个**无障碍服务**监听“亚马逊主页的窗口出现了”，然后立即把本应用带回前台。

## 1. 服务做什么，不做什么

- 只接收 `com.amazon.tv.launcher` 的 `TYPE_WINDOW_STATE_CHANGED` 事件（见 `res/xml/home_redirect_service.xml`）。
- 不读取屏幕内容，不轮询，空闲时几乎没有开销。
- 用 `HomeWindowMatcher` 判断这个窗口是不是真的主页：亚马逊自己的设置、搜索、弹窗等窗口会被排除。
- 防抖 600ms；刚发生过崩溃的 2 分钟内暂停接管；用户在设置里选了“暂时回到亚马逊主页”时，暂停 5 分钟。

## 2. 开启服务（不同系统版本的差异，按严重程度排列）

| 问题 | 表现 | 解决办法 |
|---|---|---|
| Fire OS 隐藏了无障碍设置页 | 用户没法手动打开 | 应用自己写 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`，需要 `adb shell pm grant io.github.explorew.firetvhome android.permission.WRITE_SECURE_SETTINGS` |
| **Android 13+ 的“受限设置”**（Fire OS 14 已经实测确认） | 侧载应用的无障碍服务刚写进去就被系统撤销：设置页先显示“已开启”，马上又变回“未开启”；日志里是 “disallowed by device admin policy” | `adb shell appops set io.github.explorew.firetvhome ACCESS_RESTRICTED_SETTINGS allow` |
| 应用被强制停止（**每次更新都会**） | 安卓把这个服务从已启用列表里移除 | `TakeoverReceiver` 收到 `MY_PACKAGE_REPLACED` 后自动重新写回 |
| 部分系统开机后会清掉，或者不重新绑定 | 重启后 Home 键失效 | 收到 `BOOT_COMPLETED` 时、以及每次 `MainActivity.onResume` 时调用 `RedirectControl.rearm()`；如果设置还在但服务没运行，就先移除再写回，让系统重新绑定 |
| Fire OS 6（API 25）的 A11yAuthorizer | 第三方无障碍服务被拒绝 | 没有处理。社区的替代方案是用“使用情况访问权限”轮询前台应用，再调用 `moveTaskToFront` |

`RedirectControl.enable()` 写入设置后，会观察大约 7 秒，返回以下几种结果之一：
- `Running`：服务已经在运行；
- `Pending`：设置写进去了，但服务还没启动；
- `Restricted`：被受限设置撤销了，需要运行上面的 appops 命令；
- `NoPermission`：还没有写设置的权限；
- `Rejected`：其他原因被拒绝。

设置页会把这几种结果直接写出来，并附上对应的 adb 命令。

## 3. 把应用带回前台

- **Android 10 及以上**：后台应用启动界面会受到限制，但已经绑定的无障碍服务属于例外，所以可以直接 `startActivity`。在 Fire OS 14 上实测：直接启动，不会闪。
  - 如果 0.7 秒内本应用还没有出现在前台（以 `MainActivity.onResume` 为准），就退一步：先盖一层和我们背景同色的遮罩（无障碍覆盖窗口，不需要额外权限），再启动一次。系统规则是：一个应用只要有可见窗口，就允许它启动界面。遮罩在应用出现后 90ms 撤掉，最多保留 2.5 秒。
  - 历史：v0.1.19 默认就先盖遮罩，结果用户看到“闪一下”。v0.1.20 改成现在这样，遮罩只在直接启动失败时才用。
- **Android 9 及以下**（Fire OS 7）：按 Home 后，系统会把其他应用的启动延后约 5 秒。由 AlarmManager 发出的启动不受这个限制，但闹钟本身有 5 秒的最小延迟（`min_futurity`）。所以 `RedirectControl.prepareLaunchPath()` 会把全局设置 `alarm_manager_constants` 里的 `min_futurity` 改成 0，然后通过闹钟发起启动。这条路已经实现，**但还没有在真机上验证过**。

## 4. 开机

无障碍服务连上后，如果是开机 4 分钟以内，就切到本应用一次（每次开机只做一次，记录在 `Prefs.bootLaunchedFor`）。

## 5. 用户需要知道的

- 待机（按电源键、屏保）不影响接管；只有断电、手动重启、系统更新之后才会冷启动，届时会自动恢复。
- 只有卸载重装才需要重新运行那两条 adb 命令。
- 如果按 Home 回到了亚马逊主页：先从应用列表打开一次 FireTV Home，它会自动修复；还不行的话，去 设置 → 主页接管服务 按确认键，看它报告的是哪一种状态。

## 6. 参考

- dumbtv 项目文档（Fire OS 各版本、各型号的实测记录）：github.com/humblemuzzu/dumbtv，dumbtv.org/tv/fire-tv
- couch-tv 项目的问题排查文档（Android 13+ 受限设置、Fire OS 6 使用情况访问权限的方案）：github.com/Seagey/couch-tv
