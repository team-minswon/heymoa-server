package com.heymoa.shared.domain

/**
 * 전사 용어 사전의 용어 한 개를 다루는 규칙이다. 워크스페이스 사전과 프로젝트 사전이 같은 규칙을 쓴다.
 *
 * 앞뒤 공백과 줄바꿈은 지우고([singleLine]) 대소문자를 무시해 같은 용어를 하나로 본다([key]). 저장에는 사용자가 쓴 표기를
 * 그대로 두고 [key] 는 유니크 제약용으로 따로 둔다.
 */
object TermText {
    const val MAX_LENGTH = 40

    /** 비교 키의 최대 길이. 대문자로 바꾸면 글자 하나가 셋(ﬃ→FFI)까지 늘어난다. */
    const val MAX_KEY_LENGTH = MAX_LENGTH * 3

    fun normalize(raw: String): String = singleLine(raw).also {
        require(it.isNotEmpty() && it.length <= MAX_LENGTH) { "용어는 1~$MAX_LENGTH 자여야 합니다." }
    }

    /**
     * 대소문자를 무시한 비교 키. 소문자로만 바꾸면 Σ·σ·ς 처럼 대소문자를 무시하면 같은 글자가 갈리므로, 대문자로 접은 뒤 소문자로 바꾼다.
     */
    fun key(term: String): String = term.uppercase().lowercase()
}
