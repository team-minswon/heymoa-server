package com.heymoa.diarization.domain

object SpeakerOverlap {
    fun winner(startedAtMs: Long, endedAtMs: Long, turns: List<Turn>): String? = byLabel(startedAtMs, endedAtMs, turns)
        .entries
        .minWithOrNull(
            compareByDescending<Map.Entry<String, Overlap>> { it.value.totalMs }
                .thenBy { it.value.earliestStartMs }
                .thenBy { it.key },
        )
        ?.key

    fun contested(startedAtMs: Long, endedAtMs: Long, turns: List<Turn>): Boolean =
        byLabel(startedAtMs, endedAtMs, turns).size > 1

    // 공급자가 프레임 하나(60ms)만 정렬해 준 발화는 끝이 가짜입니다. 겹침을 볼 때만 끝을 늘립니다.
    fun probeEnd(startedAtMs: Long, endedAtMs: Long, nextStartedAtMs: Long?): Long {
        if (endedAtMs - startedAtMs != PROVIDER_FRAME_MS) return endedAtMs
        val next = nextStartedAtMs ?: Long.MAX_VALUE
        return maxOf(endedAtMs, minOf(next, startedAtMs + COLLAPSED_PROBE_MS))
    }

    private const val PROVIDER_FRAME_MS = 60L

    private const val COLLAPSED_PROBE_MS = 500L

    private fun byLabel(startedAtMs: Long, endedAtMs: Long, turns: List<Turn>): Map<String, Overlap> {
        val overlaps = mutableMapOf<String, Overlap>()
        for (turn in turns) {
            val overlap = minOf(endedAtMs, turn.endedAtMs) - maxOf(startedAtMs, turn.startedAtMs)
            if (overlap <= 0) continue
            overlaps.merge(turn.speakerLabel, Overlap(overlap, turn.startedAtMs)) { old, new ->
                Overlap(old.totalMs + new.totalMs, minOf(old.earliestStartMs, new.earliestStartMs))
            }
        }
        return overlaps
    }

    private data class Overlap(val totalMs: Long, val earliestStartMs: Long)

    data class Turn(val speakerLabel: String, val startedAtMs: Long, val endedAtMs: Long)
}
