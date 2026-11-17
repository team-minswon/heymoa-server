package com.heymoa.transcription.domain

object TranscriptGaps {
    data class Gap(val gapId: String, val kind: TranscriptGap.Kind, val startedAtMs: Long, val endedAtMs: Long)

    fun visible(gaps: List<TranscriptGap>, spoken: List<Pair<Long, Long>>): List<Gap> {
        val speech = spoken.sortedBy { it.first }
        return gaps.flatMap { gap -> uncovered(gap, speech) }
            .sortedWith(compareBy({ it.startedAtMs }, { it.gapId }))
    }

    private fun uncovered(gap: TranscriptGap, speech: List<Pair<Long, Long>>): List<Gap> {
        val pieces = mutableListOf<Pair<Long, Long>>()
        var cursor = gap.startedAtMs
        for ((start, end) in speech) {
            if (gap.kind != TranscriptGap.Kind.UNANSWERED && start < gap.startedAtMs && end > gap.endedAtMs) continue
            if (start >= gap.endedAtMs) break
            if (end <= cursor) continue
            if (start > cursor) pieces += cursor to start
            cursor = maxOf(cursor, end)
        }
        if (cursor < gap.endedAtMs) pieces += cursor to gap.endedAtMs
        return pieces.filter { (start, end) -> end - start >= MIN_VISIBLE_MS }.map { (start, end) ->
            Gap(gapId(gap, start), gap.kind, start, end)
        }
    }

    private fun gapId(gap: TranscriptGap, startMs: Long): String =
        "t${gap.kind.name.lowercase().first()}-${gap.transcriptionSessionId}-${gap.epoch}-$startMs"

    private const val MIN_VISIBLE_MS = 1_000L
}
