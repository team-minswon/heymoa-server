package com.heymoa.shared.domain

/**
 * 전사 용어 사전의 용어 한 개를 다루는 규칙이다. 워크스페이스 사전과 프로젝트 사전이 같은 규칙을 쓴다.
 *
 * 앞뒤 공백과 줄바꿈은 지우고([singleLine]) 대소문자를 무시해 같은 용어를 하나로 본다([key]). 저장에는 사용자가 쓴 표기를
 * 그대로 두고 [key] 는 유니크 제약용으로 따로 둔다.
 */
object TermText {
    const val MAX_LENGTH = 40

    fun normalize(raw: String): String = singleLine(raw).also {
        require(it.isNotEmpty() && it.length <= MAX_LENGTH) { "용어는 1~$MAX_LENGTH 자여야 합니다." }
    }

    /** 대소문자를 무시한 비교 키. */
    fun key(term: String): String = term.lowercase()
}
