package com.heymoa.transcription.domain

import com.fasterxml.jackson.annotation.JsonAnyGetter

/**
 * 전사 업체가 내는 토큰 하나.
 *
 * [isFinal] 과 [text] 가 `<end>` 인지는 다른 질문이다.
 *
 * ```
 * isFinal   이 토큰은 안 바뀐다      — 내구성
 * <end>     여기가 발화 끝이다        — 묶는 단위
 * ```
 *
 * 같은 것으로 보면 저장 구조가 틀어진다. 비확정 토큰은 다음 응답에서 통째로 바뀐다. 발화 행의 `tokens` 열에 이 모양 그대로
 * 직렬화된다.
 */
data class TranscriptToken(
    val text: String,
    /** 스트림이 열린 뒤로 흐른 시간. 회의 축이 아니다 — 스트림마다 0부터다. 회의 축으로 옮긴 사본은 [onMeetingAxis] 가 만든다. */
    val startMs: Long,
    val endMs: Long,
    val isFinal: Boolean,
    val confidence: Double?,
    val language: String?,
    /** 위 필드에 없는 업체 필드(화자 등). 읽지도 쓰지도 않고, 발화 행 `tokens` 에 다른 필드와 같은 층으로 남기기만 한다. */
    @get:JsonAnyGetter val extra: Map<String, Any?> = emptyMap(),
) {
    /** 발화가 여기서 끝났다. 텍스트에 안 넣는다. */
    val isEndMarker: Boolean get() = text == END_MARKER

    /** `finalize` 가 확정한 자리. */
    val isFinalizeMarker: Boolean get() = text == FINALIZE_MARKER

    val isMarker: Boolean get() = isEndMarker || isFinalizeMarker

    /** [streamId] 를 [extra] 에 남긴 사본. 업체의 화자 번호처럼 스트림마다 새로 매기는 값을 스트림끼리 가르려고 쓴다. */
    fun inStream(streamId: String): TranscriptToken = copy(extra = extra + (STREAM to streamId))

    /** 스트림 시각을 회의 축으로 옮긴 사본. 끝은 배타적이라 마지막 1ms 가 속한 구간으로 되짚는다. 표시는 그대로다. */
    fun onMeetingAxis(toMeetingMs: (Long) -> Long): TranscriptToken {
        if (isMarker) return this
        val start = toMeetingMs(startMs)
        val end = if (endMs > startMs) maxOf(start, toMeetingMs(endMs - 1) + 1) else start
        return copy(startMs = start, endMs = end)
    }

    companion object {
        const val END_MARKER = "<end>"
        const val FINALIZE_MARKER = "<fin>"

        /**
         * 길이 상한으로 쪼갠 행의 마지막 토큰에 [extra] 로 남기는 키. 발화 끝 표시가 아니라 우리가 자른 자리라는 뜻이다.
         * 저장된 행만 남는 폴백(옛 서버가 자른 자리를 못 남겼다)이 그 행의 끝을 발화 끝으로 오인하지 않게 한다.
         */
        const val CUT_BY_LENGTH = "cutByLength"

        /** 이 토큰을 낸 업체 스트림. 다시 연결할 때마다 바뀐다(APP-1499). */
        const val STREAM = "stream"

        /**
         * 저장된 토큰의 회의 축 시각. [startMs]·[endMs] 는 스트림 시계라 스트림이 바뀌면 회의 시각과 어긋나서, 저장할 때 발화의
         * 회의 축 시각을 같이 남긴다(APP-1499). 표시 토큰에는 없다.
         */
        const val MEETING_START_MS = "meetingStartMs"
        const val MEETING_END_MS = "meetingEndMs"
    }
}
