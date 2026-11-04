package com.heymoa.transcription.domain

/**
 * 토큰을 모아 발화로 만든다.
 *
 * 순수 클래스다 — DB 도 소켓도 시계도 모른다. 발화를 묶는 판단이 전부 여기 있다.
 *
 * 상태가 둘뿐이다.
 *
 * ```
 * confirmed : 확정 토큰 목록   (누적)
 * partial   : 비확정 토큰 목록 (통째로 교체)
 *
 * 화면으로 나가는 것 = confirmed + partial
 * 발화 끝 표시가 오면 = confirmed 를 한 행으로 내고 둘 다 비운다
 * 확정이 [maxUtteranceMs] 를 넘으면 = 끝 표시가 없어도 앞부분을 한 행으로 내고 뒤는 남긴다
 * ```
 *
 * 비확정을 저장하지 않는 이유는 값이 바뀔 때마다 UPDATE 가 나가고 어느 것도 최종이
 * 아니기 때문이다. `is_final` 과 `<end>` 가 다른 질문인 것은 [TranscriptToken] 에 있다.
 *
 * 업체는 침묵이 아니라 의미로 끊어서 쉬지 않고 말하면 `<end>` 가 안 온다. 그대로 두면 확정 토큰이 메모리에만 계속 쌓여 한 발화가
 * 수 분에 이르고(실측 최장 579초), 서버가 죽으면 그만큼이 DB 에 없다. 그래서 길이는 여기서 막는다. 모든 [accept] 가 끝나면
 * 확정은 늘 [maxUtteranceMs] 이하이므로 [drain]·[cutBeforeLastWord] 는 길이를 따로 보지 않는다.
 */
