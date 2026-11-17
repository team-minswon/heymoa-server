package com.heymoa.transcription.domain

import com.fasterxml.jackson.annotation.JsonAnyGetter

/** 업체 토큰의 [isFinal] 과 `<end>` 는 다른 질문입니다 — isFinal 은 안 바뀐다는 뜻이고 `<end>` 는 발화 끝입니다. 비확정 토큰은 다음 응답에서 통째로 바뀝니다. */
data class TranscriptToken(
    val text: String,
    /** 업체 스트림이 열린 뒤로 흐른 시간입니다. 스트림마다 0 부터라 회의 축이 아닙니다. */
    val startMs: Long,
    val endMs: Long,
    val isFinal: Boolean,
    val confidence: Double?,
    val language: String?,
    @get:JsonAnyGetter val extra: Map<String, Any?> = emptyMap(),
) {
    val isEndMarker: Boolean get() = text == END_MARKER

    val isFinalizeMarker: Boolean get() = text == FINALIZE_MARKER

    val isMarker: Boolean get() = isEndMarker || isFinalizeMarker

    fun inStream(streamId: String): TranscriptToken = copy(extra = extra + (STREAM to streamId))

    fun onMeetingAxis(toMeetingMs: (Long) -> Long): TranscriptToken {
        if (isMarker) return this
        val start = toMeetingMs(startMs)
        val end = if (endMs > startMs) maxOf(start, toMeetingMs(endMs - 1) + 1) else start
        return copy(startMs = start, endMs = end)
    }

    companion object {
        const val END_MARKER = "<end>"
        const val FINALIZE_MARKER = "<fin>"

        const val CUT_BY_LENGTH = "cutByLength"

        const val STREAM = "stream"

        const val MEETING_START_MS = "meetingStartMs"
        const val MEETING_END_MS = "meetingEndMs"
    }
}
