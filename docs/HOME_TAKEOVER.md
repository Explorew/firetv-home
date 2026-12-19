# Home 键接管

FireTV Home 通过无障碍服务处理 Home 键，无需更改系统默认启动器。默认识别亚马逊主页窗口后切回，部分电视还可以在系统打开原生主页前直接响应 Home。

## 1. 服务做什么，不做什么

- 窗口事件限于 `com.amazon.tv.launcher` 的 `TYPE_WINDOW_STATE_CHANGED`。当输入源菜单与主页共用一个窗口时，结合系统的 Home 通知判断是否切回。
- Android 10 及以上可选「直接响应 Home 键」。默认关闭。开启后向系统申请全局按键回调，只处理 Home 的按下和松开，其他键原样放行，不保存按键内容。关掉此项或关闭主页接管即可撤销请求。
- 短按在松开时生效。应用在前台时直接回首页，从其他应用返回时尝试直接启动首页。长按改为请求系统快捷设置，系统拒绝时尝试打开电视设置。若依赖原生长按或双击功能，可关闭直接响应。
- 不读取屏幕内容，不轮询，空闲时几乎没有开销。
- 用 `HomeWindowMatcher` 判断这个窗口是不是真的主页：亚马逊自己的设置、搜索、弹窗等窗口会被排除。
- 应用崩溃后的 2 分钟内暂停接管。选择「暂时回到亚马逊主页」后暂停 5 分钟。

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

- **Android 10 及以上**。如果直接返回后 700 毫秒内没有收到主页恢复回调，本次服务会退回窗口接管，并尝试盖上临时遮罩再启动一次。可在设置里关闭再开启直接响应。没有收到 Home 按键的设备仍可用窗口接管。
- **共用窗口的设备**。在默认模式下，窗口先出现时最多等待约 650 毫秒确认 Home，然后自动撤掉遮罩保留原生输入源菜单。开启直接响应后，看到共用窗口就先让输入源菜单显示，仍保留系统 Home 通知作为备用。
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
