package com.heymoa.transcription.application

import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.StreamClock
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 부착 하나의 **전사 갈래**. 정본(S3) 옆에 붙어 있고 정본을 절대 막지 않는다.
 *
 * 자기 스레드와 자기 줄을 가진다. 업체가 매달리면 이 스레드만 멈추고(전송 2초 제한), 끊기거나 거부하면
 * 녹음이 끝날 때까지 1→30초 백오프로 다시 연다. 그동안 줄에는 **마지막 5초**만 남기고, 넘친 앞부분은
 * 전사 공백으로 로그에 남긴다 — 소리는 S3 에 있으니 나중에 다시 전사할 수 있다.
 *
 * 업체 오류는 세션을 끝내지 않는다. [Listener.onState] 로 DEGRADED 를 알릴 뿐이다.
 *
 * **토큰 좌표.** 업체의 `start_ms` 는 스트림마다 0 부터이고 그 스트림이 받은 바이트로 센다. 보낸 조각의 캡처
 * 위치를 [StreamClock] 에 적어 되짚는다 — 따라잡기로 앞을 버렸거나 캡처가 끊긴 조각을 보냈어도 좌표가 안 밀린다.
 * 스트림을 바꾸기 전에 옛 시계로 남은 발화를 먼저 낸다([Listener.onStreamEnded]).
 */
