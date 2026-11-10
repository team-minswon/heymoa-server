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

/**
 * 부착 하나의 전사 갈래. 정본(S3) 옆에 붙어 있고 정본을 절대 막지 않는다.
 *
 * 자기 스레드와 자기 줄을 가진다. 업체가 매달리면 이 스레드만 멈추고(전송 2초 제한), 끊기거나 거부하면
 * 녹음이 끝날 때까지 1→30초 백오프(지터 포함)로 다시 연다. 줄에는 마지막 3초만 남기고(붙어 있어도 보내기가
 * 밀리면 같다), 넘친 앞부분과 끝날 때 못 보낸 줄은 전사 공백([TranscriptGap.Kind.TRIM])으로 알린다 — 소리는 S3 에 있다.
 *
 * 업체 오류는 세션을 끝내지 않는다. [Listener.onState] 로 DEGRADED 를 알릴 뿐이다. LIVE 는 새 스트림이 처음
 * 답했을 때다 — 연결만 열리고 아무 답이 없는 먹통을 LIVE 로 보지 않는다.
 *
 * 토큰 좌표. 업체의 `start_ms` 는 스트림마다 0 부터이고 그 스트림이 받은 바이트로 센다. 보낸 조각의 캡처
 * 위치를 [StreamClock] 에 적어 되짚는다 — 따라잡기로 앞을 버렸거나 캡처가 끊긴 조각을 보냈어도 좌표가 안 밀린다.
 * 스트림을 바꾸기 전에 옛 시계로 남은 발화를 먼저 낸다([Listener.onStreamEnded]).
 */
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
    /** 연결을 열 때마다 부른다(첫 연결·재연결·재개). 던지면 맥락 없이 연다 — 맥락 때문에 녹음이 안 시작되면 안 된다. */
    private val contextOf: (String) -> TranscriptionContext = { TranscriptionContext.EMPTY },
) {
    private val log = LoggerFactory.getLogger(javaClass)

    interface Listener {
        /** 캡처 위치를 회의 축 ms 로. */
        fun meetingMsOf(captureSamples: Long): Long

        /** [toMeetingMs] 는 이 스트림의 시각을 회의 축으로 옮긴다. [lock] 안에서 불린다. */
        fun onTokens(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long)

        /** 스트림 하나가 끝났다. 남은 확정 토큰을 [toMeetingMs] 로 낸다. [lock] 안에서 불린다. */
        fun onStreamEnded(toMeetingMs: (Long) -> Long)

        fun onState(live: Boolean)

        /** 업체가 못 들은 구간(회의 축). */
        fun onGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long)

        /** 업체 소켓에 넘겼다. 전사 갈래 스레드에서 불린다. */
        fun onSent(chunkSeq: Int)
    }

    private class Frame(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray)

    /** 토큰 처리와 스트림 교체를 한 줄로 세운다. 부착이 발화 상태를 이 잠금으로 지킨다. */
    val lock = ReentrantLock()

    private val queue = LinkedBlockingDeque<Frame>()
    private val done = CountDownLatch(1)

    @Volatile
    private var closing = false

    @Volatile
    private var finishing = false

    @Volatile
    private var broken: String? = null

    /** 업체가 맥락 때문에 시작을 거절했다. 이 갈래는 그 뒤로 맥락 없이 연다 — 같은 맥락을 다시 보내 같은 거절을 되풀이하지 않는다. */
    @Volatile
    private var contextRejected = false

    /** 지금 스트림을 맥락과 함께 열었는지, 그리고 업체가 토큰으로 답한 적이 있는지. [lock] 안에서 읽고 쓴다. */
    private var streamHasContext = false
    private var streamAnswered = false

    private var connection: SonioxRealtimeTranscriptionConnection? = null

    /** 지금 스트림의 번호. 교체된 스트림이 늦게 보내는 이벤트를 버린다. [lock] 안에서만 바꾼다. */
    private var streamSeq = 0
    private var clock: StreamClock? = null

    @Volatile
    private var finished = CountDownLatch(1)
    private var backoff = MIN_BACKOFF
    private var nextConnectAtNanos = 0L
    private var lastSentAtNanos = nanoTime()
    private var lastKeepaliveAtNanos = 0L
    private var live = true

    /** 마지막으로 답을 들은 뒤 연 횟수. 답을 들으면 0 으로 돌아간다. */
    private var attempts = 0
    private var lastCause = ""
    private var degradedSinceNanos = 0L
    private var degradedReported = false

    /** 따라잡기로 버렸지만 아직 알리지 않은 구간. 다시 열 때마다 한 번 알린다 — 250ms 마다 알리면 소음이다. */
    private var trimmedFrom: Long? = null
    private var trimmedTo = 0L

    private val thread = Thread.ofVirtual().name("transcription-soniox-$sessionId").unstarted { logContext(::run) }

    fun start() = thread.start()

    /** 갈래 스레드도 업체 콜백 스레드도 요청 밖이라 MDC 가 비어 있다. 갈래의 줄이 노트 타임라인에 들게 안에서 싣는다. */
    private fun logContext(block: () -> Unit) =
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = block)

    /** 막지 않는다. 끝내는 중이라 안 받았으면 false. */
    fun offer(chunkSeq: Int, captureSamples: Long, audio: ByteArray): Boolean {
        if (closing || finishing) return false
        queue.add(Frame(chunkSeq, captureSamples, audio))
        return true
    }

    /** 남은 소리를 보내고 업체의 `finished` 를 [timeout] 까지 기다린다. 못 받으면 닫고 false. */
    fun finish(timeout: Duration): Boolean {
        finishing = true
        if (!done.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("전사 갈래 종료 응답 실패: sessionId={}, reason=timeout, timeoutMs={}", sessionId, timeout.toMillis())
            close()
            return false
        }
        return true
    }

    /** 남은 확정 토큰만 내고 닫는다. [await] 까지 스트림이 다 닫히기를 기다린다 — 그 뒤로는 업체 응답이 안 온다. */
    fun close(await: Duration = Duration.ZERO) {
        closing = true
        thread.interrupt()
        if (!await.isZero && !done.await(await.toMillis(), TimeUnit.MILLISECONDS)) {
            // 그 뒤로 온 업체 응답은 이음매를 안 거친다. 드문 일이라 알리기만 한다
            log.warn("전사 갈래 종료 실패: sessionId={}, reason=timeout, timeoutMs={}", sessionId, await.toMillis())
        }
    }

    private fun run() {
        try {
            loop()
        } catch (_: InterruptedException) {
            // close() 가 깨웠다
        } catch (exception: Exception) {
            log.error("전사 갈래가 예기치 않게 멈췄습니다: sessionId={}", sessionId, exception)
        } finally {
            // 깨운 표시를 지운다. 남은 발화 저장이 인터럽트된 스레드에서 DB 커넥션을 못 받는다
            try {
                Thread.interrupted()
                // 백오프 중 끝났거나 finish 가 시한을 넘었다. 한 번도 안 보낸 소리도 버린 줄이다 — 소리는 S3 에 있다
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
                    // 장애가 아니다. 백오프도 DEGRADED 도 없이 곧바로 맥락 없이 다시 연다
                    dropStream(reason = null)
                } else {
                    dropStream(it)
                }
                continue
            }
            val current = connection
            if (current == null) {
                // 끝내는 중이어도 백오프 중이 아니면 한 번은 열어 꼬리를 전사한다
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
            // 붙어 있어도 보내기가 밀리면 같은 규칙이다. 보낸 조각 사이에 끼므로 모으지 않고 곧바로 알린다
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
        // broken 을 여기서 지우지 않는다. connect 가 돌아오기 전에 온 업체 오류(맥락 거절)를 잃는다. dropStream 이 이미 지웠다
        finished = CountDownLatch(1)
        lastSentAtNanos = nanoTime()
    }

    private fun send(current: SonioxRealtimeTranscriptionConnection, frame: Frame) {
        // 업체가 방금 끊었다고 알려 왔으면 이 조각은 새 스트림 몫이다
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
        // 벽시계가 아니라 보낸 소리의 길이로 잰다. 업체가 받기만 하고 아무것도 안 보내는 먹통을 잡는다
        if (current.unansweredAudioBytes() > responseTimeoutBytes()) dropStream("noResponse")
    }

    private fun keepaliveIfIdle(current: SonioxRealtimeTranscriptionConnection) {
        val now = nanoTime()
        val idleAfter = properties.keepalive.idleAfter.toNanos()
        val idle = now - lastSentAtNanos
        when {
            // 업체가 스트림 길이로 과금한다. 조용히 닫고, 소리가 다시 오면 그때 연다(실패가 아니다)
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

    /**
     * 지금 스트림을 버린다. [reason] 이 있으면 장애다 — DEGRADED 를 알리고 백오프 뒤 다시 연다.
     * 버리기 전에 옛 원점으로 남은 발화를 내고, 업체가 답하지 않은 꼬리를 공백으로 알린다.
     * 그 뒤에 온 옛 스트림의 이벤트는 번호가 달라 버려진다.
     */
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

    /** 마지막으로 답한 곳부터 마지막으로 보낸 곳까지. 업체는 그 소리를 듣고 영영 답하지 않았다. */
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

    /**
     * 회의 맥락([contextOf])을 싣은 스트림이 한 번도 답하기 전에 업체가 요청 오류(400)를 보냈다. 업체가 오류 원인을 따로 알리지 않아 맥락 때문이라고
     * 단정할 수는 없지만, 맥락 없이 한 번 다시 열어 보는 비용은 연결 하나다. 운영자가 정한 전역 힌트(`SONIOX_CONTEXT_*`)는
     * 빼지 않는다 — 회의 맥락이 비었으면 재시도하지 않는다. [lock] 안에서 부른다.
     */
    private fun rejectsContext(event: SonioxRealtimeTranscriptionEvent.Error): Boolean =
        !contextRejected && streamHasContext && !streamAnswered && event.code == BAD_REQUEST_CODE

    /**
     * 끊긴 동안 쌓인 줄에서 마지막 3초만 남긴다. 새 스트림에 몰아 보내면 따라잡는다.
     * 다시 붙은 브라우저가 가장 새 3초만 실시간으로 보내는 것과 같은 규칙이다 — 업체는 몰아 보낸
     * 소리를 약 1.2배속으로만 처리해 밀린 양의 약 5배 동안 자막이 늦는다.
     */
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

    /** 업체 스트림 하나를 가르는 짧은 값. 세션 안에서만 다르면 된다 — 저장된 토큰을 스트림끼리 묶는 데만 쓴다. */
    private fun newStreamId(): String = "%08x".format(ThreadLocalRandom.current().nextInt())

    /** 시계는 조각을 하나 이상 보낸 뒤에만 있으므로 되짚기가 늘 된다. */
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
        listener.onState(true)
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
        listener.onState(false)
    }

    /** 재연결을 넘겨 오래 멈췄다. 받아쓰기가 없는 회의가 이어지고 있다 — 사람이 봐야 한다. */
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
        /**
         * 백오프 × [0.5, 1.0). 전면 장애 뒤 모든 회의가 같은 박자로 두드리면 업체 분당 연결 상한(100회)에 닿는다.
         */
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

        /** 끊겼다 붙을 때 새 스트림에 몰아 보내는 길이. */
        private const val CATCH_UP_SAMPLES = 3L * CaptureContract.SAMPLE_RATE

        private fun streamMsOf(bytes: Long): Long =
            bytes / CaptureContract.BYTES_PER_SAMPLE * 1_000 / CaptureContract.SAMPLE_RATE
    }
}
