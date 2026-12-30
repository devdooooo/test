package com.devdooooo.hunt

import java.math.BigDecimal
import java.math.RoundingMode

internal fun msToSec(ms: Int): String =
    BigDecimal.valueOf(ms.toLong(), 3).stripTrailingZeros().toPlainString()

internal fun secToMs(value: String): Int? {
    val s = value.trim()
    if (s.isEmpty() || s == "." || s.endsWith(".")) return null
    if (s.any { it !in '0'..'9' && it != '.' }) return null
    return try {
        BigDecimal(s).movePointRight(3)
            .setScale(0, RoundingMode.HALF_UP)
            .intValueExact()
    } catch (_: NumberFormatException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}
