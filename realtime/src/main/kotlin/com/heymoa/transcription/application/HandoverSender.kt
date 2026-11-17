package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.domain.TranscriptToken
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.withLock

internal class HandoverSender(
    private val attachment: TranscriptionAttachment,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val metrics: TranscriptionMetrics,
    private val waits: TranscriptionWaits,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val sessionId = attachment.sessionId
    private val epoch = attachment.epoch

    @Volatile
    private var overlapFromMs: Long? = null

    @Volatile
    private var cutFromMs: Long? = null

    @Volatile
    var cutMs: Long? = null
        private set

    @Volatile
    private var successorHeardMs: Long? = null

    @Volatile
    private var blind = false

    private val cutLatch = CountDownLatch(1)

    @Volatile
    var socketClosed = false

    private var lastFinalEndMs: Long? = null

    private val lastFailures = ConcurrentHashMap<String, String>()

    fun open(): Boolean = try {
        handoverHandler.openHandover(sessionId, epoch)
    } catch (exception: Exception) {
        log.warn(
            "겹쳐 넘기기 열기 실패: sessionId={}, exception={}",
            sessionId,
            exception.javaClass.simpleName,
        )
        false
    }

    fun <T> keepingAlive(block: () -> T): T {
        val done = CountDownLatch(1)
        // 인터럽트로 멈추지 않습니다 — 가상 스레드는 소켓 입출력 중 인터럽트되면 그 JDBC 연결을 닫습니다
        attachment.startLogged("transcription-handover-alive-$sessionId") {
            do {
                polled("mark_alive") { handoverHandler.markHandoverAlive(sessionId, epoch) }
            } while (!done.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS))
        }
        return try {
            block()
        } finally {
            done.countDown()
        }
    }

    fun cut(reattachedAt: Long, stopAt: Long) {
        val deadlines = cutDeadlines(reattachedAt, stopAt, waits)
        val succeeded = awaitSuccessor(deadlines.successorBy)
        val accepted = succeeded &&
            polled("accepted") { handoverHandler.handoverAccepted(sessionId, epoch) }.getOrDefault(false)
        val overlapStartedAt = System.nanoTime()
        if (accepted) {
            beginOverlap()
            val capAt = deadlines.capAt(overlapStartedAt)
            while (!socketClosed && System.nanoTime() < capAt) {
                successorHeardMs = polled("heard") { handoverHandler.handoverHeard(sessionId, epoch) }.getOrNull()
                if (cutLatch.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS)) break
            }
        }
        val keepsUp = accepted && !socketClosed && successorHeard(attachment.chunks.receivedEndMs())
        val unconfirmed = keepsUp && unconfirmedBeforeOverlap()
        val facts = CutFacts(cutMs != null, succeeded, accepted, keepsUp, unconfirmed, socketClosed)
        var how = decideCut(facts)
        when (how) {
            HandoverCutCause.ENDPOINT -> Unit

            HandoverCutCause.CAP -> cutAtCap()

            else -> {
                attachment.finishProvider()
                cutAtEnd()
                how = decideCut(facts.copy(socketClosed = socketClosed))
            }
        }
        val published = publish(checkNotNull(cutMs), atEnd = how == HandoverCutCause.ENDPOINT)
        metrics.handoverCut(how, published)
        log.info(
            "겹친 옛 스트림 자르기 완료: sessionId={}, epoch={}, cutMs={}, cause={}, successor={}, successorHeardMs={}, " +
                "overlapElapsedMs={}, reattachToCutElapsedMs={}",
            sessionId,
            epoch,
            cutMs,
            how.wire,
            succeeded,
            successorHeardMs,
            if (succeeded) millisSince(overlapStartedAt) else null,
            millisSince(reattachedAt),
        )
    }

    private fun awaitSuccessor(deadline: Long): Boolean {
        while (!socketClosed && System.nanoTime() < deadline) {
            var failed = false
            val lease = attachment.renewLeaseOrHeld {
                failed = true
                warnPollFailure("renew_lease", it)
            }
            if (!failed) lastFailures.remove("renew_lease")
            if (lease == LeaseState.SUPERSEDED) return true
            if (lease == LeaseState.CLOSED) return false
            Thread.sleep(waits.poll.toMillis())
        }
        return false
    }

    private fun <T> polled(step: String, call: () -> T): Result<T> = runCatching(call)
        .onSuccess { lastFailures.remove(step) }
        .onFailure { warnPollFailure(step, it) }

    private fun warnPollFailure(step: String, exception: Throwable) {
        val type = exception.javaClass.simpleName
        if (lastFailures.put(step, type) != type) {
            log.warn(
                "겹쳐 넘기기 폴링 실패: sessionId={}, epoch={}, step={}, exception={}",
                sessionId,
                epoch,
                step,
                type,
            )
        }
    }

    private fun publish(cutMs: Long, atEnd: Boolean): Boolean {
        val utterances = attachment.utterances
        utterances.flushPending()
        val unsaved = utterances.pendingCount()
        if (unsaved > 0 || blind) {
            log.warn(
                "겹친 옛 스트림 자른 자리 기록 건너뜀: sessionId={}, epoch={}, unsaved={}, blind={}, reason=unsaved_before_cut",
                sessionId,
                epoch,
                unsaved,
                blind,
            )
            return false
        }
        return runCatching { handoverHandler.closeHandover(sessionId, epoch, cutMs, utterances.tail(), atEnd) }
            .onFailure {
                log.warn(
                    "겹친 옛 스트림 자른 자리 기록 실패: sessionId={}, epoch={}, exception={}",
                    sessionId,
                    epoch,
                    it.javaClass.simpleName,
                )
            }.getOrDefault(false)
    }

    private fun beginOverlap() {
        val fromMs = attachment.chunks.receivedEndMs()
        overlapFromMs = fromMs
        cutFromMs = fromMs + waits.handoverContext.toMillis()
    }

    private fun successorHeard(atMs: Long): Boolean = successorHeard(successorHeardMs, atMs, waits.handoverStall)

    fun cutIndex(tokens: List<TranscriptToken>, axis: (Long) -> Long): Int? {
        val scan = scanForCut(tokens, axis, lastFinalEndMs, cutFromMs, ::successorHeard)
        lastFinalEndMs = scan.lastFinalEndMs
        return scan.index
    }

    fun cutAtEndpoint() = markCut(checkNotNull(lastFinalEndMs))

    private fun unconfirmedBeforeOverlap(): Boolean = attachment.branch.lock.withLock {
        val from = overlapFromMs ?: return@withLock false
        attachment.utterances.unconfirmedFromMs()?.let { it < from } == true
    }

    private fun cutAtCap() = attachment.branch.lock.withLock {
        if (cutMs != null) return@withLock
        val from = checkNotNull(overlapFromMs)
        val utterances = attachment.utterances
        markCut(utterances.cutBeforeLastWord(from) ?: utterances.lastEmittedEndMs ?: from)
    }

    private fun cutAtEnd() = attachment.branch.lock.withLock {
        if (cutMs != null) return@withLock
        val utterances = attachment.utterances
        utterances.drain()
        blind = utterances.lastEmittedEndMs == null && attachment.heardWords
        markCut(utterances.lastEmittedEndMs ?: attachment.chunks.receivedEndMs())
    }

    private fun markCut(at: Long) {
        cutMs = at
        cutLatch.countDown()
    }
}

