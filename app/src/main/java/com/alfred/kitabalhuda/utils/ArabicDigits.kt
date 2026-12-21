package com.alfred.kitabalhuda.utils

import java.util.Locale

private val arabicIndicDigits = arrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

object DigitHelper {
    var useArabicIndic: Boolean = true
}

fun Int.toArabicIndic(): String {
    if (!DigitHelper.useArabicIndic) return this.toString()
    return this.toString().map { c ->
        if (c.isDigit()) arabicIndicDigits[c - '0'] else c
    }.joinToString("")
}

fun Long.toArabicIndic(): String {
    if (!DigitHelper.useArabicIndic) return this.toString()
    return this.toString().map { c ->
        if (c.isDigit()) arabicIndicDigits[c - '0'] else c
    }.joinToString("")
}

fun Float.formatSpeedArabic(): String {
    if (!DigitHelper.useArabicIndic) return "${this}x"
    val s = if (this == this.toLong().toFloat()) this.toLong().toString() else this.toString()
    return s.map { c ->
        when {
            c.isDigit() -> arabicIndicDigits[c - '0']
            c == '.' -> '٫'
            else -> c
        }
    }.joinToString("") + "×"
}

fun Long.formatDurationArabic(): String {
    if (this < 0) return ""
    val minutes = this / 60
    val seconds = this % 60
    val padChar = if (DigitHelper.useArabicIndic) '٠' else '0'
    return "${minutes.toArabicIndic()}:${seconds.toArabicIndic().padStart(2, padChar)}"
}

fun Long.formatFileSizeArabic(): String {
    val safeBytes = coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0

    if (safeBytes < 1024L) {
        return "${safeBytes.toArabicIndic()} بايت"
    }

    val units = arrayOf("ك.ب", "م.ب", "ج.ب")
    var (value, unitIndex) = when {
        safeBytes < mb -> (safeBytes / kb) to 0
        safeBytes < gb -> (safeBytes / mb) to 1
        else -> (safeBytes / gb) to 2
    }

    var formattedValue = String.format(Locale.US, "%.1f", value)
    while (unitIndex < units.lastIndex && formattedValue.toDouble() >= 1024.0) {
        unitIndex++
        value /= 1024.0
        formattedValue = String.format(Locale.US, "%.1f", value)
    }

    val unit = units[unitIndex]
    val rawNumber = formattedValue.removeSuffix(".0")
    val formattedNumber = if (DigitHelper.useArabicIndic) {
        rawNumber.map { c ->
            when {
                c.isDigit() -> arabicIndicDigits[c - '0']
                c == '.' -> '٫'
                else -> c
            }
        }.joinToString("")
    } else {
        rawNumber
    }
    return "$formattedNumber $unit"
}

fun Int.formatPercentArabic(): String {
    val clamped = coerceIn(0, 100)
    val suffix = if (DigitHelper.useArabicIndic) "٪" else "%"
    return "${clamped.toArabicIndic()}$suffix"
}