class UtteranceAccumulator(
    /** 확정 토큰이 덮는 시간(스트림 시계 ms)이 이를 넘으면 쪼갠다. 0 이하면 끈다. */
    private val maxUtteranceMs: Long = 0,
) {
    data class Utterance(
        val text: String,
        /** 회의 축. 첫 토큰의 시작을 스트림 시계로 옮긴 값이다. */
        val startedAtMs: Long,
        val endedAtMs: Long,
        /** 토큰 원본. 단어별 시각이 남아 있어야 나중에 행을 쪼갤 수 있다. */
        val tokens: List<TranscriptToken>,
        /** [tokens] 와 같은 순서로, 토큰마다 회의 축 시각. */
        val spans: List<Span>,
        /**
         * 발화 끝 표시가 아니라 길이 상한으로 낸 앞부분이다. 말이 끝난 자리가 아니라 우리가 자른 자리라서, 이 행이 저장되는 시각은
         * 끝난 시각보다 한참 늦다 — 발화 끝에서 저장까지를 재는 지표에 넣으면 지연이 부풀어 보인다.
         */
        val cutByLength: Boolean = false,
    ) {
        /** 발화 행에 저장할 토큰. 표시가 아닌 토큰마다 [spans] 의 회의 축 시각을 덧붙인다. */
        fun tokensForStorage(): List<TranscriptToken> = tokens.zip(spans) { token, span ->
            if (token.isMarker) {
                token
            } else {
                token.copy(
                    extra = token.extra +
                        mapOf(
                            TranscriptToken.MEETING_START_MS to span.startedAtMs,
                            TranscriptToken.MEETING_END_MS to span.endedAtMs,
                        ),
                )
            }
        }

        /**
         * [covered] 안에서 시작하는 말을 뺀다. 다 빠지면 `null`. 같은 세션의 발화는 시간이 안 겹치므로 겹친 말은
         * 다른 부착이 같은 소리를 먼저 저장한 것이다.
         */
        fun outside(covered: List<LongRange>): Utterance? {
            val keep = spans.indices.filter { i -> covered.none { spans[i].startedAtMs in it } }
            if (keep.size == tokens.size) return this
            // 표시는 마지막 토큰에 있다. 그 토큰이 빠지면 남은 마지막 토큰으로 옮긴다 — 안 그러면 저장된 행이 표시를 잃어 폴백이 발화 끝으로 본다
            val kept = keep.map(tokens::get).let { if (cutByLength) markedCutByLength(it) else it }
            val text = kept.joinToString("") { it.text }.trim()
            if (text.isEmpty()) return null
            return Utterance(
                text = text,
                startedAtMs = spans[keep.first()].startedAtMs,
                endedAtMs = if (keep.last() == tokens.lastIndex) endedAtMs else spans[keep.last()].endedAtMs,
                tokens = kept,
                spans = keep.map(spans::get),
                cutByLength = cutByLength,
            )
        }
    }

    data class Span(val startedAtMs: Long, val endedAtMs: Long)

    data class AcceptResult(
        /**
         * 지금 화면에 보여야 하는 것을 두 토막으로 낸다.
         *
         * 문자열 하나로 합쳐 내면 경계가 이 클래스 밖으로 못 나가, 화면이 이미 굳은 앞부분까지
         * 통째로 옅게 그리고 읽는 사람은 안 바뀔 말을 계속 기다린다.
         *
         * 자를 위치를 정수로 내지 않는다 — 인덱스는 한 칸만 어긋나도 한글 음절을 가르고
         * 그 사고는 화면에서 조용하다. 이어 붙이면 곧 전체다.
         */
        val confirmedText: String,
        /** 다음 응답이 통째로 갈아치운다. 앞에 붙는 공백은 어절 경계라 안 지운다. */
        val pendingText: String,
        /**
         * 이 응답에서 끝난 발화들. 없으면 빈 목록이다.
         *
         * 목록인 이유는 한 응답에 발화 끝 표시가 둘 이상 오기 때문이다. 두 사람이 거의
         * 동시에 말을 맺으면 그렇게 온다 — 한 사람이 문장을 끝내고 다른 사람이 곧바로
         * 「네」로 받는, 회의에서 가장 흔한 장면이다. 하나만 담으면 뒤엣것이 앞엣것을 덮어
         * 내용을 버리고 맞장구만 남는다. 길이 상한으로 쪼갠 앞부분들도 시간 순으로 여기 들어간다.
         */
        val completed: List<Utterance>,
        /**
         * 발화 끝 표시에서 버린 비확정 토큰 수.
         *
         * 낼 발화가 없는데 비확정만 버린 경우만 센다. 발화가 나왔다면 그 말은 같은
         * 응답에서 확정으로 다시 와 저장됐으므로 잃은 것이 아니다 — 그것까지 세면 정상
         * 전이가 전부 유실로 신고되고, 그러면 이 신호를 아무도 안 보게 된다.
         */
        val discardedPartials: Int = 0,
        /** [discardedPartials] 가 덮은 시간(회의 축 ms). 버린 것이 없으면 0. */
        val discardedPartialMs: Long = 0,
    )

    private val confirmed = mutableListOf<TranscriptToken>()
    private var partial: List<TranscriptToken> = emptyList()

    /**
     * [toMeetingMs] 는 그 스트림의 시각을 회의 축으로 옮긴다. 토큰의 `start_ms` 는 스트림마다 0부터이고,
     * 스트림에 보낸 조각이 캡처에서 끊겼으면 원점 하나를 더하는 것으로는 안 된다([StreamClock]).
     */
    fun accept(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long): AcceptResult {
        val completed = mutableListOf<Utterance>()
        var discarded = 0
        var discardedMs = 0L
        val nextPartial = mutableListOf<TranscriptToken>()

        for (token in tokens) {
            when {
                // 표시는 텍스트에도 토큰 원본에도 안 들어간다. 경계만 알린다
                token.isMarker -> {
                    val pending = partial.size
                    val pendingMs = partialSpanMs(toMeetingMs)
                    // 한 응답에 상한을 넘는 확정과 끝 표시가 같이 오면(배포 때 쥐고 있던 토큰을 풀 때) 끝 표시로 통째로 내기 전에 먼저 쪼갠다
                    val pieces = splitOverLength(toMeetingMs)
                    val utterance = take(toMeetingMs)
                    completed += pieces
                    // 낼 발화가 있으면 비확정이던 말은 같은 응답에서 확정으로 다시 와 있다. 유실은 낼 것이 없을 때만 센다
                    if (utterance != null) {
                        completed += utterance
                    } else if (pieces.isEmpty()) {
                        discarded += pending
                        discardedMs += pendingMs
                    }
                }

                token.isFinal -> confirmed += token

                else -> nextPartial += token
            }
        }
        completed += splitOverLength(toMeetingMs)

        // 통째로 교체한다. 다음 응답이 앞의 비확정을 무효로 만든다
        partial = nextPartial
        // 앞만 다듬는다. 끝의 공백은 뜻이 있다 — 아직 말이 이어지는 중이라는 표시라
        // 지우면 다음 토큰이 앞말에 붙어 보인다. 저장할 때는 그때 한 번 더 다듬는다.
        // 첫머리를 쥔 쪽만 턴다. 이어 붙인 것을 한 번 trimStart 한 것과 결과가 같아야
        // 하므로, 확정이 비어 있을 때만 비확정의 앞 공백을 턴다. 둘 다 털면 어절 경계가
        // 사라져 확정된 마지막 단어에 다음 단어가 붙는다.
        val confirmedText = confirmed.joinToString("") { it.text }.trimStart()
        val rawPending = partial.joinToString("") { it.text }
        val pendingText = if (confirmedText.isEmpty()) rawPending.trimStart() else rawPending
        return AcceptResult(confirmedText, pendingText, completed, discarded, discardedMs)
    }

    /** 확정 전 토큰이 덮은 시간. 끝은 [take] 와 같이 마지막 1ms 가 속한 구간으로 되짚는다. */
    private fun partialSpanMs(toMeetingMs: (Long) -> Long): Long {
        val words = partial.filterNot { it.isMarker }
        if (words.isEmpty()) return 0
        val start = toMeetingMs(words.minOf { it.startMs })
        val endMs = words.maxOf { it.endMs }
        val end = if (endMs > words.minOf { it.startMs }) toMeetingMs(endMs - 1) + 1 else start
        return maxOf(0L, end - start)
    }

    /**
     * 남은 확정 토큰을 발화로 낸다. 스트림이 끝날 때 버리지 않는다 — 발화 끝 표시 없이
     * 끊기면 그 발화가 사라진다.
     */
    fun drain(toMeetingMs: (Long) -> Long): Utterance? = take(toMeetingMs)

    /** 아직 확정 전인 말이 시작한 자리(회의 축). 없으면 null. */
    fun unconfirmedFromMs(toMeetingMs: (Long) -> Long): Long? =
        partial.filterNot { it.isMarker }.minOfOrNull { toMeetingMs(it.startMs) }

    /**
     * 확정된 말의 마지막 어절 앞에서 자른다. 그 앞은 발화로 내고, 어절 시작을 회의 축으로 돌려준 뒤 둘 다 비운다.
     * 발화 끝 표시 없이 상한에서 넘기는 옛 스트림이 부른다 — 마지막 어절이 끝났는지 모르므로 새 스트림이 다시 적는다.
     * 어절이 하나면 발화 없이 그 시작에서, 확정된 말이 없으면 자를 자리 없이(`null`) 비운다.
     *
     * 마지막 어절이 [notBeforeMs](새 스트림이 듣기 시작한 자리)보다 앞이면 새 스트림이 못 적으므로 다 내고 그 끝에서 자른다.
     */
    fun cutBeforeLastWord(toMeetingMs: (Long) -> Long, notBeforeMs: Long): Pair<Utterance?, Long?> {
        if (confirmed.isEmpty()) {
            partial = emptyList()
            return null to null
        }
        val lastWord = confirmed.indexOfLast { it.text.startsWith(" ") }.coerceAtLeast(0)
        val cutMs = toMeetingMs(confirmed[lastWord].startMs)
        if (cutMs < notBeforeMs) {
            val utterance = take(toMeetingMs)
            return utterance to utterance?.endedAtMs
        }
        val kept = confirmed.subList(0, lastWord).toList()
        confirmed.clear()
        confirmed += kept
        val utterance = take(toMeetingMs)
        confirmed.clear()
        partial = emptyList()
        return utterance to cutMs
    }

    /**
     * 확정이 [maxUtteranceMs] 를 넘는 동안 앞부분을 발화로 낸다. 뒤는 확정으로 남아 이어서 쌓인다. 비확정은 건드리지 않는다.
     * 토큰이 하나뿐이면 자를 자리가 없어 그대로 둔다.
     *
     * 앞 조각의 끝은 뒤 조각의 첫 토큰 시작을 넘지 않게 자른다. 업체의 토큰 시각이 이웃과 겹치면 저장할 때 같은 세션에서 먼저
     * 저장된 구간 안에서 시작하는 토큰을 다른 부착의 중복으로 보고 지우기 때문이다(`PersistTranscriptSegmentHandler`).
     * 앞 조각의 마지막 토큰에는 [TranscriptToken.CUT_BY_LENGTH] 를 남긴다.
     */
    private fun splitOverLength(toMeetingMs: (Long) -> Long): List<Utterance> {
        if (maxUtteranceMs <= 0) return emptyList()
        val pieces = mutableListOf<Utterance>()
        while (confirmed.isNotEmpty() && confirmed.last().endMs - confirmed.first().startMs > maxUtteranceMs) {
            val cut = lengthCutIndex() ?: break
            val nextStartMs = confirmed[cut].startMs
            val head = confirmed.subList(0, cut).toList()
            confirmed.subList(0, cut).clear()
            build(markedCutByLength(head), toMeetingMs, cutByLength = true, nextStartMs = nextStartMs)
                ?.let(pieces::add)
        }
        return pieces
    }

    /**
     * 뒤 조각의 첫 토큰이 될 자리. 앞 조각이 상한 안이고 너무 짧지 않은 어절 시작 중에서, 앞 토큰이 문장부호로 끝난 곳을 먼저,
     * 그다음 두 토큰 사이 쉼이 가장 긴 곳을, 같으면 더 뒤를 고른다. 사람이 말을 쉬는 곳이 가장 덜 어색하게 갈린다.
     *
     * 앞 조각이 상한의 절반 이상인 자리를 먼저 보고, 없으면 4분의 1, 그래도 없으면 아무 어절이나, 어절이 하나도 없으면(공백 없는 말)
     * 아무 토큰 경계나 쓴다 — 길이 상한은 [accept] 가 끝난 뒤 늘 지켜져야 하기 때문이다.
     * 첫 토큰 하나가 상한보다 길면 후보가 하나도 없다. 그 토큰만 내고 다음부터 다시 센다 — 안 그러면 그 토큰이 맨 앞에 있는 한
     * 뒤에 오는 말이 영영 안 쪼개진다.
     */
    private fun lengthCutIndex(): Int? {
        val first = confirmed.first().startMs
        fun frontMs(index: Int) = confirmed[index - 1].endMs - first

        val inLimit = (1 until confirmed.size).filter { frontMs(it) <= maxUtteranceMs }
        val words = inLimit.filter { confirmed[it].text.startsWith(" ") }
        val pool = words.filter { frontMs(it) >= maxUtteranceMs / 2 }
            .ifEmpty { words.filter { frontMs(it) >= maxUtteranceMs / 4 } }
            .ifEmpty { words }
            .ifEmpty { inLimit }
        val best = pool.maxWithOrNull(
            compareBy(
                { endsSentence(confirmed[it - 1]) },
                { confirmed[it].startMs - confirmed[it - 1].endMs },
                { it },
            ),
        )
        return best ?: 1.takeIf { confirmed.size > 1 }
    }

    private fun endsSentence(token: TranscriptToken): Boolean = token.text.trimEnd().lastOrNull() in SENTENCE_END

    /** 남은 확정을 다 내고 둘 다 비운다. */
    private fun take(toMeetingMs: (Long) -> Long): Utterance? {
        val tokens = confirmed.toList()
        confirmed.clear()
        partial = emptyList()
        return build(tokens, toMeetingMs)
    }

    /**
     * 회의 축으로는 여기서 옮긴다. 토큰을 받을 때 옮기면 같은 토큰이 스트림이 바뀐 뒤
     * 다시 계산될 여지가 생긴다 — 낼 때 한 번만 옮긴다.
     */
    private fun build(
        tokens: List<TranscriptToken>,
        toMeetingMs: (Long) -> Long,
        cutByLength: Boolean = false,
        /** 이 발화 바로 뒤에 이어질 토큰의 시작(스트림 시계). 발화의 끝이 그것을 넘지 않게 한다. */
        nextStartMs: Long? = null,
    ): Utterance? {
        val text = tokens.joinToString("") { it.text }.trim()
        if (tokens.isEmpty() || text.isEmpty()) return null
        val startMs = tokens.first().startMs
        val endMs = tokens.last().endMs
        val startedAtMs = toMeetingMs(startMs)
        // 끝은 배타적이라 마지막 1ms 가 속한 구간으로 되짚는다. 끝 자체를 되짚으면 캡처 구멍 바로 앞에서 끝난 말이
        // 구멍 뒤 닻에 붙어 구멍 길이만큼 늘어난다
        val ownEndedAtMs = if (endMs > startMs) maxOf(startedAtMs, toMeetingMs(endMs - 1) + 1) else startedAtMs
        return Utterance(
            text = text,
            startedAtMs = startedAtMs,
            endedAtMs = nextStartMs?.let { minOf(ownEndedAtMs, maxOf(startedAtMs, toMeetingMs(it))) } ?: ownEndedAtMs,
            tokens = tokens,
            spans = tokens.map { token -> token.onMeetingAxis(toMeetingMs).let { Span(it.startMs, it.endMs) } },
            cutByLength = cutByLength,
        )
    }

    private companion object {
        val SENTENCE_END = setOf('.', '?', '!', '。', '？', '！')
    }
}

/** 마지막 토큰에 [TranscriptToken.CUT_BY_LENGTH] 를 더한 사본. 이미 있으면 그대로다. */
private fun markedCutByLength(tokens: List<TranscriptToken>): List<TranscriptToken> {
    val last = tokens.lastOrNull() ?: return tokens
    return tokens.dropLast(1) + last.copy(extra = last.extra + (TranscriptToken.CUT_BY_LENGTH to true))
}
