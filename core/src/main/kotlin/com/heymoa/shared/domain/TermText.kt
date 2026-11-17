package com.heymoa.shared.domain

object TermText {
    const val MAX_LENGTH = 40

    /** 대문자로 바꾸면 글자 하나가 셋(ﬃ→FFI)까지 늘어납니다. */
    const val MAX_KEY_LENGTH = MAX_LENGTH * 3

    fun normalize(raw: String): String = singleLine(raw).also {
        require(it.isNotEmpty() && it.length <= MAX_LENGTH) { "용어는 1~$MAX_LENGTH 자여야 합니다." }
    }

    /** 소문자로만 바꾸면 Σ·σ·ς 가 갈려서 대문자로 접은 뒤 소문자로 바꿉니다. */
    fun key(term: String): String = term.uppercase().lowercase()
}
