package com.heymoa.transcription.domain

import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent.Token

/**
 * 토큰을 모아 **발화**로 만든다 (APP-417).
 *
 * **순수 클래스다** — DB 도 소켓도 시계도 모른다. 이 이슈의 판단이 전부 여기 있다.
 *
 * 상태가 둘뿐이다.
 *
 * ```
 * confirmed : 확정 토큰 목록   (누적)
 * partial   : 비확정 토큰 목록 (통째로 교체)
 *
 * 화면으로 나가는 것 = confirmed + partial
 * 발화 끝 표시가 오면 = confirmed 를 한 행으로 내고 둘 다 비운다
 * ```
 *
 * **비확정을 저장하지 않는 이유**는 값이 바뀔 때마다 UPDATE 가 나가고 어느 것도 최종이
 * 아니기 때문이다. `is_final`(이 토큰은 안 바뀐다)과 `<end>`(여기가 발화 끝이다)는
 * **다른 질문**이고, 같은 것으로 보면 저장 구조가 틀어진다.
 */
class UtteranceAccumulator {
    data class Utterance(
        val text: String,
        /** 회의 축. 첫 토큰의 시작에 스트림 원점을 더한 값이다. */
        val startedAtMs: Long,
        val endedAtMs: Long,
        /** 토큰 원본. 단어별 시각이 남아 있어야 나중에 행을 쪼갤 수 있다. */
        val tokens: List<Token>,
    )

    data class AcceptResult(
        /**
         * 지금 화면에 보여야 하는 것을 **두 토막으로** 낸다.
         *
         * 예전에는 둘을 이어 붙인 문자열 하나였다. 여기 안에서는 확정과 비확정이 갈려 있는데
         * 내보내는 순간 합쳐 버려서, **경계가 이 클래스 밖으로 못 나갔다.** 화면은 이미 굳은
         * 앞부분까지 통째로 옅게 그렸고, 읽는 사람은 안 바뀔 말을 계속 기다렸다.
         *
         * 자를 위치를 정수로 내지 않는다 — 인덱스는 한 칸만 어긋나도 한글 음절을 가르고
         * 그 사고는 화면에서 조용하다. 이어 붙이면 곧 전체다.
         */
        val confirmedText: String,
        /** 다음 응답이 **통째로** 갈아치운다. 앞에 붙는 공백은 어절 경계라 안 지운다. */
        val pendingText: String,
        /**
         * 이 응답에서 끝난 발화들. 없으면 빈 목록이다.
         *
         * **목록인 이유는 한 응답에 발화 끝 표시가 둘 이상 오기 때문이다.** 두 사람이 거의
         * 동시에 말을 맺으면 그렇게 온다 — 한 사람이 문장을 끝내고 다른 사람이 곧바로
         * 「네」로 받는, 회의에서 가장 흔한 장면이다.
         *
         * 예전에는 변수 하나에 담아 **뒤엣것이 앞엣것을 덮었다.** 남는 쪽이 맞장구라 내용을
         * 버리고 추임새를 남겼다. 2026-08-23 회의에서 6발화 약 25초가 그렇게 사라졌다
         * (APP-476).
         */
        val completed: List<Utterance>,
        /**
         * 발화 끝 표시에서 **버린 비확정 토큰 수.**
         *
         * **낼 발화가 없는데 비확정만 버린 경우만 센다.** 발화가 나왔다면 그 말은 같은
         * 응답에서 확정으로 다시 와 저장됐으므로 잃은 것이 아니다 — 그것까지 세면 정상
         * 전이가 전부 유실로 신고되고, 그러면 이 신호를 아무도 안 보게 된다.
         */
        val discardedPartials: Int = 0,
    )

    private val confirmed = mutableListOf<Token>()
    private var partial: List<Token> = emptyList()

    /**
     * [streamOriginMs] 는 **그 스트림이 회의 축 어디서 시작했는가**다. 토큰의 `start_ms` 는
     * 스트림마다 0부터라 이 값을 더해야 회의 축이 된다.
     */
    fun accept(tokens: List<Token>, streamOriginMs: Long): AcceptResult {
        val completed = mutableListOf<Utterance>()
        var discarded = 0
        val nextPartial = mutableListOf<Token>()

        for (token in tokens) {
            when {
                // 표시는 텍스트에도 토큰 원본에도 안 들어간다. 경계만 알린다
                token.isMarker -> {
                    val pending = partial.size
                    val utterance = take(streamOriginMs)
                    // **낼 발화가 있으면 잃은 것이 아니다.** 비확정이던 말은 업체가 같은
                    // 응답에서 확정으로 다시 보내 `confirmed` 에 들어와 있다 — 그것이
                    // 정상 전이다. 낼 것이 없는데 비확정만 버렸을 때가 진짜 유실이다.
                    //
                    // 앞서 세는 자리를 잘못 잡아 정상 전이를 유실로 신고했다.
                    if (utterance == null) discarded += pending else completed += utterance
                }

                token.isFinal -> confirmed += token

                else -> nextPartial += token
            }
        }

        // **통째로 교체한다.** 다음 응답이 앞의 비확정을 무효로 만든다
        partial = nextPartial
        // 앞만 다듬는다. **끝의 공백은 뜻이 있다** — 아직 말이 이어지는 중이라는 표시라
        // 지우면 다음 토큰이 앞말에 붙어 보인다. 저장할 때는 그때 한 번 더 다듬는다.
        //
        // **첫머리를 쥔 쪽만 턴다.** 이어 붙인 것을 한 번 trimStart 하던 것과 결과가 같아야
        // 하므로, 확정이 비어 있을 때만 비확정의 앞 공백을 턴다. 둘 다 털면 어절 경계가
        // 사라져 확정된 마지막 단어에 다음 단어가 붙는다.
        val confirmedText = confirmed.joinToString("") { it.text }.trimStart()
        val rawPending = partial.joinToString("") { it.text }
        val pendingText = if (confirmedText.isEmpty()) rawPending.trimStart() else rawPending
        return AcceptResult(confirmedText, pendingText, completed, discarded)
    }

    /**
     * 남은 확정 토큰을 발화로 낸다. **스트림이 끝날 때 버리지 않는다** — 발화 끝 표시 없이
     * 끊기면 그 발화가 사라진다.
     */
    fun drain(streamOriginMs: Long): Utterance? = take(streamOriginMs)

    /**
     * [streamOriginMs] 를 여기서 더한다. 토큰을 받을 때 더하면 같은 토큰이 원점이 바뀐 뒤
     * 다시 계산될 여지가 생긴다 — 낼 때 한 번만 더한다.
     */
    private fun take(streamOriginMs: Long): Utterance? {
        val text = confirmed.joinToString("") { it.text }.trim()
        if (confirmed.isEmpty() || text.isEmpty()) {
            confirmed.clear()
            partial = emptyList()
            return null
        }
        val utterance = Utterance(
            text = text,
            startedAtMs = streamOriginMs + confirmed.first().startMs,
            endedAtMs = streamOriginMs + confirmed.last().endMs,
            tokens = confirmed.toList(),
        )
        confirmed.clear()
        partial = emptyList()
        return utterance
    }
}
