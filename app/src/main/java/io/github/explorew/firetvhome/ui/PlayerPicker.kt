package io.github.explorew.firetvhome.ui

import android.content.ActivityNotFoundException
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.explorew.firetvhome.MainActivity
import io.github.explorew.firetvhome.core.BrowsePosition
import io.github.explorew.firetvhome.emby.*
import kotlinx.coroutines.CancellationException
import java.util.Locale

@Composable
internal fun PlayerPicker(
    item: EmbyItem, capture: () -> BrowsePosition?, onBack: () -> Unit, onDismiss: () -> Unit,
    kodi: Boolean = false,
) {
    val activity = LocalContext.current as? MainActivity
    var data by remember { mutableStateOf<Playable?>(null) }
    var choice by remember { mutableStateOf<Version?>(null) }
    var chinese by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf<PlayRequest?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val selected = choice
    val loaded = data
    val position = start
    val back = {
        when {
            error != null && kodi -> onBack()
            error != null && loaded != null -> error = null
            start != null && kodi -> onBack()
            start != null -> start = null
            choice != null -> choice = null
            else -> onBack()
        }
    }
    LaunchedEffect(attempt, position) {
        try {
            checkNotNull(activity)
            if (loaded == null) {
                val inspected = activity.versions(item.id)
                data = inspected
                if (kodi && inspected.versions.size == 1) {
                    choice = inspected.versions.single()
                    start = PlayRequest(VideoPlayer.KODI)
                }
            } else if (selected != null && position != null) {
                activity.play(loaded, selected, position, capture()?.takeIf { it.itemId == item.id })
                onDismiss()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = when {
                e is ActivityNotFoundException -> "请先安装${position?.player?.label ?: "播放器"}"
                e is CheckFailure && e.why == "no-versions" -> "没有可直放的 MKV 或 MP4"
                e is CheckFailure && e.why in setOf("version-changed","source-changed") -> "片源已变，请重新选版本"
                loaded == null -> "无法读取版本，请重试"
                position?.subtitleIndex != null -> "直放失败，可关闭外挂字幕重试"
                else -> "无法直放，可返回用 Emby 打开"
            }
            start = null
        }
    }
    val title = listOfNotNull(item.displayTitle, item.episodeLabel).joinToString("  ")
    val failure = error
    when {
        failure != null -> ActionMenu(title, listOf(failure), listOf(
            MenuAction("retry", "重新读取版本", Icons.Outlined.Refresh, stayOpen = true) {
                choice = null
                data = null
                error = null
                attempt++
            },
            MenuAction("back", "返回", Icons.Outlined.Close, stayOpen = true) { back() },
        ), onDismiss, onBack = back)
        loaded == null || position != null -> ActionMenu(title,
            listOf(if (loaded == null) "正在读取版本…" else "正在核对原片…"),
            listOf(MenuAction("cancel", "取消", Icons.Outlined.Close, stayOpen = true) { back() }),
            onDismiss, onBack = back)
        selected == null || kodi -> VersionMenu(title, loaded.versions, onBack, kodi) {
            choice = it
            if (kodi) start = PlayRequest(VideoPlayer.KODI) else chinese = it.chinese != null
        }
        else -> PlayerMenu(title, selected, loaded.resumeMs, chinese, { chinese = !chinese },
            { choice = null }, onDismiss, back) { start = it }
    }
}

@Composable
internal fun PlayerMenu(
    title: String, selected: Version, resumeMs: Int, chinese: Boolean, toggleSub: () -> Unit,
    change: () -> Unit, onDismiss: () -> Unit, back: () -> Unit, play: (PlayRequest) -> Unit,
) {
    ActionMenu(
        title = title,
        facts = listOf(selected.label, "${selected.subCount} 条字幕"),
        actions = buildList {
            add(MenuAction("kodi", "Kodi · 从头播放", Icons.Outlined.PlayArrow, selected.detail,
                stayOpen = true) { play(PlayRequest(VideoPlayer.KODI)) })
            val index = if (chinese) selected.chineseIndex else null
            val resume = canResume(resumeMs, selected.duration)
            val s = resumeMs / 1000
            val stamp = String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
            for (player in listOf(VideoPlayer.VIMU, VideoPlayer.JUST)) {
                if (resume) {
                    add(MenuAction("${player.name}-resume", "${player.label} · 继续播放", Icons.Outlined.PlayArrow,
                        "Emby 进度  $stamp", stayOpen = true) { play(PlayRequest(player, resumeMs, index)) })
                }
                add(MenuAction(player.name, "${player.label} · 从头播放", Icons.Outlined.PlayArrow,
                    stayOpen = true) { play(PlayRequest(player, subtitleIndex = index)) })
            }
            if (selected.chinese != null) {
                add(MenuAction("subtitle", if (chinese) "外挂中文字幕 · 开" else "外挂中文字幕 · 关",
                    Icons.AutoMirrored.Outlined.List, "用于 ViMu 和 Just Player", stayOpen = true, run = toggleSub))
            }
            add(MenuAction("versions", "更换版本", Icons.Outlined.Refresh, selected.sound,
                stayOpen = true, run = change))
        },
        onDismiss = onDismiss, onBack = back,
    )
}

@Composable
internal fun VersionMenu(title: String, versions: List<Version>, onBack: () -> Unit,
    kodi: Boolean = false, select: (Version) -> Unit) {
    ActionMenu(
        title = title,
        facts = if (kodi) listOf("Kodi", "选版本后从头播放") else listOf("选择版本", "不回写进度"),
        actions = versions.mapIndexed { i, v ->
            MenuAction("version$i", v.label, Icons.Outlined.PlayArrow, v.detail, stayOpen = true) { select(v) }
        },
        onDismiss = onBack, onBack = onBack,
    )
}
