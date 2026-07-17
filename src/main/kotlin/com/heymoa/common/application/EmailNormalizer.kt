package com.heymoa.common.application

import java.util.Locale

object EmailNormalizer {
    fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
}
