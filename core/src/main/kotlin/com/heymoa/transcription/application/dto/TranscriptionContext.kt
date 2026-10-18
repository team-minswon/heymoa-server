package com.heymoa.transcription.application.dto

/**
 * 받아쓰기 업체에 시작 때 알려 주는 회의 맥락. 업체는 [general](분야·주제 같은 짧은 key-value)을 가장 크게, [text](긴 배경)를
 * 가장 작게 반영하고, [terms] 는 어려운 이름·용어의 인식과 표기를 맞춘다.
 *
 * 업체가 맥락 전체를 8,000 토큰까지만 받고 넘기면 **연결 시작이 거절된다.** 그래서 [terms] 는 글자 합계 상한 안에서만 싣는다
 * ([capped]).
 */
data class TranscriptionContext(
    val general: List<Pair<String, String>> = emptyList(),
    val terms: List<String> = emptyList(),
    val text: String? = null,
) {
    /** 같은 용어(대소문자·앞뒤 공백 무시)는 앞에 둔 것 하나만 남기고, 글자 합계가 [maxChars] 를 넘으면 뒤에서부터 자른다. */
    fun capped(maxChars: Int = MAX_TERM_CHARS): TranscriptionContext {
        val seen = HashSet<String>()
        var chars = 0
        val kept = ArrayList<String>()
        for (raw in terms) {
            val term = raw.trim()
            if (term.isEmpty() || !seen.add(term.lowercase())) continue
            if (chars + term.length > maxChars) break
            chars += term.length
            kept += term
        }
        return copy(terms = kept)
    }

    companion object {
        val EMPTY = TranscriptionContext()

        /** 연결에 싣는 용어의 글자 합계 상한. 업체 상한(8,000 토큰)을 보수적으로 잡은 값이다. */
        const val MAX_TERM_CHARS = 5_000
    }
}
