package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.TranscriptionMetrics
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.withLock

/**
 * 드레인하는 옛 부착이 두 스트림을 겹쳐서 넘기는 쪽. reattach 를 보낸 뒤에도 소켓과 업체 스트림을 살려 둔다 — 브라우저는 새 소켓과
 * 이 소켓 둘 다에 보내고, 이 소켓으로 온 소리는 업체로만 간다(S3·ACK 는 새 부착 몫). 새 부착이 붙으면(리스가 SUPERSEDED) 새 스트림이
 * [TranscriptionWaits.handoverContext] 를 들은 뒤의 `<end>` 에서 자르고, 자른 자리와 끝 글자를 세션 행에 남긴다. 새 부착은 그걸
 * 읽어 새 스트림의 확정을 그 뒤부터 낸다([HandoverReceiver]).
 *
 * 드레인 스레드가 [cut] 을 돌리고, 업체 갈래가 `branch.lock` 안에서 [cutIndex] 로 `<end>` 를 알린다. 둘 사이의 값은 volatile 이다.
 */
internal class HandoverSender(
    private val attachment: TranscriptionAttachment,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val metrics: TranscriptionMetrics,
    private val waits: TranscriptionWaits,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val sessionId = attachment.sessionId
    private val epoch = attachment.epoch

    /** 새 부착이 붙었을 때 받은 끝(회의 축). */
    @Volatile
    private var overlapFromMs: Long? = null

    /** 이 자리 뒤의 `<end>` 에서 자른다. 새 부착이 붙기 전엔 없다. */
    @Volatile
    private var cutFromMs: Long? = null

    @Volatile
    var cutMs: Long? = null
        private set

    /** 넘겨받는 새 부착이 세션 행에 알린 들은 끝(회의 축). 드레인 스레드가 읽어 둔다. */
    @Volatile
    private var successorHeardMs: Long? = null

    /** 들은 말을 하나도 못 내고 잘랐다. 자른 자리를 남기지 않는다. */
    @Volatile
    private var blind = false

    private val cutLatch = CountDownLatch(1)

    /** 브라우저가 이 소켓을 먼저 닫았다. 새 부착을 더 안 기다리고 마무리한다. */
    @Volatile
    var socketClosed = false

    /** `branch.lock` 안에서만 만진다. */
    private var lastFinalEndMs: Long? = null

    /** 이 에포크가 아직 주인일 때만 열린다. 못 열면 한 스트림으로 넘긴다. */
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

    /**
     * 넘기는 내내 옛 서버가 살아 있다고 세션 행에 적는다. 새 부착은 이것이 [TranscriptionWaits.handoverStall] 넘게 멎으면 자른 자리를
     * 기다리지 않는다. 업체 마무리·발화 저장처럼 한 번에 몇 초 걸리는 자리도 덮도록 따로 돈다.
     */
    fun <T> keepingAlive(block: () -> T): T {
        val done = CountDownLatch(1)
        // 인터럽트로 멈추지 않는다 — 가상 스레드는 소켓 입출력 중 인터럽트되면 그 JDBC 연결을 닫는다
        Thread.ofVirtual().name("transcription-handover-alive-$sessionId").start {
            do {
                runCatching { handoverHandler.markHandoverAlive(sessionId, epoch) }
            } while (!done.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS))
        }
        return try {
            block()
        } finally {
            done.countDown()
        }
    }

    /**
     * reattach 를 보낸 뒤 부른다. 자르고, 자른 자리를 세션 행에 남긴다.
     *
     * 새 스트림이 따라오지 않으면 자르지 않는다. 새 부착이 세션 행에 알리는 들은 끝이 `<end>` 자리보다
     * [TranscriptionWaits.handoverStall] 넘게 뒤처져 있으면 그 `<end>` 를 건너뛰고 계속 받아 적는다 — 새 스트림이 업체 오류로 멈췄는데
     * 자르면 그동안의 말이 빈다. 새 스트림이 살아나면 그 뒤의 `<end>` 에서 자른다.
     *
     * 상한([TranscriptionWaits.handoverCap], 그리고 [stopAt] 에서 [TranscriptionWaits.handoverReserve] 앞)까지 못 자르면, 새 스트림이
     * 따라오고 있으면 마지막 어절 앞에서 자르고, 아니면 옛 스트림을 마무리해 받은 소리를 다 적고 그 끝에서 자른다. 새 부착이 안 붙거나
     * 브라우저가 이 소켓을 먼저 닫아도(옛 web, stop) 마무리하고 그 끝에서 자른다.
     */
    fun cut(reattachedAt: Long, stopAt: Long) {
        val deadlines = cutDeadlines(reattachedAt, stopAt, waits)
        val succeeded = awaitSuccessor(deadlines.successorBy)
        // 겹치기를 모르는 서버(롤백·섞인 배포)도 에포크를 올린다. 확정을 안 들어 겹치는 동안 둘이 같은 말을 적으므로 곧바로 끝낸다
        val accepted = succeeded &&
            runCatching { handoverHandler.handoverAccepted(sessionId, epoch) }.getOrDefault(false)
        val overlapStartedAt = System.nanoTime()
        if (accepted) {
            beginOverlap()
            val capAt = deadlines.capAt(overlapStartedAt)
            while (!socketClosed && System.nanoTime() < capAt) {
                // DB 가 안 되면 멈춘 것으로 본다 — 자르지 않고 받아 적는 쪽이 안 잃는다
                successorHeardMs = runCatching { handoverHandler.handoverHeard(sessionId, epoch) }.getOrNull()
                if (cutLatch.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS)) break
            }
        }
        val keepsUp = accepted && !socketClosed && successorHeard(attachment.chunks.receivedEndMs())
        // 새 스트림이 듣기 전부터 확정 전인 말은 옛 스트림만 들었다. 마무리해 확정을 받는다
        val unconfirmed = keepsUp && unconfirmedBeforeOverlap()
        val facts = CutFacts(cutMs != null, succeeded, accepted, keepsUp, unconfirmed, socketClosed)
        var how = decideCut(facts)
        when (how) {
            HandoverCutCause.ENDPOINT -> Unit

            HandoverCutCause.CAP -> cutAtCap()

            else -> {
                attachment.finishProvider()
                cutAtEnd()
                // 마무리하는 동안 브라우저가 옛 소켓을 닫았을 수 있다. 까닭은 마무리 뒤의 소켓으로 정한다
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

    /** 새 부착이 [deadline] 전에 붙으면 true. DB 가 안 되면 아직 안 붙은 것으로 본다. */
    private fun awaitSuccessor(deadline: Long): Boolean {
        while (!socketClosed && System.nanoTime() < deadline) {
            val lease = attachment.renewLeaseOrHeld()
            if (lease == LeaseState.SUPERSEDED) return true
            if (lease == LeaseState.CLOSED) return false
            Thread.sleep(waits.poll.toMillis())
        }
        return false
    }

    /**
     * 자른 자리까지 저장했을 때만 남긴다. 못 저장한 발화를 두고 남기면 새 부착이 그 말을 옛 스트림 몫으로 버리고, 옛 서버가 줄에 둔
     * 채 내려가면 아무도 안 적는다. 안 남기면 새 부착은 기다리다 가장 늦게 저장된 발화에서 잇는다.
     */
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

    /** 새 부착이 붙었다. 지금 받은 끝에서 문맥 뒤의 `<end>` 부터 자를 수 있다. */
    private fun beginOverlap() {
        val fromMs = attachment.chunks.receivedEndMs()
        overlapFromMs = fromMs
        cutFromMs = fromMs + waits.handoverContext.toMillis()
    }

    private fun successorHeard(atMs: Long): Boolean = successorHeard(successorHeardMs, atMs, waits.handoverStall)

    /**
     * 겹치는 중 새 스트림이 문맥을 들은 뒤의 `<end>` 자리. 그 자리는 바로 앞 확정 토큰의 끝이다. 새 스트림이 거기까지 따라오지
     * 않았으면 건너뛴다. `branch.lock` 안에서 부른다.
     */
    fun cutIndex(tokens: List<TranscriptToken>, axis: (Long) -> Long): Int? {
        val scan = scanForCut(tokens, axis, lastFinalEndMs, cutFromMs, ::successorHeard)
        lastFinalEndMs = scan.lastFinalEndMs
        return scan.index
    }

    /** [cutIndex] 가 찾은 `<end>` 에서 자른다. `branch.lock` 안에서 부른다. */
    fun cutAtEndpoint() = markCut(checkNotNull(lastFinalEndMs))

    /** 새 스트림이 듣기 시작한 자리 앞에서 시작한 말이 아직 확정 전이다. */
    private fun unconfirmedBeforeOverlap(): Boolean = attachment.branch.lock.withLock {
        val from = overlapFromMs ?: return@withLock false
        attachment.utterances.unconfirmedFromMs()?.let { it < from } == true
    }

    /** 상한까지 `<end>` 가 안 왔다. 마지막 어절은 끝났는지 모르니 그 앞에서 자른다. 확정된 말이 없으면 낸 말의 끝이다. */
    private fun cutAtCap() = attachment.branch.lock.withLock {
        if (cutMs != null) return@withLock
        val from = checkNotNull(overlapFromMs)
        val utterances = attachment.utterances
        markCut(utterances.cutBeforeLastWord(from) ?: utterances.lastEmittedEndMs ?: from)
    }

    /**
     * 옛 스트림을 마무리했다. 새 스트림은 그 뒤에 열렸으니 낸 말의 끝에서 자른다. 낸 말이 없으면 받은 소리의 끝이다 — 들은 말이
     * 있었는데 하나도 못 냈으면 그 자리는 남기지 않는다. 받은 소리의 끝을 남기면 새 부착이 그 앞을 옛 스트림 몫으로 버린다.
     */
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

/** [HandoverSender.cut] 이 자른 까닭을 고를 때 본 것. */
internal data class CutFacts(
    /** 업체 갈래가 `<end>` 에서 이미 잘랐다. */
    val cutAtEndpoint: Boolean,
    /** 새 부착이 시한 안에 붙었다. */
    val succeeded: Boolean,
    /** 새 부착이 넘겨받았다고 세션 행에 적었다. */
    val accepted: Boolean,
    /** 새 스트림이 받은 끝까지 따라왔다. */
    val keepsUp: Boolean,
    /** 새 스트림이 듣기 전부터 확정 전인 말이 있다. */
    val unconfirmed: Boolean,
    val socketClosed: Boolean,
)

/** 상한까지 기다린 뒤의 자르는 법. [HandoverCutCause.ENDPOINT]·[HandoverCutCause.CAP] 이 아니면 옛 스트림을 마무리한 끝에서 자른다. */
internal fun decideCut(f: CutFacts): HandoverCutCause = when {
    f.cutAtEndpoint -> HandoverCutCause.ENDPOINT

    f.keepsUp && !f.unconfirmed -> HandoverCutCause.CAP

    f.socketClosed -> HandoverCutCause.SOCKET_CLOSED

    !f.succeeded -> HandoverCutCause.NO_SUCCESSOR

    !f.accepted -> HandoverCutCause.LEGACY

    f.unconfirmed -> HandoverCutCause.UNCONFIRMED

    // 새 스트림이 멈췄거나, 조용해서 따라온 것을 못 봤다
    else -> HandoverCutCause.UNHEARD
}

/** 겹쳐서 넘기기의 시한([System.nanoTime]). 드레인 시한 앞 [TranscriptionWaits.handoverReserve] 안에서 자른다. */
internal data class CutDeadlines(val successorBy: Long, val lastCutAt: Long, private val capNanos: Long) {
    fun capAt(overlapStartedAt: Long): Long = minOf(overlapStartedAt + capNanos, lastCutAt)
}

/** 새 부착은 자르기 전에 문맥([TranscriptionWaits.handoverContext])을 들을 수 있을 때까지만 기다린다. */
internal fun cutDeadlines(reattachedAt: Long, stopAt: Long, waits: TranscriptionWaits): CutDeadlines {
    val lastCutAt = stopAt - waits.handoverReserve.toNanos()
    return CutDeadlines(
        successorBy = minOf(reattachedAt + waits.handoverAttach.toNanos(), lastCutAt - waits.handoverContext.toNanos()),
        lastCutAt = lastCutAt,
        capNanos = waits.handoverCap.toNanos(),
    )
}

/** 새 스트림이 들은 끝([heardMs])이 [atMs] 에서 [stall] 안이다. 모르면 안 따라온 것이다. */
internal fun successorHeard(heardMs: Long?, atMs: Long, stall: Duration): Boolean =
    heardMs?.let { it >= atMs - stall.toMillis() } == true

/** 자를 `<end>` 의 자리와, 거기까지 본 마지막 확정 토큰의 끝(회의 축). */
internal data class EndpointScan(val index: Int?, val lastFinalEndMs: Long?)

/**
 * [cutFromMs] 뒤에 끝난 확정 바로 다음 `<end>` 를 찾는다. 그 확정의 끝을 새 스트림이 [heard] 로 못 따라왔으면 건너뛴다. `<end>` 자리는
 * 바로 앞 확정 토큰의 끝이라 앞 응답에서 본 [lastFinalEndMs] 를 이어 받는다.
 */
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
