package com.heymoa.transcription.domain

/**
 * 화면에 보일 전사 공백 (D-15). 기록([TranscriptGap])에서 **저장된 발화가 덮는 부분을 뺀다.**
 *
 * 기록의 경계는 업체의 마지막 응답이 온 순간으로 잰 것이라 앞뒤 수 초 틀린다. 말이 남은 자리에 「받아쓰지 못했어요」를
 * 그리면 거짓이 된다. 종류가 달라 겹친 기록은 합치지 않는다 — [AudioGaps] 처럼 합치는 것은 화면의 몫이다.
 */
object TranscriptGaps {
    data class Gap(val gapId: String, val kind: TranscriptGap.Kind, val startedAtMs: Long, val endedAtMs: Long)

    /** [spoken] 은 저장된 발화의 회의 축 구간 `(시작, 끝)`. */
    fun visible(gaps: List<TranscriptGap>, spoken: List<Pair<Long, Long>>): List<Gap> {
        val speech = spoken.sortedBy { it.first }
        return gaps.flatMap { gap -> uncovered(gap, speech) }
            .sortedWith(compareBy({ it.startedAtMs }, { it.gapId }))
    }

    private fun uncovered(gap: TranscriptGap, speech: List<Pair<Long, Long>>): List<Gap> {
        val pieces = mutableListOf<Pair<Long, Long>>()
        var cursor = gap.startedAtMs
        for ((start, end) in speech) {
            // 업체로 안 간 소리는 들을 수 없었다. 그 구간을 한 발화가 걸쳐 덮으면 업체가 앞뒤 말을 이어 붙인 것이다
            if (gap.kind != TranscriptGap.Kind.UNANSWERED && start < gap.startedAtMs && end > gap.endedAtMs) continue
            if (start >= gap.endedAtMs) break
            if (end <= cursor) continue
            if (start > cursor) pieces += cursor to start
            cursor = maxOf(cursor, end)
        }
        if (cursor < gap.endedAtMs) pieces += cursor to gap.endedAtMs
        // ponytail: 1초 미만은 발화 사이 쉼으로 본다. 진짜 짧은 공백도 같이 숨는다 — 운영에서 틀리면 값만 고친다
        return pieces.filter { (start, end) -> end - start >= MIN_VISIBLE_MS }.map { (start, end) ->
            Gap(gapId(gap, start), gap.kind, start, end)
        }
    }

    /** [AudioGaps] 처럼 결정적으로 만든다. 같은 세션·부착·종류의 기록은 이어지면 한 행이라 시작이 겹치지 않는다. */
    private fun gapId(gap: TranscriptGap, startMs: Long): String =
        "t${gap.kind.name.lowercase().first()}-${gap.transcriptionSessionId}-${gap.epoch}-$startMs"

    private const val MIN_VISIBLE_MS = 1_000L
}
