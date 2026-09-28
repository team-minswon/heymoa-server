package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.TranscriptionMetrics
import org.slf4j.LoggerFactory
import java.time.Duration
import kotlin.concurrent.withLock

/**
 * 앞 에포크가 두 스트림을 겹쳐서 넘긴 새 부착 쪽. 옛 스트림이 자를 때까지 새 스트림의 확정을 들고, 자른 자리를 알면
 * [HandoverSplice] 로 이음매를 찾아 그 뒤부터 발화로 넘긴다([HandoverSender] 가 짝이다).
 *
 * [held]·[cut]·[streamFromMs]·[streamOver]·[pending] 은 `branch.lock` 안에서만 만진다. 토큰 콜백과 스트림 끝 알림은 그 잠금 안에서
 * 오고, 지키는 스레드와 끝내는 길은 잠금을 잡고 들어온다. 공백은 따로 [pendingGaps] 로 잠근다 — 업체 갈래가 `branch.lock` 밖에서도
 * 공백을 알린다.
 */
internal class HandoverReceiver(
    private val attachment: TranscriptionAttachment,
    val fromEpoch: Int,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val metrics: TranscriptionMetrics,
    private val waits: TranscriptionWaits,
    /** 이 부착의 공백 기록. 이음매 뒤만 넘긴다. */
    private val recordGap: (TranscriptGap.Kind, Long, Long) -> Unit,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val sessionId = attachment.sessionId
    private val epoch = attachment.epoch
    private val lock = attachment.branch.lock

    private val held = ArrayList<TranscriptToken>()
    private var cut: HandoverCut? = null

    /** 이었다. 그 뒤 토큰은 곧바로 발화로 간다. */
    @Volatile
    var released = false
        private set

    /** 지금 스트림이 처음 답한 자리. 스트림이 끊기면 지운다. */
    private var streamFromMs: Long? = null

    /** 부착이 끝나 스트림이 더는 토큰을 안 낸다. */
    private var streamOver = false

    /** 마지막 응답의 확정 전 글자. 이을 때 같이 넘긴다 — 확정만 넘기면 이은 순간 화면에서 한 번 사라진다. */
    private var pending: List<TranscriptToken> = emptyList()

    /** 새 스트림이 문맥을 들은 뒤로 답한 끝(회의 축). 지키는 스레드가 세션 행에 알린다. */
    @Volatile
    private var heardMs: Long? = null

    /** 자른 자리를 알기 전에 온 공백. */
    private val pendingGaps = ArrayList<Triple<TranscriptGap.Kind, Long, Long>>()

    /** 공백을 이 자리 뒤만 남긴다. 자른 자리를 모른 채 거뒀으면 [Long.MIN_VALUE] 다. */
    @Volatile
    private var knownCutMs: Long? = null

    /**
     * 넘겨받는 동안 세션 행을 본다. 새 스트림이 들은 끝을 알리고, 옛 스트림이 자른 자리를 읽고, 든 것을 이을 수 있는지 본다. 부착이
     * 끝나도 자른 자리를 알 때까지는 계속한다 — 든 것은 옛 스트림이 낸 말과 겹쳐서 자른 자리 없이는 못 낸다.
     * [TranscriptionWaits.handoverHold] 까지 모르거나, 옛 서버가 살아 있다고 적기를 [TranscriptionWaits.handoverStall] 넘게 멈췄으면
     * 가장 늦게 저장된 발화를 자른 자리로 보고 이은 뒤 넘기기를 거둔다. 자른 자리를 안 뒤로도 그만큼 새 스트림이 이음매 너머를
     * 확정하지 않으면 그때 잇는다 — 들고 있는 동안은 이 부착을 겹쳐서 넘기지 못한다.
     */
    fun watch(): Thread = Thread.ofVirtual().name("transcription-handover-$sessionId").start {
        val deadline = System.nanoTime() + waits.handoverHold.toNanos()
        var settleBy: Long? = null
        var reportedHeardMs: Long? = null
        while (true) {
            if (lock.withLock { cut == null }) {
                runCatching { handoverHandler.handoverCut(sessionId, fromEpoch) }.getOrNull()?.let(::cutKnown)
            }
            val heardMs = heardMs
            if (heardMs != null && heardMs != reportedHeardMs && !attachment.isClaimed) {
                runCatching { handoverHandler.recordHandoverHeard(sessionId, fromEpoch, epoch, heardMs) }
                    .onSuccess { reportedHeardMs = heardMs }
            }
            val uncut = lock.withLock { cut == null }
            val fromStalledMs = if (uncut) {
                runCatching { handoverHandler.handoverFromStalledMs(sessionId, fromEpoch) }.getOrNull()
            } else {
                null
            }
            val (expired, fromDead) =
                holdVerdict(uncut, fromStalledMs, waits.handoverStall, pastDeadline = System.nanoTime() > deadline)
            if (expired && fromDead) {
                metrics.handoverCut(HandoverCutCause.FROM_DEAD, published = false)
                log.info(
                    "옛 서버가 자른 자리 없이 멎어 가장 늦게 저장된 발화로 잇습니다: sessionId={}, epoch={}, fromEpoch={}, stalledMs={}",
                    sessionId,
                    epoch,
                    fromEpoch,
                    fromStalledMs,
                )
            }
            if (expired) lastTranscribed()?.let(::cutKnown)
            val released = lock.withLock {
                // 대신 쓸 이음매도 없으면 다 낸다. 있으면 그 이음매로 새 스트림이 너머를 확정하기를 기다린다
                val cut = cut
                if (cut != null && settleBy == null) settleBy = System.nanoTime() + waits.handoverHold.toNanos()
                val overdue = settleBy?.let { System.nanoTime() > it } == true
                release(force = forceRelease(cut != null, expired, streamOver, overdue))
                released
            }
            if (expired) runCatching { handoverHandler.abandonHandover(sessionId, fromEpoch) }
            if (released) return@start
            Thread.sleep(waits.poll.toMillis())
        }
    }

    /**
     * 부착이 끝나 업체 스트림도 끝났다(마무리했거나 닫았다). 자른 자리를 알면 든 것을 잇는다 — 모르면 지키는 스레드가 기다린다.
     * 세션이 끝나는 길([terminal])이면 모르더라도 지금 잇는다 — 늦게 이으면 닫힌 세션이 유예 밖 발화로 버린다. 스트림 끝 알림에
     * 맡기지 않는다: 업체 오류로 끊긴 뒤 새 소리 없이 끝나면 알림이 다시 안 온다.
     */
    fun end(terminal: Boolean) {
        if (released) return
        if (terminal && lock.withLock { cut == null }) lastTranscribed()?.let(::cutKnown)
        lock.withLock {
            streamEnded(over = true)
            if (terminal || cut != null) release(force = true)
        }
    }

    /** stop 이 넘겨받는 중이면 옛 스트림이 자르기를 [until] 까지 기다린다. */
    fun awaitCut(until: Long) {
        while (System.nanoTime() < until) {
            if (lock.withLock { cut != null || released }) return
            runCatching { handoverHandler.handoverCut(sessionId, fromEpoch) }.getOrNull()?.let {
                cutKnown(it)
                return
            }
            Thread.sleep(minOf(waits.poll.toNanos(), until - System.nanoTime()).coerceAtLeast(0) / 1_000_000)
        }
    }

    /** 옛 스트림이 자른 자리를 끝내 모를 때 대신 쓰는 이음매. 가장 늦게 저장된 발화다. */
    private fun lastTranscribed(): HandoverCut? = runCatching {
        // 이 부착이 든 말보다 뒤에 끝난 발화는 다음 부착이 낸 것이다. 그걸 이음매로 쓰면 이 부착만 들은 말을 버린다
        handoverHandler.lastTranscribed(sessionId, lock.withLock { held.lastOrNull { !it.isMarker }?.endMs })
    }.getOrNull()

    /** 회의 축 토큰을 든다. `branch.lock` 안에서 부른다. */
    fun take(tokens: List<TranscriptToken>) {
        hear(tokens)
        pending = tokens.filterNot { it.isMarker || it.isFinal }
        tokens.filterTo(held) { it.isMarker || it.isFinal }
        release(force = false)
        if (!released) show()
    }

    /** 확정이 아니어도 답은 답이다. 갓 연 스트림은 첫 말을 뭉개므로 문맥만큼 들은 뒤부터 센다. */
    private fun hear(tokens: List<TranscriptToken>) {
        tokens.forEach { token ->
            if (token.isMarker) return@forEach
            val from = streamFromMs ?: token.startMs.also { streamFromMs = it }
            if (token.endMs - from >= waits.handoverContext.toMillis()) {
                heardMs = maxOf(heardMs ?: token.endMs, token.endMs)
            }
        }
    }

    /**
     * 업체 스트림 하나가 끝났다. 스트림만 다시 여는 중이면([ending] 아님) 계속 든다 — 다시 연 스트림은 문맥을 새로 들어야 따라온
     * 것이다. 부착이 끝나는 중이면 자른 자리를 알 때 잇는다. 모르면 지키는 스레드가 기다린다 — 지금 내면 옛 스트림이 낸 말과
     * 겹친다. 아직 들고 있으면 true 다. `branch.lock` 안에서 부른다.
     */
    fun onStreamEnded(ending: Boolean): Boolean {
        if (released) return false
        streamEnded(over = ending)
        if (!ending || cut == null) return true
        release(force = true)
        return false
    }

    /** 스트림이 끝난 자리는 발화 끝이다. 표시를 들어 둔다 — 이을 때 `<end>` 없는 확정이 다음 스트림의 말과 붙거나 누산기에 남는다. */
    private fun streamEnded(over: Boolean) {
        streamFromMs = null
        pending = emptyList()
        if (over) streamOver = true
        if (held.lastOrNull()?.isMarker == false) held += STREAM_END
    }

    /**
     * 자른 자리를 알면 확정을 들고 있는 동안에도 이음매 뒤를 화면에 먼저 보인다. 옛 스트림은 이미 멈췄고, 새 스트림이 이음매
     * 너머를 확정하기까지 몇 초가 걸린다 — 그동안 화면이 멈추지 않게. 확정 전 글자도 같은 이음매로 뗀다 — 새 스트림이 이음매 앞을
     * 확정하기 전에는 옛 스트림이 이미 낸 말이 확정 전 글자로 온다.
     */
    private fun show() {
        val cut = cut ?: return
        val all = held + pending
        val shown = all.drop(spliceAt(cut, all).startIndex)
        val current = shown.drop(shown.indexOfLast { it.isMarker } + 1)
        val confirmedText = current.filter { it.isFinal }.joinToString("") { it.text }.trimStart()
        val pendingText = current.filterNot { it.isFinal }.joinToString("") { it.text }
        attachment.utterances.emitPartial(
            confirmedText,
            if (confirmedText.isEmpty()) pendingText.trimStart() else pendingText,
        )
    }

    private fun spliceAt(cut: HandoverCut, tokens: List<TranscriptToken> = held) = HandoverSplice.startIndex(
        tokens,
        cut.cutMs,
        cut.tail,
        cut.atEnd,
        attachment.chunks.providerFromSamples?.let(attachment.chunks::meetingMsOf) ?: Long.MIN_VALUE,
    )

    private fun cutKnown(cut: HandoverCut) {
        lock.withLock {
            if (this.cut != null) return
            this.cut = cut
        }
        gapsFrom(cut.cutMs)
    }

    /**
     * 새 스트림이 못 들은 구간. 옛 스트림이 자른 자리 앞은 옛 스트림이 들었으니 뒤만 남긴다 — 옛 web 이 옛 소켓을 곧바로 닫아
     * 옛 스트림이 못 들은 밀린 조각도, 새 스트림이 업체 오류로 답하지 않은 구간도 같다. 자른 자리를 모르면 알 때까지 미룬다.
     */
    fun gap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
        val cutMs = synchronized(pendingGaps) {
            knownCutMs.also { if (it == null) pendingGaps += Triple(kind, fromMs, toMs) }
        } ?: return
        recordGap(kind, maxOf(fromMs, cutMs), toMs)
    }

    private fun gapsFrom(cutMs: Long) {
        val pending = synchronized(pendingGaps) {
            knownCutMs = cutMs
            pendingGaps.toList().also { pendingGaps.clear() }
        }
        pending.forEach { (kind, fromMs, toMs) -> recordGap(kind, maxOf(fromMs, cutMs), toMs) }
    }

    /**
     * 새 스트림이 이음매가 걸린 구간을 다 확정했으면([HandoverSplice.settled]) 이음매 뒤를 발화로 넘긴다. 몇 초로는 안 푼다 — 푼
     * 뒤에 온 확정은 이음매를 안 거치므로, 늦게 온 겹친 확정이 두 번 남는다. 조용해서 확정이 안 오면 낼 것도 없다. [force] 면
     * 곧바로 넘긴다(스트림이 끝나 더 올 토큰이 없다). 자른 자리를 모르고(저장된 발화도 없으면) 다 넘기면 겹친 말은 저장이
     * 시간으로 빼지만, 밀려 찍힌 끝 음절은 안 빠질 수 있다.
     */
    private fun release(force: Boolean) {
        if (released) return
        val cut = cut
        val settled = cut != null && HandoverSplice.settled(held, cut.cutMs)
        if (!settled && !force) return
        val splice = cut?.let(::spliceAt)
        val start = splice?.startIndex ?: 0
        val rest = held.drop(start)
        val droppedTokens = held.take(start).count { !it.isMarker }
        held.clear()
        released = true
        metrics.handoverSpliced(splice?.rule, forced = !settled)
        if (cut == null) gapsFrom(Long.MIN_VALUE)
        log.info(
            "넘겨받은 스트림을 옛 스트림이 자른 자리에 이었습니다: sessionId={}, epoch={}, fromEpoch={}, cutMs={}, rule={}, " +
                "droppedTokens={}, forced={}",
            sessionId,
            epoch,
            fromEpoch,
            cut?.cutMs,
            splice?.rule,
            droppedTokens,
            !settled,
        )
        val utterances = attachment.utterances
        utterances.accept(rest + pending, SAME_AXIS)
        // 스트림이 끝난 뒤에 이었으면 `<end>` 없이 남은 확정을 낸다
        if (streamOver) utterances.drain(SAME_AXIS)
    }

    private companion object {
        /** 넘겨받는 동안 스트림이 끝난 자리에 들어 두는 발화 끝 표시. */
        val STREAM_END = TranscriptToken(TranscriptToken.END_MARKER, 0, 0, true, null, null)
    }
}

/** 넘겨받기를 거둘 때다. 옛 서버가 살아 있다고 적기를 멈춰서라면 [fromDead] 다. */
internal data class HoldVerdict(val expired: Boolean, val fromDead: Boolean)

/**
 * 자른 자리를 모르는 채([uncut]) 시한이 지났거나, 옛 서버가 살아 있다고 적기를 [stall] 넘게 멈췄으면 거둔다. 자른 자리를 알면 거두지
 * 않는다.
 */
internal fun holdVerdict(uncut: Boolean, fromStalledMs: Long?, stall: Duration, pastDeadline: Boolean): HoldVerdict {
    val fromDead = fromStalledMs != null && fromStalledMs > stall.toMillis()
    return HoldVerdict(expired = uncut && (fromDead || pastDeadline), fromDead = fromDead)
}

/** 자른 자리를 모르면 거둘 때만, 알면 스트림이 끝났거나 새 스트림의 확정을 기다리는 상한이 지났을 때 든 것을 억지로 잇는다. */
internal fun forceRelease(cutKnown: Boolean, expired: Boolean, streamOver: Boolean, overdue: Boolean): Boolean =
    if (cutKnown) streamOver || overdue else expired
