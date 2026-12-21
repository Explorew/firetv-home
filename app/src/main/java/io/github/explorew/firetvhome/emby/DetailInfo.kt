package io.github.explorew.firetvhome.emby

import java.util.Locale
import kotlinx.serialization.json.JsonObject

internal fun EmbyItem.isAvailableEpisode(show: String, season: Int? = null): Boolean =
    isEpisode && id.isNotBlank() && (seriesId == null || seriesId == show) &&
        (season == null || seasonNumber == null || seasonNumber == season) &&
        !missing && !virtual && !placeholder && sourceCount != 0 && locationType !in setOf("Virtual", "Offline")

internal fun List<EmbyItem>.initialSeason(number: Int?): EmbyItem? =
    firstOrNull { number != null && it.episodeNumber == number }
        ?: firstOrNull { (it.episodeNumber ?: 0) > 0 && it.userData?.played != true }
        ?: firstOrNull { it.episodeNumber != 0 } ?: firstOrNull()

internal fun List<EmbyItem>.initialEpisode(): EmbyItem? =
    firstOrNull { (it.userData?.playbackPositionTicks ?: 0) > 0 }
        ?: firstOrNull { it.userData?.played != true } ?: firstOrNull()

internal val EmbyItem.seasonTitle: String
    get() = when (val number = episodeNumber) {
        null -> name.ifBlank { "未编号季" }
        0 -> "特别篇"
        else -> "第 $number 季"
    }

internal val Version.quality: String
    get() {
        // Cinemascope encodes often crop the letterbox bars off a 3840-wide frame.
        val resolution = when {
            width >= 7680 || height >= 4320 -> "8K"
            width >= 3840 || height >= 2160 -> "4K"
            width >= 2560 || height >= 1440 -> "1440p"
            width >= 1920 || height >= 1080 -> "1080p"
            width >= 1280 || height >= 720 -> "720p"
            height > 0 -> "${height}p"
            else -> "原片"
        }
        return listOf(resolution, if (format == "Dolby Vision") "杜比视界" else format)
            .filter { it.isNotBlank() }.joinToString(" ")
    }

internal val Version.sizeText: String
    get() = if (bytes > 0) String.format(Locale.ROOT, "%.2f GB", bytes / 1e9) else ""

internal val Version.technical: String
    get() = listOf(dimensions, codec,
        when {
            rate > 0 -> String.format(Locale.ROOT, "%.2f Mbps", rate / 1e6)
            average > 0 -> String.format(Locale.ROOT, "约 %.2f Mbps", average / 1e6)
            else -> ""
        }).filter { it.isNotBlank() }.joinToString(" · ")

internal val Version.chineseIndex: Int? get() = chinese?.s("Index")?.toIntOrNull()
internal fun validateSubtitle(before: Version, current: Version, index: Int) {
    fun track(v: Version) = v.textSubs.singleOrNull { it.s("Index").toIntOrNull() == index }
        ?: throw CheckFailure("subtitle-changed")
    val a = track(before)
    val b = track(current)
    if (listOf("Language", "Codec", "Title").any { !a.s(it).equals(b.s(it), ignoreCase = true) }) {
        throw CheckFailure("subtitle-changed")
    }
}

// Only derive labels from known metadata. A track title can contain a private file path.
internal fun JsonObject.trackName(): String {
    val language = s("Language").lowercase().replace('_', '-')
    val tag = (s("Title") + " " + s("DisplayTitle")).lowercase()
    val audio = s("Type") == "Audio"
    return when {
        audio && (language in listOf("yue", "zh-hk", "zh-yue") ||
            "粤语" in tag || "粵語" in tag || "cantonese" in tag) -> "粤语"
        !audio && (language in listOf("chs", "zh-hans", "zh-cn") ||
            listOf("简体", "簡體", "简中", "简英", "chs", "hans").any { it in tag }) -> "简中"
        !audio && (language in listOf("cht", "zh-hant", "zh-tw", "zh-hk") ||
            listOf("繁体", "繁體", "繁中", "繁英", "cht", "hant").any { it in tag }) -> "繁中"
        language.substringBefore('-') in setOf("zh","zho","chi","cmn","chs","cht") ->
            if (audio && ("国语" in tag || "普通话" in tag || "mandarin" in tag || language == "cmn")) "普通话" else "中文"
        else -> when (language.substringBefore('-')) {
            "en", "eng" -> "英语"
            "ja", "jpn" -> "日语"
            "ko", "kor" -> "韩语"
            "fr", "fra", "fre" -> "法语"
            "de", "deu", "ger" -> "德语"
            "es", "spa" -> "西班牙语"
            "it", "ita" -> "意大利语"
            "ru", "rus" -> "俄语"
            "pt", "por" -> "葡萄牙语"
            "th", "tha" -> "泰语"
            else -> language.takeIf { it != "und" && it.matches(Regex("[a-z]{2,3}")) }?.uppercase() ?: "未标语言"
        }
    }
}

internal val JsonObject.trackCodec: String
    get() = s("Codec").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,18}")) }?.uppercase() ?: ""

internal val JsonObject.audioName: String
    get() {
        val channels = when (n("Channels")) {
            1L -> "1.0"
            2L -> "2.0"
            6L -> "5.1"
            8L -> "7.1"
            0L -> ""
            else -> "${n("Channels")} 声道"
        }
        return "${trackName()} $channels".trim()
    }

internal val Version.audioText: String
    get() = when (audio.size) {
        0 -> "音轨信息"
        1 -> audio.first().audioName
        else -> "${audio.size} 条音轨"
    }

internal fun Version.subtitleText(index: Int?): String {
    val track = index?.let { textSubs.singleOrNull { sub -> sub.n("Index").toInt() == it } }
    if (track != null) return track.trackName().let { if (it == "未标语言") "外挂字幕" else "${it}字幕" }
    return when {
        subs.isEmpty() -> "无字幕"
        subs.any { it.s("IsExternal") != "true" } -> "内封字幕"
        else -> "未挂字幕"
    }
}

internal fun playTime(ms: Int): String {
    val s = ms / 1000
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