class SonioxBranch(
    private val sessionId: String,
    private val client: SonioxRealtimeTranscriptionClient,
    private val properties: TranscriptionProperties.SonioxProperties,
    private val metrics: TranscriptionMetrics,
    private val listener: Listener,
) {
    interface Listener {
        /** 캡처 위치를 회의 축 ms 로. */
        fun meetingMsOf(captureSamples: Long): Long

        /** [toMeetingMs] 는 이 스트림의 시각을 회의 축으로 옮긴다. [lock] 안에서 불린다. */
        fun onTokens(tokens: List<SonioxRealtimeTranscriptionEvent.Token>, toMeetingMs: (Long) -> Long)

        /** 스트림 하나가 끝났다. 남은 확정 토큰을 [toMeetingMs] 로 낸다. [lock] 안에서 불린다. */
        fun onStreamEnded(toMeetingMs: (Long) -> Long)

        fun onState(live: Boolean)
    }

    private class Frame(val captureSamples: Long, val audio: ByteArray)

    private val log = LoggerFactory.getLogger(javaClass)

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

    private var connection: SonioxRealtimeTranscriptionConnection? = null

    /** 지금 스트림의 번호. 교체된 스트림이 늦게 보내는 이벤트를 버린다. [lock] 안에서만 바꾼다. */
    private var streamSeq = 0
    private var clock: StreamClock? = null

    @Volatile
    private var finished = CountDownLatch(1)
    private var backoff = MIN_BACKOFF
    private var nextConnectAtNanos = 0L
    private var lastSentAtNanos = System.nanoTime()
    private var lastKeepaliveAtNanos = 0L
    private var live = true

    private val thread = Thread.ofVirtual().name("transcription-soniox-$sessionId").unstarted(::run)

    fun start() = thread.start()

    /** 막지 않는다. */
    fun offer(captureSamples: Long, audio: ByteArray) {
        if (!closing && !finishing) queue.add(Frame(captureSamples, audio))
    }

    /** 남은 소리를 보내고 업체의 `finished` 를 [timeout] 까지 기다린다. 못 받아도 그냥 끝낸다. */
    fun finish(timeout: Duration) {
        finishing = true
        if (!done.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("전사 갈래가 종료 응답을 못 받고 닫습니다: sessionId={}, timeoutMs={}", sessionId, timeout.toMillis())
            close()
        }
    }

    /** 남은 확정 토큰만 내고 닫는다. 기다리지 않는다. */
    fun close() {
        closing = true
        thread.interrupt()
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
            Thread.interrupted()
            dropStream(reason = null)
            done.countDown()
        }
    }

    private fun loop() {
        while (!closing) {
            broken?.let {
                dropStream(it)
                continue
            }
            val current = connection
            if (current == null) {
                // 끝내는 중이어도 백오프 중이 아니면 한 번은 열어 꼬리를 전사한다
                if (finishing && (queue.isEmpty() || nextConnectAtNanos > System.nanoTime())) return
                if (queue.isEmpty()) {
                    queue.pollFirst(POLL_MILLIS, TimeUnit.MILLISECONDS)?.let(queue::addFirst)
                    continue
                }
                trimToCatchUp()
                val wait = nextConnectAtNanos - System.nanoTime()
                if (wait > 0) {
                    Thread.sleep(minOf(TimeUnit.NANOSECONDS.toMillis(wait) + 1, POLL_MILLIS))
                    continue
                }
                openStream()
                continue
            }
            if (finishing && queue.isEmpty()) {
                finishStream(current)
                return
            }
            val frame = queue.pollFirst(POLL_MILLIS, TimeUnit.MILLISECONDS)
            if (frame == null) {
                keepaliveIfIdle(current)
                continue
            }
            send(current, frame)
        }
    }

    private fun openStream() {
        val seq = lock.withLock { streamSeq }
        val opened = try {
            client.connect(CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) { onProviderEvent(seq, it) }
        } catch (exception: Exception) {
            metrics.providerConnectFailed()
            log.warn(
                "전사 업체 연결 실패, {}초 뒤 다시 엽니다: sessionId={}, exception={}",
                backoff.seconds,
                sessionId,
                exception.javaClass.simpleName,
            )
            setLive(false)
            scheduleReconnect()
            return
        }
        metrics.providerConnectSucceeded()
        connection = opened
        broken = null
        finished = CountDownLatch(1)
        lastSentAtNanos = System.nanoTime()
        setLive(true)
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
        lastSentAtNanos = System.nanoTime()
        // 벽시계가 아니라 **보낸 소리의 길이**로 잰다. 업체가 받기만 하고 아무것도 안 보내는 먹통을 잡는다
        if (current.unansweredAudioBytes() > responseTimeoutBytes()) dropStream("noResponse")
    }

    private fun keepaliveIfIdle(current: SonioxRealtimeTranscriptionConnection) {
        val now = System.nanoTime()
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
     * 버리기 **전에** 옛 원점으로 남은 발화를 낸다. 그 뒤에 온 옛 스트림의 이벤트는 번호가 달라 버려진다.
     */
    private fun dropStream(reason: String?) {
        lock.withLock {
            clock?.let { listener.onStreamEnded(meetingMsOf(it)) }
            clock = null
            streamSeq++
        }
        broken = null
        val dropped = connection ?: return
        connection = null
        runCatching { dropped.close() }
        if (reason == null) return
        metrics.providerReconnectFailed()
        log.warn("전사 업체 스트림을 버리고 다시 엽니다: sessionId={}, reason={}", sessionId, reason)
        setLive(false)
        scheduleReconnect()
    }

    private fun onProviderEvent(seq: Int, event: SonioxRealtimeTranscriptionEvent) {
        lock.withLock {
            if (seq != streamSeq) return
            when (event) {
                is SonioxRealtimeTranscriptionEvent.Tokens -> {
                    backoff = MIN_BACKOFF
                    clock?.let { listener.onTokens(event.tokens, meetingMsOf(it)) }
                }

                SonioxRealtimeTranscriptionEvent.Finished -> finished.countDown()

                is SonioxRealtimeTranscriptionEvent.Error -> if (finishing) {
                    finished.countDown()
                } else {
                    broken = "providerError:${event.code}:${event.type}"
                }

                is SonioxRealtimeTranscriptionEvent.Closed -> if (finishing) {
                    finished.countDown()
                } else {
                    broken = "providerClosed:${event.statusCode}"
                }
            }
        }
    }

    /**
     * 끊긴 동안 쌓인 줄에서 **마지막 5초만** 남긴다. 새 스트림에 몰아 보내면 따라잡는다.
     * 넘친 앞부분은 업체가 영영 못 듣는다 — 그 캡처 구간을 남겨 사후 재전사가 찾게 한다.
     */
    private fun trimToCatchUp() {
        val newest = queue.peekLast() ?: return
        val keepFrom = newest.captureSamples - CATCH_UP_SAMPLES
        var gapFrom: Long? = null
        var gapTo = 0L
        while (true) {
            val oldest = queue.peekFirst() ?: break
            if (oldest.captureSamples >= keepFrom) break
            queue.pollFirst()
            if (gapFrom == null) gapFrom = oldest.captureSamples
            gapTo = oldest.captureSamples + MeetingAxis.samplesOf(oldest.audio.size.toLong())
        }
        gapFrom?.let {
            log.warn(
                "전사 공백: sessionId={}, fromMeetingMs={}, toMeetingMs={}",
                sessionId,
                listener.meetingMsOf(it),
                listener.meetingMsOf(gapTo),
            )
        }
    }

    /** 시계는 조각을 하나 이상 보낸 뒤에만 있으므로 되짚기가 늘 된다. */
    private fun meetingMsOf(clock: StreamClock): (Long) -> Long =
        { streamMs -> listener.meetingMsOf(checkNotNull(clock.captureSamplesAt(streamMs))) }

    private fun scheduleReconnect() {
        nextConnectAtNanos = System.nanoTime() + backoff.toNanos()
        backoff = minOf(backoff.multipliedBy(2), MAX_BACKOFF)
    }

    private fun setLive(value: Boolean) {
        if (live == value) return
        live = value
        listener.onState(value)
        if (value) metrics.providerReconnectSucceeded()
    }

    private fun responseTimeoutBytes(): Long =
        properties.responseTimeout.toMillis() * CaptureContract.SAMPLE_RATE / 1_000 * CaptureContract.BYTES_PER_SAMPLE

    private companion object {
        const val POLL_MILLIS = 250L
        val MIN_BACKOFF: Duration = Duration.ofSeconds(1)
        val MAX_BACKOFF: Duration = Duration.ofSeconds(30)

        /** 끊겼다 붙을 때 새 스트림에 몰아 보내는 길이. 흔한 재연결(1초 미만)은 전부 따라잡는다. */
        const val CATCH_UP_SAMPLES = 5L * CaptureContract.SAMPLE_RATE
    }
}
