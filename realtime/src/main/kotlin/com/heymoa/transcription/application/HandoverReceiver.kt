package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.withLock

internal class HandoverReceiver(
    private val attachment: TranscriptionAttachment,
    val fromEpoch: Int,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val metrics: TranscriptionMetrics,
    private val waits: TranscriptionWaits,
    private val recordGap: (TranscriptGap.Kind, Long, Long) -> Unit,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val sessionId = attachment.sessionId
    private val epoch = attachment.epoch
    private val lock = attachment.branch.lock

    private val held = ArrayList<TranscriptToken>()
    private var cut: HandoverCut? = null

    @Volatile
    var released = false
        private set

    private var streamFromMs: Long? = null

    private var streamOver = false

    private var pending: List<TranscriptToken> = emptyList()

    @Volatile
    private var heardMs: Long? = null

    private val lastFailures = ConcurrentHashMap<String, String>()

    private val pendingGaps = ArrayList<Triple<TranscriptGap.Kind, Long, Long>>()

    @Volatile
    private var knownCutMs: Long? = null

    fun watch(): Thread = attachment.startLogged("transcription-handover-$sessionId") {
        val deadline = System.nanoTime() + waits.handoverHold.toNanos()
        var settleBy: Long? = null
        var reportedHeardMs: Long? = null
        while (true) {
            if (lock.withLock { cut == null }) {
                polled("handover_cut") {
                    handoverHandler.handoverCut(sessionId, fromEpoch)
                }.getOrNull()?.let(::cutKnown)
            }
            val heardMs = heardMs
            if (heardMs != null && heardMs != reportedHeardMs && !attachment.isClaimed) {
                polled("record_heard") { handoverHandler.recordHandoverHeard(sessionId, fromEpoch, epoch, heardMs) }
                    .onSuccess { reportedHeardMs = heardMs }
            }
            val uncut = lock.withLock { cut == null }
            val fromStalledMs = if (uncut) {
                polled("from_stalled") { handoverHandler.handoverFromStalledMs(sessionId, fromEpoch) }.getOrNull()
            } else {
                null
            }
            val (expired, fromDead) =
                holdVerdict(uncut, fromStalledMs, waits.handoverStall, pastDeadline = System.nanoTime() > deadline)
            if (expired && fromDead) {
                metrics.handoverCut(HandoverCutCause.FROM_DEAD, published = false)
                log.info(
                    "넘겨받은 스트림 이음 폴백: sessionId={}, epoch={}, fromEpoch={}, stalledMs={}",
                    sessionId,
                    epoch,
                    fromEpoch,
                    fromStalledMs,
                )
            }
            if (expired) lastTranscribed()?.let(::cutKnown)
            val released = lock.withLock {
                val cut = cut
                if (cut != null && settleBy == null) settleBy = System.nanoTime() + waits.handoverHold.toNanos()
                val overdue = settleBy?.let { System.nanoTime() > it } == true
                release(force = forceRelease(cut != null, expired, streamOver, overdue))
                released
            }
            if (expired) polled("abandon") { handoverHandler.abandonHandover(sessionId, fromEpoch) }
            if (released) return@startLogged
            Thread.sleep(waits.poll.toMillis())
        }
    }

    fun end(terminal: Boolean) {
        if (released) return
        if (terminal && lock.withLock { cut == null }) lastTranscribed()?.let(::cutKnown)
        lock.withLock {
            streamEnded(over = true)
            if (terminal || cut != null) release(force = true)
        }
    }

    fun awaitCut(until: Long) {
        while (System.nanoTime() < until) {
            if (lock.withLock { cut != null || released }) return
            polled("handover_cut") { handoverHandler.handoverCut(sessionId, fromEpoch) }.getOrNull()?.let {
                cutKnown(it)
                return
            }
            Thread.sleep(minOf(waits.poll.toNanos(), until - System.nanoTime()).coerceAtLeast(0) / 1_000_000)
        }
    }

    private fun lastTranscribed(): HandoverCut? = polled("last_transcribed") {
        handoverHandler.lastTranscribed(sessionId, lock.withLock { held.lastOrNull { !it.isMarker }?.endMs })
    }.getOrNull()

    fun take(tokens: List<TranscriptToken>) {
        hear(tokens)
        pending = tokens.filterNot { it.isMarker || it.isFinal }
        tokens.filterTo(held) { it.isMarker || it.isFinal }
        release(force = false)
        if (!released) show()
    }

    private fun hear(tokens: List<TranscriptToken>) {
        tokens.forEach { token ->
            if (token.isMarker) return@forEach
            val from = streamFromMs ?: token.startMs.also { streamFromMs = it }
            if (token.endMs - from >= waits.handoverContext.toMillis()) {
                heardMs = maxOf(heardMs ?: token.endMs, token.endMs)
            }
        }
    }

    fun onStreamEnded(ending: Boolean): Boolean {
        if (released) return false
        streamEnded(over = ending)
        if (!ending || cut == null) return true
        release(force = true)
        return false
    }

    private fun streamEnded(over: Boolean) {
        streamFromMs = null
        pending = emptyList()
        if (over) streamOver = true
        if (held.lastOrNull()?.isMarker == false) held += STREAM_END
    }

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

    private fun <T> polled(step: String, call: () -> T): Result<T> = runCatching(call)
        .onSuccess { lastFailures.remove(step) }
        .onFailure {
            val type = it.javaClass.simpleName
            if (lastFailures.put(step, type) != type) {
                log.warn(
                    "넘겨받기 폴링 실패: sessionId={}, epoch={}, fromEpoch={}, step={}, exception={}",
                    sessionId,
                    epoch,
                    fromEpoch,
                    step,
                    type,
                )
            }
        }

    private fun cutKnown(cut: HandoverCut) {
        lock.withLock {
            if (this.cut != null) return
            this.cut = cut
        }
        gapsFrom(cut.cutMs)
    }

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
            "넘겨받은 스트림 이음 완료: sessionId={}, epoch={}, fromEpoch={}, cutMs={}, rule={}, " +
                "droppedTokenCount={}, forced={}",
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
        if (streamOver) utterances.drain(SAME_AXIS)
    }

    private companion object {
        val STREAM_END = TranscriptToken(TranscriptToken.END_MARKER, 0, 0, true, null, null)
    }
}

internal data class HoldVerdict(val expired: Boolean, val fromDead: Boolean)

internal fun holdVerdict(uncut: Boolean, fromStalledMs: Long?, stall: Duration, pastDeadline: Boolean): HoldVerdict {
    val fromDead = fromStalledMs != null && fromStalledMs > stall.toMillis()
    return HoldVerdict(expired = uncut && (fromDead || pastDeadline), fromDead = fromDead)
}

internal fun forceRelease(cutKnown: Boolean, expired: Boolean, streamOver: Boolean, overdue: Boolean): Boolean =
    if (cutKnown) streamOver || overdue else expired
