package com.heymoa.transcription.application

import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class AttachmentContext(
    val properties: TranscriptionProperties,
    val waits: TranscriptionWaits,
    val clock: Clock,
    val metrics: TranscriptionMetrics,
    val sonioxClient: SonioxRealtimeTranscriptionClient,
    val transcriptionContext: TranscriptionContextPort,
    val audioIngestHandler: AudioIngestHandler,
    val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    val handoverHandler: TranscriptionHandoverHandler,
    val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    val eventPublisher: ApplicationEventPublisher,
    val gapRepository: TranscriptGapRepository,
    val providerSentThrough: ConcurrentHashMap<String, ConcurrentHashMap<Int, Int>>,
    val orphans: MutableSet<TranscriptionAttachment>,
)

internal class TranscriptionAttachment(
    val userId: String,
    val socketId: String,
    val sink: TranscriptionAttachmentSink,
    attached: AttachedTranscriptionSession,
    resendFromSeq: Int?,
    reconcile: Thread,
    context: AttachmentContext,
    private val onBufferFull: (TranscriptionAttachment) -> Unit,
    private val onResume: (TranscriptionAttachment, idleMs: Long) -> Unit,
) : SonioxBranch.Listener {
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val properties = context.properties
    private val waits = context.waits
    private val clock = context.clock
    private val metrics = context.metrics
    private val lifecycleHandler = context.lifecycleHandler
    private val providerSentThrough = context.providerSentThrough
    private val orphans = context.orphans

    val sessionId = attached.sessionId
    val noteId = attached.noteId
    val epoch = attached.epoch
    val traffic = attached.traffic
    private val sessionStartedAt = attached.startedAt
    private val attachedAtNanos = System.nanoTime()
    val gaps = TranscriptGapRecorder(sessionId, epoch, context.gapRepository)

    @Volatile
    var providerFinishMs: Long? = null
        private set

    val durableThroughAtAttach = maxOf(attached.durableThroughSeq, (resendFromSeq ?: 0) - 1)

    private val claimed = AtomicBoolean()

    val isClaimed: Boolean get() = claimed.get()

    @Volatile
    var draining = false

    @Volatile
    private var endpoint: CountDownLatch? = null

    @Volatile
    var ended = false

    private var leasePaused = false

    var heardWords = false
        private set

    val durable = if (context.audioIngestHandler.enabled) {
        DurableAudioWriter(
            noteId,
            userId,
            sessionId,
            epoch,
            durableThroughAtAttach,
            context.audioIngestHandler,
            clock,
            properties.audio.bufferLimit.toBytes(),
            waits,
            onAck = { emit(TranscriptionStreamEvent.Ack(it)) },
            onOverflow = { onBufferFull(this) },
        )
    } else {
        null
    }

    val branch = SonioxBranch(
        sessionId,
        epoch,
        context.sonioxClient,
        properties.soniox,
        metrics,
        this,
        pollMillis = waits.poll.toMillis(),
        noteId = noteId,
        userId = userId,
        contextOf = context.transcriptionContext::contextOf,
    )

    val chunks = ChunkRouter(
        attached,
        userId,
        durableThroughAtAttach,
        reconcile,
        branch,
        lifecycleHandler,
        context.audioIngestHandler,
        waits,
        properties.lease.audioIdleAfter,
        clock,
        priorSentThrough = ::priorSentThrough,
        onGap = ::onGap,
        onResume = { onResume(this, it) },
    )

    val utterances = UtteranceWriter(
        sessionId,
        noteId,
        branch.lock,
        context.persistTranscriptSegmentHandler,
        metrics,
        traffic,
        context.eventPublisher,
        clock,
        emit = ::emit,
        showsPartial = ::showsPartial,
        finalLatency = chunks::finalLatency,
        onQueued = { if (ended) orphans += this },
        maxUtteranceLength = properties.utterance.maxLength,
    )

    private val receiver = attached.handoverFromEpoch?.let {
        HandoverReceiver(this, it, context.handoverHandler, metrics, waits, ::recordGap)
    }

    @Volatile
    var sender: HandoverSender? = null
        private set

    val takingOver: Boolean get() = receiver?.released == false

    private val meetingAxisTokens = receiver != null

    fun start() {
        durable?.start()
        branch.start()
        receiver?.watch()
    }

    fun claim(): Boolean = claimed.compareAndSet(false, true)

    fun <T> logContext(block: () -> T): T =
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = block)

    fun startLogged(name: String, block: () -> Unit): Thread = startSessionThread(name, noteId, userId, block)

    fun wantsLease(): Boolean {
        val lastChunkAgeMs = clock.millis() - chunks.lastChunkAtMillis
        val wanted = claimed.get() || draining || lastChunkAgeMs < properties.lease.audioIdleAfter.toMillis()
        if (wanted != leasePaused) return wanted
        leasePaused = !wanted
        if (wanted) {
            log.info("전사 리스 연장 재개: sessionId={}, epoch={}, lastChunkAgeMs={}", sessionId, epoch, lastChunkAgeMs)
        } else {
            log.info("전사 리스 연장 멈춤: sessionId={}, epoch={}, lastChunkAgeMs={}", sessionId, epoch, lastChunkAgeMs)
        }
        return wanted
    }

    fun renewLeaseOrHeld(onFailure: (Exception) -> Unit = {}): LeaseState = try {
        lifecycleHandler.renewLease(sessionId, epoch)
    } catch (exception: Exception) {
        onFailure(exception)
        LeaseState.HELD
    }

    fun storedThrough(chunkSeq: Int): Boolean = durable == null || durable.ackedThroughSeq >= chunkSeq

    fun accept(chunkSeq: Int, captureSamples: Long, audio: ByteArray): Boolean =
        chunks.accept(chunkSeq, captureSamples, audio) { late ->
            if (!draining) durable?.offer(chunkSeq, captureSamples, audio, late)
        }

    fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - attachedAtNanos)

    fun sessionElapsed(): Duration = sessionStartedAt?.let { Duration.between(it, clock.instant()) } ?: elapsed()

    fun awaitEndpoint(timeout: Duration): Boolean {
        val latch = CountDownLatch(1).also { endpoint = it }
        return try {
            latch.await(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } finally {
            endpoint = null
        }
    }

    fun finishProvider(timeout: Duration = waits.providerFinish) {
        val startedAt = System.nanoTime()
        chunks.awaitOrigin()
        branch.finish(timeout)
        providerFinishMs = millisSince(startedAt)
    }

    fun emit(event: TranscriptionStreamEvent): Boolean = runCatching { sink.emit(event) }
        .onFailure {
            log.debug("전사 이벤트 전송 실패: sessionId={}, eventType={}", sessionId, event.javaClass.simpleName)
        }
        .isSuccess

    fun startHandover(sender: HandoverSender) {
        this.sender = sender
    }

    fun endHandover(terminal: Boolean) {
        receiver?.end(terminal)
    }

    fun awaitHandoverCut(until: Long) {
        receiver?.awaitCut(until)
    }

    fun hasUnsaved(): Boolean = utterances.pendingCount() > 0 || gaps.hasUnsaved()

    fun keepIfUnsaved() {
        if (hasUnsaved()) orphans += this
    }

    fun flushDeferred() {
        utterances.flushPending()
        gaps.flush()
        chunks.retryStoreOrigin()
    }

    private fun showsPartial(): Boolean {
        val handingOver = sender?.let { it.cutMs == null } == true
        return !claimed.get() || endpoint != null || handingOver
    }

    override fun meetingMsOf(captureSamples: Long): Long = chunks.meetingMsOf(captureSamples)

    override fun onState(live: Boolean) {
        val state = if (live) {
            TranscriptionStreamEvent.CaptureState.State.LIVE
        } else {
            TranscriptionStreamEvent.CaptureState.State.DEGRADED
        }
        emit(TranscriptionStreamEvent.CaptureState(state))
    }

    override fun onTokens(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long) {
        if (tokens.any { it.isEndMarker }) endpoint?.countDown()
        val sender = sender
        if (sender?.cutMs != null) return
        val axis = if (meetingAxisTokens) SAME_AXIS else toMeetingMs
        val received = if (meetingAxisTokens) tokens.map { it.onMeetingAxis(toMeetingMs) } else tokens
        if (received.any { !it.isMarker }) heardWords = true
        if (receiver != null && !receiver.released) {
            receiver.take(received)
            return
        }
        val cutAt = sender?.cutIndex(received, axis)
        utterances.accept(if (cutAt == null) received else received.subList(0, cutAt + 1), axis)
        if (cutAt != null) sender.cutAtEndpoint()
    }

    override fun onGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
        if (receiver != null) receiver.gap(kind, fromMs, toMs) else recordGap(kind, fromMs, toMs)
    }

    private fun recordGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
        val cutMs = sender?.cutMs ?: Long.MAX_VALUE
        metrics.transcriptGap(kind, gaps.add(kind, fromMs, minOf(toMs, cutMs)), traffic)
        if (ended) keepIfUnsaved()
    }

    override fun onSent(chunkSeq: Int) {
        providerSentThrough.computeIfAbsent(sessionId) { ConcurrentHashMap() }.merge(epoch, chunkSeq, ::maxOf)
    }

    private fun priorSentThrough(): Int =
        providerSentThrough[sessionId]?.filterKeys { it < epoch }?.values?.maxOrNull() ?: -1

    override fun onStreamEnded(toMeetingMs: (Long) -> Long) {
        if (sender?.cutMs != null) return
        if (receiver?.onStreamEnded(ending = claimed.get()) == true) return
        utterances.drain(if (meetingAxisTokens) SAME_AXIS else toMeetingMs)
    }
}

internal fun startSessionThread(name: String, noteId: String, userId: String?, block: () -> Unit): Thread =
    Thread.ofVirtual().name(name).start {
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = block)
    }

internal val SAME_AXIS: (Long) -> Long = { it }
