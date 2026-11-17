package com.heymoa.diarization.domain

/** 업체 딱지 `SPEAKER_00` 을 `A`·`B` 로 옮깁니다. 딱지 형식: https://docs.pyannote.ai/api-reference/get-job */
object SpeakerLabel {
    const val MAX_LENGTH = 8

    const val PATTERN = "^[A-Z0-9]{1,$MAX_LENGTH}$"

    private const val ALPHABET = 26

    fun of(raw: String): String {
        val tail = raw.substringAfterLast('_').trim().ifBlank { raw.trim() }
        val index = tail.toIntOrNull()
        if (index != null && index >= 0) return letters(index)
        val safe = tail.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        return safe.ifEmpty { tail.uppercase() }.take(MAX_LENGTH)
    }

    private fun letters(index: Int): String {
        val out = StringBuilder()
        var remaining = index
        while (true) {
            out.append('A' + remaining % ALPHABET)
            remaining = remaining / ALPHABET - 1
            if (remaining < 0) break
        }
        return out.reverse().toString().take(MAX_LENGTH)
    }
}
