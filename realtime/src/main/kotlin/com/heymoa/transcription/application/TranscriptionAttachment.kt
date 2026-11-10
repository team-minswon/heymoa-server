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

/** 부착이 쓰는 빈과 설정, 부착들이 나눠 쓰는 핸들러 상태. 핸들러가 한 벌 만들어 나눠 준다. */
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
    /** 이 인스턴스의 업체 갈래가 세션·에포크마다 보낸 가장 큰 조각 번호. 규칙은 핸들러의 같은 이름 필드에 있다. */
    val providerSentThrough: ConcurrentHashMap<String, ConcurrentHashMap<Int, Int>>,
    /** 끝났는데 DB 에 못 쓴 발화·공백이 남은 부착. 리스 주기가 계속 다시 쓴다. */
    val orphans: MutableSet<TranscriptionAttachment>,
)

/**
 * 세션 하나에 붙은 소켓 하나. 갈래가 둘이다 — 정본([durable])은 S3 로 가고 ACK 를 내고, 전사([branch])는 업체로 간다. 둘은 스레드도
 * 줄도 따로라 업체가 매달려도 정본이 안 멈춘다.
 *
 * 받은 조각은 [chunks] 가 가르고, 업체의 토큰은 이 클래스가 받아 [utterances] 로 넘긴다. 앞 에포크가 겹쳐서 넘겼으면 [receiver] 가
 * 이음매까지 들고, 이 부착이 겹쳐서 넘기는 중이면 [sender] 가 자른다. 끝내는 길은 [claim] 으로 하나만 탄다.
 */
