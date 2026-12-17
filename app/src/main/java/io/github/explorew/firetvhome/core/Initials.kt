package io.github.explorew.firetvhome.core

import net.sourceforge.pinyin4j.PinyinHelper

/**
 * Pinyin-initial keys for a title, e.g. 山海之间 → "shzj", 复仇者联盟4 → "fczlm4",
 * The Dark Knight → "tdk". Characters with several readings (重 = zhong/chong) yield
 * every variant, capped, so "cqsl" and "zqsl" both find 重庆森林.
 */
object Initials {
    private const val MAX_VARIANTS = 8

    fun of(title: String): List<String> {
        var variants = listOf(StringBuilder())
        var inLatinWord = false
        for (ch in title) {
            val options: List<Char> = when {
                ch.isAsciiLetter() || ch.isFullwidthLetter() -> {
                    // Latin words contribute their first letter only.
                    if (inLatinWord) emptyList() else listOf(normalize(ch))
                }
                ch.isAsciiDigit() || ch.isFullwidthDigit() -> listOf(normalize(ch))
                isHan(ch) -> hanInitials(ch)
                else -> emptyList()
            }
            inLatinWord = ch.isAsciiLetter() || ch.isFullwidthLetter() || (inLatinWord && ch == '\'')
            if (options.isEmpty()) continue
            variants = if (options.size == 1 || variants.size >= MAX_VARIANTS) {
                variants.onEach { it.append(options[0]) }
            } else {
                variants.flatMap { prefix -> options.map { StringBuilder(prefix).append(it) } }.take(MAX_VARIANTS)
            }
        }
        return variants.map { it.toString() }.filter { it.isNotEmpty() }.distinct()
    }

    /** Lower-case letters and digits only, Han characters kept: used for plain substring matching. */
    fun compact(title: String): String = buildString {
        for (ch in title) {
            when {
                ch.isAsciiLetter() || ch.isFullwidthLetter() || ch.isAsciiDigit() || ch.isFullwidthDigit() -> append(normalize(ch))
                isHan(ch) -> append(ch)
            }
        }
    }

    fun isHan(ch: Char): Boolean = ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF || ch.code in 0xF900..0xFAFF

    private fun hanInitials(ch: Char): List<Char> {
        val readings = try {
            PinyinHelper.toHanyuPinyinStringArray(ch)
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return readings.mapNotNull { it.firstOrNull()?.lowercaseChar()?.takeIf { c -> c in 'a'..'z' } }.distinct().take(3)
    }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
    private fun Char.isAsciiDigit() = this in '0'..'9'
    private fun Char.isFullwidthLetter() = code in 0xFF21..0xFF3A || code in 0xFF41..0xFF5A
    private fun Char.isFullwidthDigit() = code in 0xFF10..0xFF19

    private fun normalize(ch: Char): Char = when (ch.code) {
        in 0xFF10..0xFF19 -> '0' + (ch.code - 0xFF10)
        in 0xFF21..0xFF3A -> 'a' + (ch.code - 0xFF21)
        in 0xFF41..0xFF5A -> 'a' + (ch.code - 0xFF41)
        else -> ch.lowercaseChar()
    }
}
