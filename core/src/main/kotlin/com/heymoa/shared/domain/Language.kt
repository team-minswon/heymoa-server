package com.heymoa.shared.domain

enum class Language(val code: String) {
    KO("ko"),
    EN("en"),
    ;

    companion object {
        fun of(code: String): Language = requireNotNull(entries.firstOrNull { it.code == code }) { "모르는 언어: $code" }

        const val PATTERN = "ko|en"
    }
}
