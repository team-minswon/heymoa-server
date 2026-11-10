package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptGap
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 부착 하나가 받은 조각을 업체 갈래로 가른다. 중복을 거르고, 캡처 원점을 정하고, 쉬던 부착이면 주인인지 확인되는 동안 든다.
 *
 * 원점과 주인 재확인은 [held] 모니터 하나를 같이 쓴다. 잠금 순서는 [held] → `branch.lock` 이다 — 원점을 정하는 스레드가 [held]
 * 안에서 [route] 를 부르고, 거기서 [onGap] 이 발화·공백 쪽의 `branch.lock` 으로 간다. 반대 방향으로 잡는 경로를 만들지 않는다.
 */
internal class ChunkRouter(
    attached: AttachedTranscriptionSession,
    private val userId: String,
    /** 브라우저가 이 다음 번호부터 다시 보낸다. */
    private val durableThroughAtAttach: Int,
    private val reconcile: Thread,
    private val branch: SonioxBranch,
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val audioIngestHandler: AudioIngestHandler,
    private val waits: TranscriptionWaits,
    private val idleAfter: Duration,
    private val clock: Clock,
    /** 이 서버의 앞 에포크 갈래들이 업체로 보낸 가장 큰 번호. */
    private val priorSentThrough: () -> Int,
    private val onGap: (TranscriptGap.Kind, Long, Long) -> Unit,
    /** 쉬던 부착에 조각이 다시 왔다. 따로 띄운 스레드에서 부른다. 주인이면 [releaseHeld] 로 푼다. */
    private val onResume: (idleMs: Long) -> Unit,
) {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val sessionId = attached.sessionId
    private val noteId = attached.noteId
    private val epoch = attached.epoch
    private val noteOffsetMs = attached.noteOffsetMs
    private val transcribedThroughMs = attached.transcribedThroughMs

    @Volatile
    var lastChunkAtMillis = clock.millis()
        private set

    /** 쉬다 다시 온 조각. 주인인지 확인하는 동안 업체로 안 보내고 든다. */
    private val held = ArrayList<Chunk>()

    @Volatile
    var checkingOwner = false
        private set

    /** 쉬다 다시 오기 전까지 받은 최대 번호. 그 뒤 조각은 닫힌 세션에 온 것이라 저장 여부를 따지지 않는다. */
    @Volatile
    var highestBeforeResume = durableThroughAtAttach
        private set

    /**
     * 원점을 모르는데 앞 조각이 있었거나(ACK 됐거나, 첫 올리기 전에 발화가 남음) 브라우저가 가진 가장 앞 조각보다 실시간이
     * 먼저 왔다. 대조가 끝난 뒤 행을 다시 읽고, 행에도 없으면 그 가장 앞 조각이 올 때까지 업체 몫 조각을 [awaitingOrigin] 에
     * 든다 — 원점은 한 번 적히면 안 바뀌므로 먼저 온 실시간 조각으로 정하면 앞 구간만큼 발화가 앞당겨지고, 전사 커서와
     * 견주면 새 소리를 이미 전사된 것으로 버린다. [held] 로 잠근다.
     */
    private var originPending = attached.captureOriginSamples == null &&
        (durableThroughAtAttach >= 0 || transcribedThroughMs != null)
    private val awaitingOrigin = ArrayList<Chunk>()
    private val resolvingOrigin = AtomicBoolean()

    /** 받는 스레드가 첫 조각의 원점을 적고 그 조각을 업체로 넘기는 중이다. 마무리가 기다린다. */
    @Volatile
    private var fixingFirstOrigin = false

    /** 원점을 행에 못 적고 이 부착만 그 값으로 센다. 미룬 저장 주기가 다시 적는다. */
    @Volatile
    private var originUnstored = false

    /** 받은 조각 중 가장 앞 캡처. 원점을 정할 때만 쓴다. */
    @Volatile
    private var receivedFirstCapture: Long? = null

    /** 브라우저는 `resendFromSeq` 부터 보내지만 실시간을 먼저, 밀린 것을 뒤에 보낸다. */
    private val firstResentArrived = CountDownLatch(1)

    /** 받는 스레드 하나만 쓴다(STOMP 수신 순서 보존). */
    private val received = ChunkSeqCoverage(durableThroughAtAttach)

    @Volatile
    var highestChunkSeq = durableThroughAtAttach
        private set

    /**
     * 세션에 적힌 캡처 원점. 정해지면 안 바뀐다 — 부착이 바뀌어도, 화자 분리가 읽어도 같은 값이어야 좌표가 안 갈린다. 정하는 것은
     * [fixOrigin] 하나다.
     */
    @Volatile
    private var captureOriginSamples = attached.captureOriginSamples

    @Volatile
    private var captureEndSamples = -1L

    /** 받은 끝을 늘린 조각마다 그 끝과 받은 시각. 확정 지연을 발화 끝이 든 조각에서 잰다. */
    private val arrivals = ArrayDeque<Arrival>()

    @Volatile
    var audioBytes = 0L
        private set

    /** 이 부착이 업체에 처음 보낸 소리의 자리(캡처 샘플). 새 스트림이 어디부터 들었나. */
    @Volatile
    var providerFromSamples: Long? = null
        private set

    /**
     * 처음 받는 번호면 받아 [store] 로 S3 쪽에 넘기고 업체 몫을 가른다. 다시 붙은 브라우저는 실시간 조각을 먼저, 밀린 조각을 뒤에
     * 보내 번호가 거꾸로 온다. 받은 최대보다 앞 번호는 밀린 조각이라 S3 에만 간다 — 업체 스트림에 섞으면 업체 시계가 캡처와
     * 어긋난다. 그래서 업체는 번호가 오르는 조각만 받는다.
     */
    fun accept(chunkSeq: Int, captureSamples: Long, audio: ByteArray, store: (late: Boolean) -> Unit): Boolean {
        val now = clock.millis()
        val idleMs = now - lastChunkAtMillis
        lastChunkAtMillis = now
        if (idleMs >= idleAfter.toMillis()) {
            synchronized(held) {
                highestBeforeResume = highestChunkSeq
                checkingOwner = true
            }
            startSessionThread("transcription-resume-$sessionId", noteId, userId) { onResume(idleMs) }
        }
        if (received.covers(chunkSeq)) return false
        received.add(chunkSeq, chunkSeq)
        val late = chunkSeq < highestChunkSeq
        if (!late) highestChunkSeq = chunkSeq
        receivedFirstCapture = minOf(receivedFirstCapture ?: captureSamples, captureSamples)
        if (chunkSeq == durableThroughAtAttach + 1) firstResentArrived.countDown()
        val endSamples = captureSamples + MeetingAxis.samplesOf(audio.size.toLong())
        if (endSamples > captureEndSamples) {
            captureEndSamples = endSamples
            synchronized(arrivals) {
                arrivals.addLast(Arrival(endSamples, System.nanoTime()))
                if (arrivals.size > MAX_ARRIVALS) arrivals.removeFirst()
            }
        }
        audioBytes += audio.size
        store(late)
        val chunk = Chunk(chunkSeq, captureSamples, audio, late)
        synchronized(held) {
            if (captureOriginSamples == null && !originPending && chunkSeq != durableThroughAtAttach + 1) {
                originPending = true
                startOriginResolver()
            }
            if (originPending) {
                awaitingOrigin += chunk
                return true
            }
        }
        // 브라우저가 가진 가장 앞 조각이다. 받는 스레드 하나만 여기 오고, 보류 중이 아니라 겨룰 해석기도 없다
        if (captureOriginSamples == null) {
            fixingFirstOrigin = true
            try {
                captureOriginSamples = fixOrigin(captureSamples)
                route(chunk)
            } finally {
                fixingFirstOrigin = false
            }
            return true
        }
        route(chunk)
        return true
    }

    /** 원점이 정해진 뒤에만 부른다 — 회의 축으로 견준다. */
    private fun route(chunk: Chunk) {
        // 이미 발화로 저장된 소리다. 옛 부착은 S3 ACK 보다 앞서 업체로 보내므로 durable 다음부터 다시 온 조각 중
        // 앞쪽은 전사가 끝나 있다 — 다시 보내면 같은 말이 두 번 저장된다
        val (startMs, endMs) = meetingSpanOf(chunk)
        val transcribedThrough = transcribedThroughMs ?: Long.MIN_VALUE
        if (endMs <= transcribedThrough) return
        // 이 서버의 옛 갈래가 이미 보낸 소리다. 그 갈래가 finish 로 받아 적거나 UNANSWERED 로 남긴다
        if (chunk.chunkSeq <= priorSentThrough()) return
        if (chunk.late) {
            onGap(TranscriptGap.Kind.NOT_SENT, maxOf(startMs, transcribedThrough), endMs)
            return
        }
        synchronized(held) {
            if (checkingOwner) held += chunk else offerToProvider(chunk)
        }
    }

    /** 갈래가 끝내는 중이라 안 받으면 그 소리는 S3 에만 있다. */
    private fun offerToProvider(chunk: Chunk) {
        if (branch.offer(chunk.chunkSeq, chunk.captureSamples, chunk.audio)) {
            if (providerFromSamples == null) providerFromSamples = chunk.captureSamples
            return
        }
        val (startMs, endMs) = meetingSpanOf(chunk)
        onGap(TranscriptGap.Kind.NOT_SENT, startMs, endMs)
    }

    private fun meetingSpanOf(chunk: Chunk): Pair<Long, Long> = meetingMsOf(chunk.captureSamples) to
        meetingMsOf(chunk.captureSamples + MeetingAxis.samplesOf(chunk.audio.size.toLong()))

    /** 아직 주인이다. 든 조각을 받은 순서대로 보낸다. 잠근 채 보내야 뒤따라 온 조각이 앞지르지 않는다. */
    fun releaseHeld() = synchronized(held) {
        held.forEach(::offerToProvider)
        held.clear()
        checkingOwner = false
    }

    fun resolveOriginIfPending() {
        if (synchronized(held) { originPending }) startOriginResolver()
    }

    /** 대조가 끝난 뒤(성공·실패 모두) 원점을 정하고 든 조각을 받은 순서대로 가른다. */
    private fun startOriginResolver() {
        if (!resolvingOrigin.compareAndSet(false, true)) return
        startSessionThread("transcription-origin-$sessionId", noteId, userId) {
            reconcile.join()
            val rowOrigin = try {
                audioIngestHandler.captureOriginSamples(sessionId)
            } catch (exception: Exception) {
                log.warn(
                    "전사 원점 조회 실패: sessionId={}, exception={}",
                    sessionId,
                    exception.javaClass.simpleName,
                )
                null
            }
            if (rowOrigin == null &&
                !firstResentArrived.await(waits.originChunkWait.toMillis(), TimeUnit.MILLISECONDS)
            ) {
                log.warn(
                    "전사 원점 폴백: sessionId={}, epoch={}, firstSeq={}, reason=first_chunk_missing",
                    sessionId,
                    epoch,
                    durableThroughAtAttach + 1,
                )
            }
            // 받은 것이 행보다 앞이면 그 조각이 합본의 첫 오브젝트가 된다
            val origin = listOfNotNull(rowOrigin, receivedFirstCapture).minOrNull()?.let(::fixOrigin)
            val heldChunks = synchronized(held) {
                resolvingOrigin.set(false)
                // 정할 것이 없던 사이에 조각이 들었다. 그 조각으로 다시 정한다
                if (origin == null && awaitingOrigin.isNotEmpty()) {
                    startOriginResolver()
                    return@startSessionThread
                }
                captureOriginSamples = origin
                originPending = false
                awaitingOrigin.forEach(::route)
                awaitingOrigin.size.also { awaitingOrigin.clear() }
            }
            log.info(
                "전사 원점 결정 완료: sessionId={}, epoch={}, captureOriginSamples={}, heldChunkCount={}",
                sessionId,
                epoch,
                captureOriginSamples,
                heldChunks,
            )
        }
    }

    /**
     * 세션 행에 [candidate] 를 원점으로 적고 적힌 값을 돌려준다. 다른 부착이 먼저 적었으면 그 값이다. DB 가 안 되면 이 부착만
     * [candidate] 로 센다 — 화자 분리는 남은 첫 오브젝트로 떨어진다.
     */
    private fun fixOrigin(candidate: Long): Long = try {
        lifecycleHandler.fixCaptureOrigin(sessionId, candidate)
    } catch (exception: Exception) {
        log.warn(
            "전사 원점 기록 실패: sessionId={}, epoch={}, exception={}",
            sessionId,
            epoch,
            exception.javaClass.simpleName,
        )
        originUnstored = true
        candidate
    }

    /**
     * 못 적은 원점을 같은 값으로 다시 적는다. 그사이 다른 부착이 다른 값을 적었으면 이 부착은 제 값을 지킨다 — 도중에
     * 바꾸면 이미 낸 발화와 뒤 발화가 갈린다. 실패는 다음 리스 주기에 다시 한다.
     */
    fun retryStoreOrigin() {
        if (!originUnstored) return
        val origin = captureOriginSamples ?: return
        val stored = try {
            lifecycleHandler.fixCaptureOrigin(sessionId, origin)
        } catch (_: Exception) {
            return
        }
        originUnstored = false
        if (stored != origin) {
            log.warn(
                "전사 원점 기록 무시: sessionId={}, epoch={}, captureOriginSamples={}, " +
                    "storedOriginSamples={}, reason=already_stored",
                sessionId,
                epoch,
                origin,
                stored,
            )
        }
    }

    /** 원점을 정하는 중이면 든 조각이 업체로 갈 때까지 기다린다. 먼저 닫으면 갈래가 그 조각을 거절한다. */
    fun awaitOrigin() {
        val deadline = System.nanoTime() + waits.originSettle.toNanos()
        while ((fixingFirstOrigin || synchronized(held) { originPending }) &&
            System.nanoTime() < deadline
        ) {
            Thread.sleep(ORIGIN_POLL_MILLIS)
        }
    }

    fun captureSpanSamples(): Long {
        val origin = captureOriginSamples ?: return 0
        return (captureEndSamples - origin).coerceAtLeast(0)
    }

    /** 지금까지 받은 소리의 끝(회의 축). */
    fun receivedEndMs(): Long = meetingMsOf(captureEndSamples)

    /** 발화 끝 소리가 이 부착에 들어온 뒤 지금까지. 이 부착이 그 소리를 안 받았으면(옛 갈래의 발화) 잴 수 없다. */
    fun finalLatency(endedAtMs: Long): Duration? {
        val arrivedAt = synchronized(arrivals) { arrivedAtNanos(arrivals, endedAtMs, ::meetingMsOf) } ?: return null
        return Duration.ofNanos(System.nanoTime() - arrivedAt)
    }

    fun meetingMsOf(captureSamples: Long): Long {
        val origin = captureOriginSamples ?: captureSamples
        return MeetingAxis.toMeetingMs(
            captureSamples = (captureSamples - origin).coerceAtLeast(0),
            sampleRate = CaptureContract.SAMPLE_RATE,
            noteOffsetMs = noteOffsetMs,
        )
    }

    private class Chunk(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray, val late: Boolean)

    private companion object {
        const val ORIGIN_POLL_MILLIS = 20L

        /** 확정 지연을 잴 수 있는 창. 조각이 100ms 면 1분이다. 발화는 그보다 짧다. */
        const val MAX_ARRIVALS = 600
    }
}

/** 받은 끝을 [endSamples] 까지 늘린 조각이 [atNanos]([System.nanoTime]) 에 들어왔다. */
internal class Arrival(val endSamples: Long, val atNanos: Long)

/** 발화 끝 [endedAtMs] 소리를 처음 실은 조각이 들어온 때. 뒤 조각이 늦게 와도 앞 발화의 지연은 안 줄어든다. */
internal fun arrivedAtNanos(arrivals: Iterable<Arrival>, endedAtMs: Long, meetingMsOf: (Long) -> Long): Long? =
    arrivals.firstOrNull { meetingMsOf(it.endSamples) >= endedAtMs }?.atNanos
