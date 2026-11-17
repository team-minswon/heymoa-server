package com.heymoa.transcription.application.dto

/** 업체가 맥락 전체를 8,000 토큰까지만 받고, 넘기면 연결 시작을 거절합니다. */
data class TranscriptionContext(
    val general: List<Pair<String, String>> = emptyList(),
    val terms: List<String> = emptyList(),
    val text: String? = null,
) {
    val totalChars: Int
        get() = general.sumOf { (key, value) -> key.length + value.length } + (text?.length ?: 0) +
            terms.sumOf { it.length }

    fun deduped(): TranscriptionContext {
        val seen = HashSet<String>()
        return copy(terms = terms.map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase()) })
    }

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
            // 서로게이트 쌍의 앞 절반만 남기면 깨진 글자가 나갑니다
            val cut = text.take(room).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
            result = result.copy(text = cut.takeIf { it.isNotBlank() })
        }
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

        const val DEFAULT_MAX_CHARS = 4_000
    }
}
