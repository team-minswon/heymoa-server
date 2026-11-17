package com.heymoa.transcription.domain

/** 업체는 침묵이 아니라 의미로 끊어서 쉬지 않고 말하면 `<end>` 가 안 옵니다. 그래서 길이 상한([maxUtteranceMs])으로 쪼갭니다. */
class UtteranceAccumulator(private val maxUtteranceMs: Long = 0) {
    data class Utterance(
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val tokens: List<TranscriptToken>,
        val spans: List<Span>,
        val cutByLength: Boolean = false,
    ) {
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

        fun outside(covered: List<LongRange>): Utterance? {
            val keep = spans.indices.filter { i -> covered.none { spans[i].startedAtMs in it } }
            if (keep.size == tokens.size) return this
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
        val confirmedText: String,
        val pendingText: String,
        val completed: List<Utterance>,
        val discardedPartials: Int = 0,
        val discardedPartialMs: Long = 0,
    )

    private val confirmed = mutableListOf<TranscriptToken>()
    private var partial: List<TranscriptToken> = emptyList()

    fun accept(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long): AcceptResult {
        val completed = mutableListOf<Utterance>()
        var discarded = 0
        var discardedMs = 0L
        val nextPartial = mutableListOf<TranscriptToken>()

        for (token in tokens) {
            when {
                token.isMarker -> {
                    val pending = partial.size
                    val pendingMs = partialSpanMs(toMeetingMs)
                    val pieces = splitOverLength(toMeetingMs)
                    val utterance = take(toMeetingMs)
                    completed += pieces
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

        partial = nextPartial
        val confirmedText = confirmed.joinToString("") { it.text }.trimStart()
        val rawPending = partial.joinToString("") { it.text }
        val pendingText = if (confirmedText.isEmpty()) rawPending.trimStart() else rawPending
        return AcceptResult(confirmedText, pendingText, completed, discarded, discardedMs)
    }

    private fun partialSpanMs(toMeetingMs: (Long) -> Long): Long {
        val words = partial.filterNot { it.isMarker }
        if (words.isEmpty()) return 0
        val start = toMeetingMs(words.minOf { it.startMs })
        val endMs = words.maxOf { it.endMs }
        val end = if (endMs > words.minOf { it.startMs }) toMeetingMs(endMs - 1) + 1 else start
        return maxOf(0L, end - start)
    }

    fun drain(toMeetingMs: (Long) -> Long): Utterance? = take(toMeetingMs)

    fun unconfirmedFromMs(toMeetingMs: (Long) -> Long): Long? =
        partial.filterNot { it.isMarker }.minOfOrNull { toMeetingMs(it.startMs) }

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

    private fun take(toMeetingMs: (Long) -> Long): Utterance? {
        val tokens = confirmed.toList()
        confirmed.clear()
        partial = emptyList()
        return build(tokens, toMeetingMs)
    }

    private fun build(
        tokens: List<TranscriptToken>,
        toMeetingMs: (Long) -> Long,
        cutByLength: Boolean = false,
        nextStartMs: Long? = null,
    ): Utterance? {
        val text = tokens.joinToString("") { it.text }.trim()
        if (tokens.isEmpty() || text.isEmpty()) return null
        val startMs = tokens.first().startMs
        val endMs = tokens.last().endMs
        val startedAtMs = toMeetingMs(startMs)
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

private fun markedCutByLength(tokens: List<TranscriptToken>): List<TranscriptToken> {
    val last = tokens.lastOrNull() ?: return tokens
    return tokens.dropLast(1) + last.copy(extra = last.extra + (TranscriptToken.CUT_BY_LENGTH to true))
}