internal data class CutFacts(
    val cutAtEndpoint: Boolean,
    val succeeded: Boolean,
    val accepted: Boolean,
    val keepsUp: Boolean,
    val unconfirmed: Boolean,
    val socketClosed: Boolean,
)

internal fun decideCut(f: CutFacts): HandoverCutCause = when {
    f.cutAtEndpoint -> HandoverCutCause.ENDPOINT
    f.keepsUp && !f.unconfirmed -> HandoverCutCause.CAP
    f.socketClosed -> HandoverCutCause.SOCKET_CLOSED
    !f.succeeded -> HandoverCutCause.NO_SUCCESSOR
    !f.accepted -> HandoverCutCause.LEGACY
    f.unconfirmed -> HandoverCutCause.UNCONFIRMED
    else -> HandoverCutCause.UNHEARD
}

internal data class CutDeadlines(val successorBy: Long, val lastCutAt: Long, private val capNanos: Long) {
    fun capAt(overlapStartedAt: Long): Long = minOf(overlapStartedAt + capNanos, lastCutAt)
}

internal fun cutDeadlines(reattachedAt: Long, stopAt: Long, waits: TranscriptionWaits): CutDeadlines {
    val lastCutAt = stopAt - waits.handoverReserve.toNanos()
    return CutDeadlines(
        successorBy = minOf(reattachedAt + waits.handoverAttach.toNanos(), lastCutAt - waits.handoverContext.toNanos()),
        lastCutAt = lastCutAt,
        capNanos = waits.handoverCap.toNanos(),
    )
}

internal fun successorHeard(heardMs: Long?, atMs: Long, stall: Duration): Boolean =
    heardMs?.let { it >= atMs - stall.toMillis() } == true

internal data class EndpointScan(val index: Int?, val lastFinalEndMs: Long?)

internal fun scanForCut(
    tokens: List<TranscriptToken>,
    axis: (Long) -> Long,
    lastFinalEndMs: Long?,
    cutFromMs: Long?,
    heard: (atMs: Long) -> Boolean,
): EndpointScan {
    var last = lastFinalEndMs
    tokens.forEachIndexed { index, token ->
        if (token.isEndMarker) {
            val at = last
            if (cutFromMs != null && at != null && at >= cutFromMs && heard(at)) return EndpointScan(index, last)
        } else if (token.isFinal && !token.isMarker) {
            last = token.onMeetingAxis(axis).endMs
        }
    }
    return EndpointScan(null, last)
}
