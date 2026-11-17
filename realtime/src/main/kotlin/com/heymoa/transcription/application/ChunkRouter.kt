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

internal class ChunkRouter(
    attached: AttachedTranscriptionSession,
    private val userId: String,
    private val durableThroughAtAttach: Int,
    private val reconcile: Thread,
    private val branch: SonioxBranch,
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val audioIngestHandler: AudioIngestHandler,
    private val waits: TranscriptionWaits,
    private val idleAfter: Duration,
    private val clock: Clock,
    private val priorSentThrough: () -> Int,
    private val onGap: (TranscriptGap.Kind, Long, Long) -> Unit,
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

    private val held = ArrayList<Chunk>()

    @Volatile
    var checkingOwner = false
        private set

    @Volatile
    var highestBeforeResume = durableThroughAtAttach
        private set

    private var originPending = attached.captureOriginSamples == null &&
        (durableThroughAtAttach >= 0 || transcribedThroughMs != null)
    private val awaitingOrigin = ArrayList<Chunk>()
    private val resolvingOrigin = AtomicBoolean()

    @Volatile
    private var fixingFirstOrigin = false

    @Volatile
    private var originUnstored = false

    @Volatile
    private var receivedFirstCapture: Long? = null

    private val firstResentArrived = CountDownLatch(1)

    private val received = ChunkSeqCoverage(durableThroughAtAttach)

    @Volatile
    var highestChunkSeq = durableThroughAtAttach
        private set

    @Volatile
    private var captureOriginSamples = attached.captureOriginSamples

    @Volatile
    private var captureEndSamples = -1L

    private val arrivals = ArrayDeque<Arrival>()

    @Volatile
    var audioBytes = 0L
        private set

    @Volatile
    var providerFromSamples: Long? = null
        private set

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

    private fun route(chunk: Chunk) {
        val (startMs, endMs) = meetingSpanOf(chunk)
        val transcribedThrough = transcribedThroughMs ?: Long.MIN_VALUE
        if (endMs <= transcribedThrough) return
        if (chunk.chunkSeq <= priorSentThrough()) return
        if (chunk.late) {
            onGap(TranscriptGap.Kind.NOT_SENT, maxOf(startMs, transcribedThrough), endMs)
            return
        }
        synchronized(held) {
            if (checkingOwner) held += chunk else offerToProvider(chunk)
        }
    }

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

    fun releaseHeld() = synchronized(held) {
        held.forEach(::offerToProvider)
        held.clear()
        checkingOwner = false
    }

    fun resolveOriginIfPending() {
        if (synchronized(held) { originPending }) startOriginResolver()
    }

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
            val origin = listOfNotNull(rowOrigin, receivedFirstCapture).minOrNull()?.let(::fixOrigin)
            val heldChunks = synchronized(held) {
                resolvingOrigin.set(false)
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

    fun receivedEndMs(): Long = meetingMsOf(captureEndSamples)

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

        const val MAX_ARRIVALS = 600
    }
}

internal class Arrival(val endSamples: Long, val atNanos: Long)

internal fun arrivedAtNanos(arrivals: Iterable<Arrival>, endedAtMs: Long, meetingMsOf: (Long) -> Long): Long? =
    arrivals.firstOrNull { meetingMsOf(it.endSamples) >= endedAtMs }?.atNanos
