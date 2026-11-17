package com.heymoa.transcription.domain

import kotlin.math.abs

/** 시각만으로는 못 자릅니다. 업체는 같은 음절을 새 스트림에서 옛 스트림보다 60~400ms 늦게 찍습니다. */
object HandoverSplice {
    enum class Rule { ALIGN, END, TIME, AFTER }

    data class Result(val startIndex: Int, val rule: Rule)

    const val ALIGN_WINDOW_MS = 1_500L
    private const val END_WINDOW_MS = 600L
    private const val DEDUPE_WINDOW_MS = 1_000L
    private const val TAIL_CHARS = 12
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]")

    fun normalize(text: String) = NOT_WORD.replace(text, "")

    fun settled(tokens: List<TranscriptToken>, cutMs: Long): Boolean {
        var lastEndMs = Long.MIN_VALUE
        for (token in tokens) {
            if (token.isMarker) {
                if (token.isEndMarker && lastEndMs >= cutMs) return true
                continue
            }
            if (token.startMs > cutMs + ALIGN_WINDOW_MS) return true
            lastEndMs = token.endMs
        }
        return false
    }

    fun startIndex(
        tokens: List<TranscriptToken>,
        cutMs: Long,
        tail: String,
        atEnd: Boolean,
        heardFromMs: Long = Long.MIN_VALUE,
    ): Result {
        if (heardFromMs >= cutMs) return Result(skipLeading(tokens, 0), Rule.AFTER)
        val tailChars = normalize(tail).takeLast(TAIL_CHARS)
        val (start, rule) = align(tokens, cutMs, tailChars, minLength = if (atEnd) 3 else 2)?.let { it to Rule.ALIGN }
            ?: afterEnd(tokens, cutMs, tailChars, atEnd)?.let { it to Rule.END }
            ?: (tokens.indexOfFirst { !it.isMarker && it.startMs >= cutMs }.takeIf { it >= 0 } ?: tokens.size) to
            Rule.TIME
        return Result(
            skipLeading(
                tokens,
                if (rule ==
                    Rule.ALIGN
                ) {
                    start
                } else {
                    dedupe(tokens, start, cutMs, tailChars)
                },
            ),
            rule,
        )
    }

    private fun skipLeading(tokens: List<TranscriptToken>, from: Int): Int {
        var index = from
        while (index < tokens.size && (tokens[index].isMarker || normalize(tokens[index].text).isEmpty())) index++
        return index
    }

    private fun align(tokens: List<TranscriptToken>, cutMs: Long, tailChars: String, minLength: Int): Int? {
        val owners = ArrayList<Int>()
        val text = StringBuilder()
        tokens.forEachIndexed { index, token ->
            val outside = abs(token.startMs - cutMs) > ALIGN_WINDOW_MS && abs(token.endMs - cutMs) > ALIGN_WINDOW_MS
            if (token.isMarker || outside) return@forEachIndexed
            normalize(token.text).forEach {
                text.append(it)
                owners += index
            }
        }
        for (length in tailChars.length downTo minLength) {
            val suffix = tailChars.takeLast(length)
            val hits = ArrayList<Int>()
            var at = text.indexOf(suffix)
            while (at >= 0) {
                val end = at + length
                if (end == owners.size || owners[end] != owners[end - 1]) hits += owners[end - 1]
                at = text.indexOf(suffix, at + 1)
            }
            val beforeCut = hits.filter { tokens[it].startMs < cutMs }
            (beforeCut.minByOrNull { abs(tokens[it].endMs - cutMs) } ?: hits.minOrNull())?.let { return it + 1 }
        }
        return null
    }

    private fun afterEnd(tokens: List<TranscriptToken>, cutMs: Long, tailChars: String, atEnd: Boolean): Int? {
        var lastEndMs: Long? = null
        var startMs: Long? = null
        val text = StringBuilder()
        var best: Pair<Long, Int>? = null
        tokens.forEachIndexed { index, token ->
            if (!token.isMarker) {
                if (startMs == null) startMs = token.startMs
                text.append(normalize(token.text))
                lastEndMs = token.endMs
                return@forEachIndexed
            }
            val at = lastEndMs
            val startedBefore = startMs?.let { it < cutMs } == true
            val tailAgain = text.isNotEmpty() && tailChars.endsWith(text)
            val sameAsTail = if (atEnd) startedBefore || tailAgain else startedBefore && tailAgain
            startMs = null
            text.setLength(0)
            if (at == null || !token.isEndMarker || !sameAsTail) return@forEachIndexed
            val distance = abs(at - cutMs)
            if (distance <= END_WINDOW_MS && (best == null || distance < best!!.first)) best = distance to index + 1
        }
        return best?.second
    }

    private fun dedupe(tokens: List<TranscriptToken>, start: Int, cutMs: Long, tailChars: String): Int {
        var head = ""
        var best = start
        for (index in start until tokens.size) {
            val token = tokens[index]
            if (token.isMarker) continue
            if (token.startMs >= cutMs + DEDUPE_WINDOW_MS || head.length > tailChars.length) break
            head += normalize(token.text)
            if (head.length >= 2 && tailChars.endsWith(head)) best = index + 1
        }
        return best
    }
}
