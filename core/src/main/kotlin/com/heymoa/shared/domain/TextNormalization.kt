package com.heymoa.shared.domain

/** `\p{Cntrl}` 은 `[\x00-\x1F\x7F]` 까지라 NEL·LS·PS 를 따로 적습니다. `\p{C}` 는 ZWJ(U+200D)가 들어 있어 가족 이모지가 깨져서 쓰지 않습니다. */
private val CONTROL_CHARS = Regex("[\\p{Cntrl}\\u0085\\u2028\\u2029]+")

fun singleLine(value: String): String = value.replace(CONTROL_CHARS, " ").trim()
