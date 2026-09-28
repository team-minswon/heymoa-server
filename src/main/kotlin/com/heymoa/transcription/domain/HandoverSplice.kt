package com.heymoa.transcription.domain

import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent.Token
import kotlin.math.abs

/**
 * 두 스트림 겹치기(APP-728)의 이음매. 넘기는 동안 옛·새 스트림이 같은 소리를 함께 듣고, 옛 스트림이 [cutMs](회의 축)에서
 * 자르며 그때까지 낸 끝 글자가 [tail] 이다. 새 스트림의 확정 토큰 중 **어디부터 낼지**만 정한다.
 *
 * 시각만으로는 못 자른다. 같은 음절을 새 스트림이 옛 스트림보다 60~400ms 늦게 찍어, 옛 스트림이 [cutMs] 앞에 맺은 끝
 * 음절이 새 스트림에서는 [cutMs] 뒤로 간다 — 진짜 업체 흉내에서 시각 규칙만으로는 합성 원고 12곳 중 11곳이 겹쳤다.
 * 그래서 차례로 본다.
 *
 * 1. **글자 맞춤** — [tail] 의 끝(3자 이상, 발화 가운데서 잘랐으면 2자 이상)을 [cutMs] ±1.5초에 시작한 새 토큰에서 토큰 경계에
 *    맞춰 찾고 그 뒤부터. 같은 말이 되풀이되면 [cutMs] 앞에 시작한 것 중 [cutMs] 에 가장 가까이 끝난 것 — 넘긴 말은 [cutMs] 뒤에
 *    시작한다. 그런 것이 없으면(옛 끝 글자가 밀려 찍혔다) 가장 앞의 것.
 * 2. **발화 끝** — 새 스트림의 `<end>` 가 [cutMs] ±0.6초 안에 있으면 그 뒤부터. 옛 스트림이 발화 끝에서 잘랐으면([atEnd]) 그
 *    발화가 [cutMs] 앞에 시작했거나 [tail] 끝과 같은 말(밀려 찍힌 짧은 옛 끝 발화)일 때 — 옛 스트림이 다 냈다. 발화 가운데서
 *    잘랐으면(상한·마무리) 둘 다일 때만이다. 자른 자리를 가로지른 발화의 뒤쪽과 자른 자리 뒤에 시작한 말은 같은 말이어도 넘긴 말이다.
 * 3. **시각** — [cutMs] 뒤에 시작한 첫 토큰부터.
 *
 * 새 스트림이 [cutMs] 뒤 소리부터 들었으면([heardFromMs]) 겹친 말이 있을 수 없어 아무것도 떼지 않는다(**뒤**) — 옛 web 은 옛 소켓을
 * 곧바로 닫아 새 스트림이 자른 자리 뒤부터 듣는다. 그때 곧바로 다시 한 같은 말을 글자로 떼면 새 말을 잃는다.
 *
 * 2·3 이면 [tail] 끝과 겹치는 머리(2자 이상, [cutMs] 1초 안)를 뗀다. 끝으로 앞머리에 남은 문장부호·표시를 버린다.
 *
 * [tokens] 는 확정 토큰과 `<end>` 표시를 받은 순서대로, 시각은 회의 축이다. 표시의 자리는 바로 앞 확정 토큰의 끝이다.
 */
object HandoverSplice {
    enum class Rule { ALIGN, END, TIME, AFTER }

    data class Result(val startIndex: Int, val rule: Rule)

    const val ALIGN_WINDOW_MS = 1_500L
    private const val END_WINDOW_MS = 600L
    private const val DEDUPE_WINDOW_MS = 1_000L
    private const val TAIL_CHARS = 12
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]")

    fun normalize(text: String) = NOT_WORD.replace(text, "")

    /**
     * 새 스트림이 이음매가 걸린 구간을 다 확정했다 — [cutMs] +1.5초 뒤에 시작한 확정 토큰이나, [cutMs] 뒤에 맺은 발화 끝이 왔다.
     * 확정은 순서대로 오므로 그 앞은 더 안 바뀐다. 흉내 157곳에서 여기서 이은 자리가 모든 토큰을 보고 고른 자리와 모두 같았고,
     * 옛 스트림이 자른 뒤 여기까지 중앙값 0.1초, p90 5.0초, 최대 9.0초였다.
     */
    fun settled(tokens: List<Token>, cutMs: Long): Boolean {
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
        tokens: List<Token>,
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
        // 글자 맞춤은 끝 글자를 이미 건넜다. 또 떼면 되풀이한 말(「50회, 50회면」)의 뒤엣것을 잃는다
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

    private fun skipLeading(tokens: List<Token>, from: Int): Int {
        var index = from
        while (index < tokens.size && (tokens[index].isMarker || normalize(tokens[index].text).isEmpty())) index++
        return index
    }

    private fun align(tokens: List<Token>, cutMs: Long, tailChars: String, minLength: Int): Int? {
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

    private fun afterEnd(tokens: List<Token>, cutMs: Long, tailChars: String, atEnd: Boolean): Int? {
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

    private fun dedupe(tokens: List<Token>, start: Int, cutMs: Long, tailChars: String): Int {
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