internal class TranscriptionAttachment(
    val userId: String,
    val socketId: String,
    val sink: TranscriptionAttachmentSink,
    attached: AttachedTranscriptionSession,
    resendFromSeq: Int?,
    reconcile: Thread,
    context: AttachmentContext,
    /** 적재 버퍼가 넘쳤다. 부착을 떼고 다시 붙게 한다. */
    private val onBufferFull: (TranscriptionAttachment) -> Unit,
    /** 쉬던 부착에 조각이 다시 왔다. 주인인지 확인해 [ChunkRouter.releaseHeld] 하거나 끝낸다. 따로 띄운 스레드에서 부른다. */
    private val onResume: (TranscriptionAttachment, idleMs: Long) -> Unit,
) : SonioxBranch.Listener {
    // 한 부착의 흐름을 logger 하나로 좇도록 핸들러 이름으로 남긴다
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

    /** 업체 마무리에 걸린 시간. 마무리 없이 닫았으면 null. */
    @Volatile
    var providerFinishMs: Long? = null
        private set

    /**
     * 브라우저는 이 다음부터 다시 보낸다. 브라우저가 이미 지운 번호(다른 인스턴스가 ACK 했는데 행이 아직 없는 것)는
     * 기다리지 않는다 — 기다리면 ACK 가 거기서 영영 멈춘다.
     */
    val durableThroughAtAttach = maxOf(attached.durableThroughSeq, (resendFromSeq ?: 0) - 1)

    private val claimed = AtomicBoolean()

    val isClaimed: Boolean get() = claimed.get()

    @Volatile
    var draining = false

    /** 드레인이 기다리는 다음 `<end>`. 기다리기 전에 온 것은 세지 않는다 — 그 뒤로 이미 다음 말이 시작됐을 수 있다. */
    @Volatile
    private var endpoint: CountDownLatch? = null

    /** 끝났다. 그 뒤 업체 갈래가 낸 발화·공백을 못 쓰면 스스로 고아 줄에 든다. */
    @Volatile
    var ended = false

    /** 리스 스레드만 쓴다. */
    private var leasePaused = false

    /** 업체가 말을 하나라도 답했다(확정이 아니어도). `branch.lock` 안에서만 만진다. */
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

    /** 넘겨받는 쪽. 앞 에포크가 겹쳐서 넘겼을 때만 있다. */
    private val receiver = attached.handoverFromEpoch?.let {
        HandoverReceiver(this, it, context.handoverHandler, metrics, waits, ::recordGap)
    }

    /** 넘겨주는 쪽. 드레인이 겹쳐서 넘길 때만 있다. */
    @Volatile
    var sender: HandoverSender? = null
        private set

    /** 넘겨받아 아직 확정을 들고 있다. */
    val takingOver: Boolean get() = receiver?.released == false

    /**
     * 토큰을 받자마자 회의 축으로 옮겨 모은다. 넘겨받은 부착만 — 든 토큰과 뒤 토큰이 한 발화에 섞이므로 축이 하나여야 한다.
     * 모은 토큰은 이미 회의 축이라 발화로 낼 때 [SAME_AXIS] 로 옮긴다.
     */
    private val meetingAxisTokens = receiver != null

    fun start() {
        durable?.start()
        branch.start()
        receiver?.watch()
    }

    /** 끝내는 길은 하나만 탄다. */
    fun claim(): Boolean = claimed.compareAndSet(false, true)

    /**
     * 세션 생애 줄(완료·봉인·종료)은 sessionId 만 적는다. 처리 동안 noteId·userId 를 MDC 에 실어 노트·사용자 타임라인에 묶는다
     * (APP-1362).
     */
    fun <T> logContext(block: () -> T): T =
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = block)

    fun startLogged(name: String, block: () -> Unit): Thread = startSessionThread(name, noteId, userId, block)

    /**
     * 조각이 최근에 왔거나 stop·드레인이 도는 동안만 리스를 민다(stop 은 조각 없이 돈다). 망이 먹통이면 소켓은 하트비트로 끊길
     * 때까지 맵에 남는다 — 그동안 밀면 남의 회의 종료가 그만큼 막힌다. 떼지는 않는다.
     */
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

    /**
     * 리스를 민다. DB 가 안 되면 [onFailure] 를 부르고 주인이라고 본다 — 세션을 끊는 쪽도 에포크를 보므로 새 부착은 안 다친다.
     */
    fun renewLeaseOrHeld(onFailure: (Exception) -> Unit = {}): LeaseState = try {
        lifecycleHandler.renewLease(sessionId, epoch)
    } catch (exception: Exception) {
        onFailure(exception)
        LeaseState.HELD
    }

    /** [chunkSeq] 까지 빈칸 없이 S3 에 있다. 적재가 꺼졌으면 확인할 것이 없다. */
    fun storedThrough(chunkSeq: Int): Boolean = durable == null || durable.ackedThroughSeq >= chunkSeq

    /** 처음 받는 번호면 받는다. 드레인 중에는 S3 로 안 보낸다 — 브라우저가 새 부착에 다시 보낸다. */
    fun accept(chunkSeq: Int, captureSamples: Long, audio: ByteArray): Boolean =
        chunks.accept(chunkSeq, captureSamples, audio) { late ->
            if (!draining) durable?.offer(chunkSeq, captureSamples, audio, late)
        }

    fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - attachedAtNanos)

    /** 세션이 녹음을 시작한 뒤로. 부착은 끊길 때마다 새로 시작하므로 [elapsed] 는 세션 길이가 아니다. */
    fun sessionElapsed(): Duration = sessionStartedAt?.let { Duration.between(it, clock.instant()) } ?: elapsed()

    /** 다음 `<end>` 가 [timeout] 안에 오면 true. */
    fun awaitEndpoint(timeout: Duration): Boolean {
        val latch = CountDownLatch(1).also { endpoint = it }
        return try {
            latch.await(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } finally {
            endpoint = null
        }
    }

    /** 업체가 남은 소리에 답하고 `finished` 를 보낼 때까지 [timeout] 까지 기다린다. */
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

    /** 부착이 끝나 업체 스트림도 끝났다. 넘겨받는 중이면 잇는다([HandoverReceiver.end]). */
    fun endHandover(terminal: Boolean) {
        receiver?.end(terminal)
    }

    /** stop 이 넘겨받는 중이면 옛 스트림이 자르기를 [until] 까지 기다린다. */
    fun awaitHandoverCut(until: Long) {
        receiver?.awaitCut(until)
    }

    fun hasUnsaved(): Boolean = utterances.pendingCount() > 0 || gaps.hasUnsaved()

    /** 못 쓴 것이 남았으면 고아 줄에 든다. 이미 들어 있으면 그대로다. */
    fun keepIfUnsaved() {
        if (hasUnsaved()) orphans += this
    }

    fun flushDeferred() {
        utterances.flushPending()
        gaps.flush()
        chunks.retryStoreOrigin()
    }

    /**
     * 끝난 부착은 화면에 새 글자를 안 낸다. 노트 토픽은 소켓과 달리 막히지 않아 남의 화면에 뜬다. 드레인이 발화 끝을 기다리는
     * 동안은 아직 받아 적는 중이고, 겹쳐서 넘기는 동안은 새 부착이 확정을 들고 있어 자르기 전까지 이 부착이 화면을 잇는다.
     */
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
        // 옛 스트림을 잘랐다. 그 뒤는 새 스트림 몫이다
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
        // 자른 뒤 옛 스트림이 못 들은 것은 새 스트림이 들었다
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
        // `<end>` 없이 끊긴 스트림의 확정 토큰을 옛 시계로 낸다. 버리면 이어 말한 사람의 말이 통째로 사라진다
        utterances.drain(if (meetingAxisTokens) SAME_AXIS else toMeetingMs)
    }
}

/**
 * 한 세션을 위해 도는 가상 스레드를 띄운다. 가상 스레드는 MDC 를 물려받지 않아 스레드 안에서 noteId·userId 를 다시 싣는다 — 안 실으면
 * 갈래·적재·넘기기 스레드의 줄이 노트 타임라인에서 빠진다(APP-1537).
 */
internal fun startSessionThread(name: String, noteId: String, userId: String?, block: () -> Unit): Thread =
    Thread.ofVirtual().name(name).start {
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = block)
    }

/** 이미 회의 축인 토큰의 시계. */
internal val SAME_AXIS: (Long) -> Long = { it }
