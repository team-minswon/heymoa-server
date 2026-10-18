package com.heymoa.transcription.application.dto

/**
 * 받아쓰기 업체에 시작 때 알려 주는 회의 맥락. 업체는 [general](분야·주제 같은 짧은 key-value)을 가장 크게, [text](긴 배경)를
 * 가장 작게 반영하고, [terms] 는 어려운 이름·용어의 인식과 표기를 맞춘다.
 *
 * 업체가 맥락 전체를 8,000 토큰까지만 받고 넘기면 **연결 시작이 거절된다.** 그래서 [general]·[text]·[terms] 를 합친
 * 글자 수가 상한 안이도록 싣는다([capped]).
 */
data class TranscriptionContext(
    val general: List<Pair<String, String>> = emptyList(),
    val terms: List<String> = emptyList(),
    val text: String? = null,
) {
    /** key·value·[text]·[terms] 글자(UTF-16 단위) 합계. 업체 상한을 가늠하는 값이다. */
    val totalChars: Int
        get() = general.sumOf { (key, value) -> key.length + value.length } + (text?.length ?: 0) +
            terms.sumOf { it.length }

    /** 같은 용어(대소문자·앞뒤 공백 무시)는 앞에 둔 것 하나만 남기고 빈 용어를 뺀다. */
    fun deduped(): TranscriptionContext {
        val seen = HashSet<String>()
        return copy(terms = terms.map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase()) })
    }

    /**
     * [deduped] 한 뒤 [totalChars] 가 [maxChars] 를 넘으면 줄인다. 순서는 안건(`agenda`) → [terms] 뒤쪽(워크스페이스 용어부터)
     * → [text] 끝이다. `project`·`meeting_title`·`topic`·`participants` 는 줄이지 않는다.
     */
    fun capped(maxChars: Int = DEFAULT_MAX_CHARS): TranscriptionContext {
        var result = deduped()
        if (result.totalChars <= maxChars) return result

        result = result.copy(general = result.general.filter { it.first != AGENDA_KEY })
        val keptTerms = result.terms.toMutableList()
        var total = result.totalChars
        while (total > maxChars && keptTerms.isNotEmpty()) total -= keptTerms.removeLast().length
        result = result.copy(terms = keptTerms)

        val text = result.text
        if (total > maxChars && text != null) {
            val room = (maxChars - (total - text.length)).coerceAtLeast(0)
            // 서로게이트 쌍의 앞 절반만 남기면 깨진 글자가 나간다
            val cut = text.take(room).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
            result = result.copy(text = cut.takeIf { it.isNotBlank() })
        }
        // 마지막 수단. general 만으로 넘치면(참석자가 아주 많은 경우) 뒤의 항목부터 뺀다 — 업체가 연결을 거절하는 것보다 낫다
        val keptGeneral = result.general.toMutableList()
        while (result.copy(general = keptGeneral).totalChars > maxChars &&
            keptGeneral.isNotEmpty()
        ) {
            keptGeneral.removeLast()
        }
        return result.copy(general = keptGeneral)
    }

    companion object {
        val EMPTY = TranscriptionContext()

        const val AGENDA_KEY = "agenda"

        /** 연결에 싣는 맥락의 글자 합계 상한 기본값. 업체 상한(8,000 토큰)을 한국어 글자≈토큰 1~2 로 보수적으로 잡았다. */
        const val DEFAULT_MAX_CHARS = 4_000
    }
}
