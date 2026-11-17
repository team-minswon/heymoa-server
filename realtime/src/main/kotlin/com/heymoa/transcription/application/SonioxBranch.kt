package com.heymoa.transcription.application

import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.StreamClock
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class SonioxBranch(
    private val sessionId: String,
    private val epoch: Int,
    private val client: SonioxRealtimeTranscriptionClient,
    private val properties: TranscriptionProperties.SonioxProperties,
    private val metrics: TranscriptionMetrics,
    private val listener: Listener,
    private val nanoTime: () -> Long = System::nanoTime,
    private val pollMillis: Long = POLL_MILLIS,
    private val noteId: String = sessionId,
    private val userId: String? = null,
    private val contextOf: (String) -> TranscriptionContext = { TranscriptionContext.EMPTY },
) {
    private val log = LoggerFactory.getLogger(javaClass)

    interface Listener {
        fun meetingMsOf(captureSamples: Long): Long

        fun onTokens(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long)

        fun onStreamEnded(toMeetingMs: (Long) -> Long)

        fun onLive()

        fun onDegraded()

        fun onGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long)

        fun onSent(chunkSeq: Int)
    }

    private class Frame(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray)

    val lock = ReentrantLock()

    private val queue = LinkedBlockingDeque<Frame>()
    private val done = CountDownLatch(1)

    @Volatile
    private var closing = false

    @Volatile
    private var finishing = false

    @Volatile
    private var broken: String? = null

    @Volatile
    private var contextRejected = false

    private var streamHasContext = false
    private var streamAnswered = false

    private var connection: SonioxRealtimeTranscriptionConnection? = null

    private var streamSeq = 0
    private var clock: StreamClock? = null

    @Volatile
    private var finished = CountDownLatch(1)
    private var backoff = MIN_BACKOFF
    private var nextConnectAtNanos = 0L
    private var lastSentAtNanos = nanoTime()
    private var lastKeepaliveAtNanos = 0L
    private var live = true

    private var attempts = 0
    private var lastCause = ""
    private var degradedSinceNanos = 0L
    private var degradedReported = false

    private var trimmedFrom: Long? = null
    private var trimmedTo = 0L

    private val thread = Thread.ofVirtual().name("transcription-soniox-$sessionId").unstarted { logContext(::run) }

    fun start() = thread.start()

    private fun logContext(block: () -> Unit) =
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = block)

    fun offer(chunkSeq: Int, captureSamples: Long, audio: ByteArray): Boolean {
        if (closing || finishing) return false
        queue.add(Frame(chunkSeq, captureSamples, audio))
        return true
    }

    fun finish(timeout: Duration): Boolean {
        finishing = true
        if (!done.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("전사 갈래 종료 응답 실패: sessionId={}, reason=timeout, timeoutMs={}", sessionId, timeout.toMillis())
            close()
            return false
        }
        return true
    }

    fun isClosed(): Boolean = done.count == 0L

    fun close(await: Duration = Duration.ZERO) {
        closing = true
        thread.interrupt()
        if (!await.isZero && !done.await(await.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("전사 갈래 종료 실패: sessionId={}, reason=timeout, timeoutMs={}", sessionId, await.toMillis())
        }
    }

    private fun run() {
        try {
            loop()
        } catch (_: InterruptedException) {
        } catch (exception: Exception) {
            log.error("전사 갈래가 예기치 않게 멈췄습니다: sessionId={}", sessionId, exception)
        } finally {
            // 깨운 표시를 지웁니다. 인터럽트된 스레드에서는 남은 발화 저장이 DB 커넥션을 못 받습니다
            try {
                Thread.interrupted()
                while (true) trim(queue.pollFirst() ?: break)
                reportTrimmed()
                dropStream(reason = null)
            } finally {
                metrics.providerRecoveredOrClosed(this)
                done.countDown()
            }
        }
    }

    private fun loop() {
        while (!closing) {
            alertIfDegradedTooLong()
            broken?.let {
                if (it == CONTEXT_REJECTED_REASON) {
                    dropStream(reason = null)
                } else {
                    dropStream(it)
                }
                continue
            }
            val current = connection
            if (current == null) {
                if (finishing && (queue.isEmpty() || nextConnectAtNanos > nanoTime())) return
                if (queue.isEmpty()) {
                    queue.pollFirst(pollMillis, TimeUnit.MILLISECONDS)?.let(queue::addFirst)
                    continue
                }
                trimToCatchUp()
                val wait = nextConnectAtNanos - nanoTime()
                if (wait > 0) {
                    Thread.sleep(minOf(TimeUnit.NANOSECONDS.toMillis(wait) + 1, pollMillis))
                    continue
                }
                openStream()
                continue
            }
            if (current.answeredAudioBytes() > 0) answered()
            trimToCatchUp()
            reportTrimmed()
            if (finishing && queue.isEmpty()) {
                finishStream(current)
                return
            }
            val frame = queue.pollFirst(pollMillis, TimeUnit.MILLISECONDS)
            if (frame == null) {
                keepaliveIfIdle(current)
                continue
            }
            send(current, frame)
        }
    }

    private fun meetingContext(): TranscriptionContext = if (!properties.context.meetingEnabled || contextRejected) {
        TranscriptionContext.EMPTY
    } else {
        try {
            contextOf(noteId).also {
                log.info(
                    "전사 맥락 조립 완료: sessionId={}, generalCount={}, termCount={}, termChars={}",
                    sessionId,
                    it.general.size,
                    it.terms.size,
                    it.terms.sumOf { term ->
                        term.length
                    },
                )
            }
        } catch (exception: Exception) {
            log.warn("전사 맥락 조립 실패: sessionId={}, exception={}", sessionId, exception.javaClass.simpleName)
            TranscriptionContext.EMPTY
        }
    }

    private fun openStream() {
        reportTrimmed()
        attempts++
        val meeting = meetingContext()
        val seq = lock.withLock {
            streamHasContext = meeting != TranscriptionContext.EMPTY
            streamAnswered = false
            streamSeq
        }
        val streamId = newStreamId()
        val opened = try {
            client.connect(CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT, meeting) {
                logContext { onProviderEvent(seq, streamId, it) }
            }
        } catch (exception: Exception) {
            metrics.providerConnectFailed()
            val delay = scheduleReconnect()
            log.warn(
                "전사 업체 연결 실패: sessionId={}, epoch={}, attempt={}, backoffMs={}, exception={}",
                sessionId,
                epoch,
                attempts,
                delay.toMillis(),
                exception.javaClass.simpleName,
            )
            degrade(CONNECT_FAILED_CAUSE, delay)
            return
        }
        metrics.providerConnectSucceeded()
        metrics.providerStreamOpened()
        connection = opened
        finished = CountDownLatch(1)
        lastSentAtNanos = nanoTime()
    }

    private fun send(current: SonioxRealtimeTranscriptionConnection, frame: Frame) {
        if (broken != null) {
            queue.addFirst(frame)
            return
        }
        lock.withLock {
            val samples = MeetingAxis.samplesOf(frame.audio.size.toLong())
            (clock ?: StreamClock().also { clock = it }).sent(frame.captureSamples, samples)
        }
        try {
            current.sendAudio(frame.audio)
        } catch (exception: Exception) {
            queue.addFirst(frame)
            dropStream("sendFailed:${exception.javaClass.simpleName}")
            return
        }
        lastSentAtNanos = nanoTime()
        listener.onSent(frame.chunkSeq)
        if (current.unansweredAudioBytes() > responseTimeoutBytes()) dropStream("noResponse")
    }

    private fun keepaliveIfIdle(current: SonioxRealtimeTranscriptionConnection) {
        val now = nanoTime()
        val idleAfter = properties.keepalive.idleAfter.toNanos()
        val idle = now - lastSentAtNanos
        when {
            // 업체가 스트림 길이로 과금합니다. 조용히 닫고, 소리가 다시 오면 그때 엽니다(실패가 아닙니다)
            idle > properties.keepalive.maxIdle.toNanos() -> dropStream(reason = null)

            idle > idleAfter && now - lastKeepaliveAtNanos > idleAfter -> {
                lastKeepaliveAtNanos = now
                runCatching { current.keepalive() }.onFailure { dropStream("keepaliveFailed") }
            }
        }
    }

    private fun finishStream(current: SonioxRealtimeTranscriptionConnection) {
        runCatching { current.finish() }
            .onSuccess { finished.await(properties.finalDrainTimeout.toMillis(), TimeUnit.MILLISECONDS) }
    }

    private fun dropStream(reason: String?) {
        val dropped = connection
        lock.withLock {
            clock?.let { clock ->
                listener.onStreamEnded(meetingMsOf(clock))
                dropped?.let { reportUnanswered(it, clock) }
            }
            clock = null
            streamSeq++
        }
        broken = null
        if (dropped == null) return
        connection = null
        metrics.providerStreamClosed()
        runCatching { dropped.close() }
        if (reason == null) return
        metrics.providerReconnectFailed()
        degrade(reason, scheduleReconnect())
    }

    private fun reportUnanswered(dropped: SonioxRealtimeTranscriptionConnection, clock: StreamClock) {
        val sent = dropped.sentAudioBytes()
        val answered = dropped.answeredAudioBytes()
        if (sent <= answered) return
        val toMeetingMs = meetingMsOf(clock)
        listener.onGap(TranscriptGap.Kind.UNANSWERED, toMeetingMs(streamMsOf(answered)), toMeetingMs(streamMsOf(sent)))
    }

    private fun onProviderEvent(seq: Int, streamId: String, event: SonioxRealtimeTranscriptionEvent) {
        lock.withLock {
            if (seq != streamSeq) return
            when (event) {
                is SonioxRealtimeTranscriptionEvent.Tokens -> {
                    streamAnswered = true
                    backoff = MIN_BACKOFF
                    clock?.let {
                        listener.onTokens(event.tokens.map { token -> token.inStream(streamId) }, meetingMsOf(it))
                    }
                }

                SonioxRealtimeTranscriptionEvent.Finished -> finished.countDown()

                is SonioxRealtimeTranscriptionEvent.Error -> if (finishing) {
                    finished.countDown()
                } else if (rejectsContext(event)) {
                    contextRejected = true
                    log.warn(
                        "전사 맥락 때문에 연결 거절: 맥락 없이 재연결: sessionId={}, epoch={}, statusCode={}, errorCode={}",
                        sessionId,
                        epoch,
                        event.code,
                        event.type,
                    )
                    broken = CONTEXT_REJECTED_REASON
                } else if (broken != CONTEXT_REJECTED_REASON) {
                    broken = "providerError:${event.code}:${event.type}"
                }

                is SonioxRealtimeTranscriptionEvent.Closed -> if (finishing) {
                    finished.countDown()
                } else if (broken != CONTEXT_REJECTED_REASON) {
                    broken = "providerClosed:${event.statusCode}"
                }
            }
        }
    }

    /** 업체가 400 의 원인을 따로 알리지 않아, 맥락을 실은 스트림이 답하기 전에 400 이면 회의 맥락 없이 한 번 다시 엽니다. [lock] 안에서 부릅니다. */
    private fun rejectsContext(event: SonioxRealtimeTranscriptionEvent.Error): Boolean =
        !contextRejected && streamHasContext && !streamAnswered && event.code == BAD_REQUEST_CODE

    /** 업체는 몰아 보낸 소리를 약 1.2배속으로만 처리해 밀린 양의 약 5배 동안 자막이 늦으므로 마지막 3초만 남깁니다. */
    private fun trimToCatchUp() {
        val newest = queue.peekLast() ?: return
        val keepFrom = newest.captureSamples - CATCH_UP_SAMPLES
        while (true) {
            val oldest = queue.peekFirst() ?: break
            if (oldest.captureSamples >= keepFrom) break
            trim(queue.pollFirst())
        }
    }

    private fun trim(frame: Frame) {
        if (trimmedFrom == null) trimmedFrom = frame.captureSamples
        trimmedTo = frame.captureSamples + MeetingAxis.samplesOf(frame.audio.size.toLong())
    }

    private fun reportTrimmed() {
        val from = trimmedFrom ?: return
        trimmedFrom = null
        listener.onGap(TranscriptGap.Kind.TRIM, listener.meetingMsOf(from), listener.meetingMsOf(trimmedTo))
    }

    private fun newStreamId(): String = "%08x".format(ThreadLocalRandom.current().nextInt())

    private fun meetingMsOf(clock: StreamClock): (Long) -> Long =
        { streamMs -> listener.meetingMsOf(checkNotNull(clock.captureSamplesAt(streamMs))) }

    private fun scheduleReconnect(): Duration {
        val delay = reconnectDelay(backoff)
        nextConnectAtNanos = nanoTime() + delay.toNanos()
        backoff = minOf(backoff.multipliedBy(2), MAX_BACKOFF)
        return delay
    }

    private fun answered() {
        val attempt = attempts
        attempts = 0
        if (live) return
        live = true
        metrics.providerRecoveredOrClosed(this)
        degradedReported = false
        log.info(
            "전사 업체 상태: sessionId={}, epoch={}, from={}, to={}, cause={}, attempt={}, degradedElapsedMs={}",
            sessionId,
            epoch,
            DEGRADED,
            LIVE,
            ANSWERED_CAUSE,
            attempt,
            TimeUnit.NANOSECONDS.toMillis(nanoTime() - degradedSinceNanos),
        )
        metrics.providerReconnectSucceeded()
        listener.onLive()
    }

    private fun degrade(cause: String, backoff: Duration) {
        lastCause = cause
        if (!live) return
        live = false
        metrics.providerDegraded(this, noteId)
        degradedSinceNanos = nanoTime()
        log.warn(
            "전사 업체 상태: sessionId={}, epoch={}, from={}, to={}, cause={}, attempt={}, backoffMs={}",
            sessionId,
            epoch,
            LIVE,
            DEGRADED,
            cause,
            attempts,
            backoff.toMillis(),
        )
        listener.onDegraded()
    }

    private fun alertIfDegradedTooLong() {
        if (live || degradedReported) return
        val degradedNanos = nanoTime() - degradedSinceNanos
        if (degradedNanos < DEGRADED_ALERT_AFTER.toNanos()) return
        degradedReported = true
        log.error(
            "전사 업체가 오래 멈췄습니다: sessionId={}, epoch={}, degradedMs={}, attempts={}, lastCause={}",
            sessionId,
            epoch,
            TimeUnit.NANOSECONDS.toMillis(degradedNanos),
            attempts,
            lastCause,
        )
    }

    private fun responseTimeoutBytes(): Long =
        properties.responseTimeout.toMillis() * CaptureContract.SAMPLE_RATE / 1_000 * CaptureContract.BYTES_PER_SAMPLE

    companion object {
        /** 전면 장애 뒤 모든 회의가 같은 박자로 두드리면 업체 분당 연결 상한(100회)에 닿습니다. */
        fun reconnectDelay(backoff: Duration): Duration =
            Duration.ofNanos((backoff.toNanos() * ThreadLocalRandom.current().nextDouble(0.5, 1.0)).toLong())

        private const val POLL_MILLIS = 250L
        private val MIN_BACKOFF: Duration = Duration.ofSeconds(1)
        private val MAX_BACKOFF: Duration = Duration.ofSeconds(30)
        private val DEGRADED_ALERT_AFTER: Duration = Duration.ofSeconds(60)
        private const val LIVE = "LIVE"
        private const val DEGRADED = "DEGRADED"
        private const val CONTEXT_REJECTED_REASON = "contextRejected"
        private const val BAD_REQUEST_CODE = "400"
        private const val CONNECT_FAILED_CAUSE = "connectFailed"
        private const val ANSWERED_CAUSE = "answered"

        private const val CATCH_UP_SAMPLES = 3L * CaptureContract.SAMPLE_RATE

        private fun streamMsOf(bytes: Long): Long =
            bytes / CaptureContract.BYTES_PER_SAMPLE * 1_000 / CaptureContract.SAMPLE_RATE
    }
}
