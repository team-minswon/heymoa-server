package com.heymoa.diarization.domain

/**
 * 발화 하나에 어느 화자를 붙일지 정한다 (APP-420). **순수하다** — DB 도 시계도 안 본다.
 *
 * ```
 * 전사 문장    ├──────────────────┤
 * 화자 A    ├────────┤
 * 화자 B              ├──────────────────┤
 *                     └── 겹침이 더 길다 → B
 * ```
 *
 * **같은 입력에 같은 결과가 나와야 한다.** 재실행이 다른 답을 내면 사람이 붙인 이름과
 * 어긋나고, 그 어긋남은 재현이 안 된다. 그래서 동점을 **세 번째까지** 정한다.
 */
object SpeakerOverlap {
    /**
     * @return 이긴 화자의 라벨. **겹치는 화자가 없으면 `null`** — 가까운 화자를 끌어오지
     *   않는다. 비어 있는 것이 틀린 이름보다 낫다.
     */
    fun winner(startedAtMs: Long, endedAtMs: Long, turns: List<Turn>): String? = byLabel(startedAtMs, endedAtMs, turns)
        .entries
        .minWithOrNull(
            // 합산 겹침 내림차순 → 가장 이른 turn 시작 오름차순 → 라벨 오름차순.
            // **세 번째까지 가면 반드시 하나로 결정된다** — 라벨이 유일하기 때문이다
            compareByDescending<Map.Entry<String, Overlap>> { it.value.totalMs }
                .thenBy { it.value.earliestStartMs }
                .thenBy { it.key },
        )
        ?.key

    /**
     * 이 발화가 **두 화자 이상과 겹쳤나.**
     *
     * 겹침을 계산할 때 같이 세면 공짜다. 이 비율이 크면 `transcript_segments.tokens` 의
     * 토큰별 시각으로 **발화를 쪼갤 근거**가 된다 — 지금은 이긴 쪽 하나만 붙고 진 쪽의
     * 말이 남의 이름 아래 남는다.
     */
    fun contested(startedAtMs: Long, endedAtMs: Long, turns: List<Turn>): Boolean =
        byLabel(startedAtMs, endedAtMs, turns).size > 1

    private fun byLabel(startedAtMs: Long, endedAtMs: Long, turns: List<Turn>): Map<String, Overlap> {
        val overlaps = mutableMapOf<String, Overlap>()
        for (turn in turns) {
            // **경계만 닿는 것은 겹침이 아니다.** 끝나는 순간과 시작하는 순간이 같은 것을
            // 겹침으로 세면 인접한 화자가 서로의 문장을 가져간다
            val overlap = minOf(endedAtMs, turn.endedAtMs) - maxOf(startedAtMs, turn.startedAtMs)
            if (overlap <= 0) continue
            overlaps.merge(turn.speakerLabel, Overlap(overlap, turn.startedAtMs)) { old, new ->
                Overlap(old.totalMs + new.totalMs, minOf(old.earliestStartMs, new.earliestStartMs))
            }
        }
        return overlaps
    }

    /** 화자 하나가 이 발화와 겹친 정도. */
    private data class Overlap(val totalMs: Long, val earliestStartMs: Long)

    /** 회의 축 좌표의 turn 하나. `diarization_turns` 행이 그대로 들어온다. */
    data class Turn(val speakerLabel: String, val startedAtMs: Long, val endedAtMs: Long)
}
