package com.heymoa.transcription.application

import com.heymoa.common.domain.BaseException
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.UtteranceAccumulator
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock

/** 부착이 쓰는 빈과 설정, 부착들이 나눠 쓰는 핸들러 상태. 핸들러가 한 벌 만들어 나눠 준다. */
internal class AttachmentContext(
    val properties: TranscriptionProperties,
    val waits: TranscriptionWaits,
    val clock: Clock,
    val metrics: TranscriptionMetrics,
    val sonioxClient: SonioxRealtimeTranscriptionClient,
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
    private val reconcile: Thread,
    context: AttachmentContext,
    /** 적재 버퍼가 넘쳤다. 부착을 떼고 다시 붙게 한다. */
    private val onBufferFull: (TranscriptionAttachment) -> Unit,
    /** 쉬던 부착에 조각이 다시 왔다. 주인인지 확인해 [releaseHeld] 하거나 끝낸다. 따로 띄운 스레드에서 부른다. */
    private val onResume: (TranscriptionAttachment, idleMs: Long) -> Unit,
) : SonioxBranch.Listener {
    // 한 부착의 흐름을 logger 하나로 좇도록 핸들러 이름으로 남긴다
    private val log = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java)
    private val properties = context.properties
    private val waits = context.waits
    private val clock = context.clock
    private val metrics = context.metrics
    private val audioIngestHandler = context.audioIngestHandler
    private val lifecycleHandler = context.lifecycleHandler
    private val handoverHandler = context.handoverHandler
    private val persistTranscriptSegmentHandler = context.persistTranscriptSegmentHandler
    private val eventPublisher = context.eventPublisher
    private val providerSentThrough = context.providerSentThrough
    private val orphans = context.orphans

    val sessionId = attached.sessionId
    val noteId = attached.noteId
    val epoch = attached.epoch
    private val noteOffsetMs = attached.noteOffsetMs
    private val transcribedThroughMs = attached.transcribedThroughMs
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

    @Volatile
    var draining = false

    /** 드레인이 기다리는 다음 `<end>`. 기다리기 전에 온 것은 세지 않는다 — 그 뒤로 이미 다음 말이 시작됐을 수 있다. */
    @Volatile
    private var endpoint: CountDownLatch? = null

    /** 끝났다([ended]). 그 뒤 업체 갈래가 낸 발화·공백을 못 쓰면 스스로 고아 줄에 든다. */
    @Volatile
    var ended = false

    @Volatile
    private var lastChunkAtMillis = clock.millis()

    /** 리스 스레드만 쓴다. */
    private var leasePaused = false

    /** 쉬다 다시 온 조각. 주인인지 확인하는 동안 업체로 안 보내고 든다. [held] 로 잠근다. */
    private val held = ArrayList<HeldChunk>()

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
    private val awaitingOrigin = ArrayList<HeldChunk>()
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
     * 세션에 적힌 캡처 원점. 정해지면 안 바뀐다 — 부착이 바뀌어도, 화자 분리가 읽어도 같은 값이어야 좌표가 안 갈린다
     * (APP-693). 정하는 것은 [fixOrigin] 하나다.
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

    val durable = if (audioIngestHandler.enabled) {
        DurableAudioWriter(
            noteId,
            sessionId,
            epoch,
            durableThroughAtAttach,
            audioIngestHandler,
            clock,
            properties.audio.bufferLimit.toBytes(),
            waits,
            onAck = { emit(TranscriptionStreamEvent.Ack(it)) },
            onOverflow = { onBufferFull(this) },
        )
    } else {
        null
    }
    val branch =
        SonioxBranch(
            sessionId,
            epoch,
            context.sonioxClient,
            properties.soniox,
            metrics,
            this,
            pollMillis = waits.poll.toMillis(),
        )

    // 아래는 전부 branch.lock 안에서만 만진다
    private val accumulator = UtteranceAccumulator()
    private var activeUtteranceId: String = TSID.Factory.getTsid().toString()
    private val pendingUtterances = ArrayDeque<PendingUtterance>()
    var persistedSegmentCount = 0L
        private set

    /** 넘겨주는 쪽(APP-728). 드레인이 겹쳐서 넘길 때만 있다. */
    @Volatile
    var outgoing: Outgoing? = null
        private set

    /** 넘겨받는 쪽. 앞 에포크가 겹쳐서 넘겼을 때만 있다. */
    private val incoming = attached.handoverFromEpoch?.let(::Incoming)

    /** 넘겨받아 아직 확정을 들고 있다. */
    val takingOver: Boolean get() = incoming?.released == false

    /**
     * 토큰을 받자마자 회의 축으로 옮겨 모은다. 넘겨받은 부착만 — 든 토큰과 뒤 토큰이 한 발화에 섞이므로 축이 하나여야 한다.
     * 모은 토큰은 이미 회의 축이라 발화로 낼 때 [SAME_AXIS] 로 옮긴다.
     */
    private val meetingAxisTokens = incoming != null

    // 아래 넷은 branch.lock 안에서만 만진다
    private var lastAxis: (Long) -> Long = SAME_AXIS

    /** 업체가 말을 하나라도 답했다(확정이 아니어도). */
    private var heardWords = false

    /** 이 부착이 업체에 처음 보낸 소리의 자리(캡처 샘플). 새 스트림이 어디부터 들었나. */
    @Volatile
    private var providerFromSamples: Long? = null
    private var lastFinalEndMs: Long? = null
    private var emittedTail = ""
    private var lastEmittedEndMs: Long? = null

    fun start() {
        durable?.start()
        branch.start()
        incoming?.let(::watchHandover)
    }

    /** 끝내는 길은 하나만 탄다. */
    fun claim(): Boolean = claimed.compareAndSet(false, true)

    /**
     * 조각이 최근에 왔거나 stop·드레인이 도는 동안만 리스를 민다(stop 은 조각 없이 돈다, D-10). 망이 먹통이면
     * 소켓은 하트비트로 끊길 때까지 맵에 남는다 — 그동안 밀면 남의 회의 종료가 그만큼 막힌다. 떼지는 않는다.
     */
    fun wantsLease(): Boolean {
        val lastChunkAgeMs = clock.millis() - lastChunkAtMillis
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

    /** [chunkSeq] 까지 빈칸 없이 S3 에 있다. 적재가 꺼졌으면 확인할 것이 없다. */
    fun storedThrough(chunkSeq: Int): Boolean = durable == null || durable.ackedThroughSeq >= chunkSeq

    /**
     * 처음 받는 번호면 받는다. 다시 붙은 브라우저는 실시간 조각을 먼저, 밀린 조각을 뒤에 보내 번호가 거꾸로 온다.
     * 받은 최대보다 앞 번호는 **밀린 조각**이라 S3 에만 간다 — 업체 스트림에 섞으면 업체 시계가 캡처와
     * 어긋난다(분석/05 A 원칙 4). 그래서 업체는 번호가 오르는 조각만 받는다.
     */
    fun accept(chunkSeq: Int, captureSamples: Long, audio: ByteArray): Boolean {
        val now = clock.millis()
        val idleMs = now - lastChunkAtMillis
        lastChunkAtMillis = now
        if (idleMs >= properties.lease.audioIdleAfter.toMillis()) {
            synchronized(held) {
                highestBeforeResume = highestChunkSeq
                checkingOwner = true
            }
            Thread.ofVirtual().name("transcription-resume-$sessionId").start { onResume(this, idleMs) }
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
        if (!draining) durable?.offer(chunkSeq, captureSamples, audio, late)
        val chunk = HeldChunk(chunkSeq, captureSamples, audio, late)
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

    /** 업체 몫을 가른다. 원점이 정해진 뒤에만 부른다 — 회의 축으로 견준다. */
    private fun route(chunk: HeldChunk) {
        // 이미 발화로 저장된 소리다. 옛 부착은 S3 ACK 보다 앞서 업체로 보내므로 durable 다음부터 다시 온 조각 중
        // 앞쪽은 전사가 끝나 있다 — 다시 보내면 같은 말이 두 번 저장된다
        val startMs = meetingMsOf(chunk.captureSamples)
        val endMs = meetingMsOf(chunk.captureSamples + MeetingAxis.samplesOf(chunk.audio.size.toLong()))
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
    private fun offerToProvider(chunk: HeldChunk) {
        if (branch.offer(chunk.chunkSeq, chunk.captureSamples, chunk.audio)) {
            if (providerFromSamples == null) providerFromSamples = chunk.captureSamples
            return
        }
        val startMs = meetingMsOf(chunk.captureSamples)
        val endMs = meetingMsOf(chunk.captureSamples + MeetingAxis.samplesOf(chunk.audio.size.toLong()))
        onGap(TranscriptGap.Kind.NOT_SENT, startMs, endMs)
    }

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
        Thread.ofVirtual().name("transcription-origin-$sessionId").start {
            reconcile.join()
            val rowOrigin = try {
                audioIngestHandler.captureOriginSamples(sessionId)
            } catch (exception: Exception) {
                log.warn(
                    "전사 원점을 행에서 못 읽어 받은 조각으로 정합니다: sessionId={}, exception={}",
                    sessionId,
                    exception.javaClass.simpleName,
                )
                null
            }
            if (rowOrigin == null &&
                !firstResentArrived.await(waits.originChunkWait.toMillis(), TimeUnit.MILLISECONDS)
            ) {
                log.warn(
                    "가장 앞 조각이 안 와서 받은 것으로 전사 원점을 정합니다: sessionId={}, epoch={}, firstSeq={}",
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
                    return@start
                }
                captureOriginSamples = origin
                originPending = false
                awaitingOrigin.forEach(::route)
                awaitingOrigin.size.also { awaitingOrigin.clear() }
            }
            log.info(
                "전사 원점을 정했습니다: sessionId={}, epoch={}, captureOriginSamples={}, heldChunks={}",
                sessionId,
                epoch,
                captureOriginSamples,
                heldChunks,
            )
        }
    }

    /**
     * 세션 행에 [candidate] 를 원점으로 적고 **적힌 값**을 돌려준다. 다른 부착이 먼저 적었으면 그 값이다. DB 가 안 되면 이
     * 부착만 [candidate] 로 센다 — 화자 분리는 남은 첫 오브젝트로 떨어진다(APP-693 전과 같다).
     */
    private fun fixOrigin(candidate: Long): Long = try {
        lifecycleHandler.fixCaptureOrigin(sessionId, candidate)
    } catch (exception: Exception) {
        log.warn(
            "전사 원점을 행에 못 적어 이 부착만 받은 조각으로 셉니다: sessionId={}, epoch={}, exception={}",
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
    private fun retryStoreOrigin() {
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
                "다른 부착이 다른 전사 원점을 먼저 적었습니다: sessionId={}, epoch={}, captureOriginSamples={}, " +
                    "storedOriginSamples={}",
                sessionId,
                epoch,
                origin,
                stored,
            )
        }
    }

    /** 원점을 정하는 중이면 든 조각이 업체로 갈 때까지 기다린다. 먼저 닫으면 갈래가 그 조각을 거절한다. */
    private fun awaitOrigin() {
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

    fun elapsed(): Duration = Duration.ofNanos(System.nanoTime() - attachedAtNanos)

    /** 발화 끝 소리가 이 부착에 들어온 뒤 지금까지. 이 부착이 그 소리를 안 받았으면(옛 갈래의 발화) 잴 수 없다. */
    private fun finalLatency(endedAtMs: Long): Duration? {
        val arrived = synchronized(arrivals) { arrivals.firstOrNull { meetingMsOf(it.endSamples) >= endedAtMs } }
            ?: return null
        return Duration.ofNanos(System.nanoTime() - arrived.atNanos)
    }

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
        awaitOrigin()
        branch.finish(timeout)
        providerFinishMs = millisSince(startedAt)
    }

    fun emit(event: TranscriptionStreamEvent): Boolean = runCatching { sink.emit(event) }
        .onFailure {
            log.debug("전사 이벤트 전송 실패: sessionId={}, eventType={}", sessionId, event.javaClass.simpleName)
        }
        .isSuccess

    override fun meetingMsOf(captureSamples: Long): Long {
        val origin = captureOriginSamples ?: captureSamples
        return MeetingAxis.toMeetingMs(
            captureSamples = (captureSamples - origin).coerceAtLeast(0),
            sampleRate = CaptureContract.SAMPLE_RATE,
            noteOffsetMs = noteOffsetMs,
        )
    }

    override fun onState(live: Boolean) {
        val state = if (live) {
            TranscriptionStreamEvent.CaptureState.State.LIVE
        } else {
            TranscriptionStreamEvent.CaptureState.State.DEGRADED
        }
        emit(TranscriptionStreamEvent.CaptureState(state))
    }

    override fun onTokens(tokens: List<SonioxRealtimeTranscriptionEvent.Token>, toMeetingMs: (Long) -> Long) {
        if (tokens.any { it.isEndMarker }) endpoint?.countDown()
        // 옛 스트림을 잘랐다. 그 뒤는 새 스트림 몫이다
        if (outgoing?.cutMs != null) return
        val axis = if (meetingAxisTokens) SAME_AXIS else toMeetingMs
        val received = if (meetingAxisTokens) tokens.map { it.onMeetingAxis(toMeetingMs) } else tokens
        lastAxis = axis
        if (received.any { !it.isMarker }) heardWords = true
        if (incoming != null && !incoming.released) {
            incoming.hear(received)
            incoming.hold(received)
            return
        }
        val cutAt = cutIndex(received, axis)
        accept(if (cutAt == null) received else received.subList(0, cutAt + 1), axis)
        if (cutAt != null) cut(checkNotNull(lastFinalEndMs))
    }

    /**
     * 겹치는 중 새 스트림이 문맥을 들은 뒤의 `<end>`. 그 자리는 바로 앞 확정 토큰의 끝이다. 새 스트림이 거기까지 따라오지 않았으면
     * 건너뛴다.
     */
    private fun cutIndex(tokens: List<SonioxRealtimeTranscriptionEvent.Token>, axis: (Long) -> Long): Int? {
        val from = outgoing?.cutFromMs
        tokens.forEachIndexed { index, token ->
            if (token.isEndMarker) {
                val at = lastFinalEndMs
                if (from != null && at != null && at >= from && successorHeard(at)) return index
            } else if (token.isFinal && !token.isMarker) {
                lastFinalEndMs = token.onMeetingAxis(axis).endMs
            }
        }
        return null
    }

    private fun accept(tokens: List<SonioxRealtimeTranscriptionEvent.Token>, axis: (Long) -> Long) {
        val result = accumulator.accept(tokens, axis)
        if (result.discardedPartials > 0) {
            // 되돌릴 수 없는 유실이라 ERROR 다. 평소에는 한 줄도 안 찍힌다
            log.error(
                "확정 전에 발화가 끝나 화면의 말을 버립니다: sessionId={}, discardedTokens={}",
                sessionId,
                result.discardedPartials,
            )
        }
        result.completed.forEach(::persist)
        // **저장보다 뒤다.** 표시 뒤에 남은 토큰은 다음 발화의 첫 글자라, final 앞에 보내면
        // 클라이언트가 final 을 받으며 지운다(heymoa-web `transcript-reducer`).
        emitPartial(result.confirmedText, result.pendingText)
    }

    override fun onGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
        if (incoming != null) incoming.gap(kind, fromMs, toMs) else recordGap(kind, fromMs, toMs)
    }

    private fun recordGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
        // 자른 뒤 옛 스트림이 못 들은 것은 새 스트림이 들었다
        val cutMs = outgoing?.cutMs ?: Long.MAX_VALUE
        metrics.transcriptGap(kind, gaps.add(kind, fromMs, minOf(toMs, cutMs)))
        if (ended) keepIfUnsaved()
    }

    fun hasUnsaved(): Boolean = pendingUtteranceCount() > 0 || gaps.hasUnsaved()

    /** 못 쓴 것이 남았으면 고아 줄에 든다. 이미 들어 있으면 그대로다. */
    fun keepIfUnsaved() {
        if (hasUnsaved()) orphans += this
    }

    override fun onSent(chunkSeq: Int) {
        providerSentThrough.computeIfAbsent(sessionId) { ConcurrentHashMap() }.merge(epoch, chunkSeq, ::maxOf)
    }

    private fun priorSentThrough(): Int =
        providerSentThrough[sessionId]?.filterKeys { it < epoch }?.values?.maxOrNull() ?: -1

    override fun onStreamEnded(toMeetingMs: (Long) -> Long) {
        if (outgoing?.cutMs != null) return
        if (incoming != null && !incoming.released) {
            // 스트림만 다시 여는 중이면 계속 든다. 다시 연 스트림은 문맥을 새로 들어야 따라온 것이다
            incoming.streamEnded(over = claimed.get())
            // 부착이 끝나는 중이면 자른 자리를 알 때 낸다. 모르면 지키는 스레드가 기다린다 — 지금 내면 옛 스트림이 낸 말과 겹친다
            if (!claimed.get() || incoming.cut == null) return
            incoming.release(force = true)
        }
        // `<end>` 없이 끊긴 스트림의 확정 토큰을 옛 시계로 낸다. 버리면 이어 말한 사람의 말이 통째로 사라진다
        accumulator.drain(if (meetingAxisTokens) SAME_AXIS else toMeetingMs)?.let(::persist)
    }

    fun startHandover(): Outgoing = Outgoing().also { outgoing = it }

    /** 새 스트림이 들은 끝이 [atMs] 에서 [TranscriptionWaits.handoverStall] 안이다. */
    private fun successorHeard(atMs: Long): Boolean =
        outgoing?.successorHeardMs?.let { it >= atMs - waits.handoverStall.toMillis() } == true

    /** 새 스트림이 듣기 시작한 자리 앞에서 시작한 말이 아직 확정 전이다. */
    fun unconfirmedBeforeOverlap(): Boolean = branch.lock.withLock {
        val from = outgoing?.overlapFromMs ?: return@withLock false
        accumulator.unconfirmedFromMs(lastAxis)?.let { it < from } == true
    }

    /** 상한에서 새 스트림이 지금 받은 소리를 따라오고 있다. */
    fun successorKeepsUp(): Boolean = successorHeard(meetingMsOf(captureEndSamples))

    /** 새 부착이 붙었다. 지금 받은 끝에서 [context] 뒤의 `<end>` 부터 자를 수 있다. */
    fun beginOverlap(context: Duration) {
        val out = outgoing ?: return
        val fromMs = meetingMsOf(captureEndSamples)
        out.overlapFromMs = fromMs
        out.cutFromMs = fromMs + context.toMillis()
    }

    /** 상한까지 `<end>` 가 안 왔다. 마지막 어절은 끝났는지 모르니 그 앞에서 자른다. 확정된 말이 없으면 낸 말의 끝이다. */
    fun cutAtCap() = branch.lock.withLock {
        val out = outgoing ?: return@withLock
        if (out.cutMs != null) return@withLock
        val (utterance, cutMs) = accumulator.cutBeforeLastWord(lastAxis, checkNotNull(out.overlapFromMs))
        utterance?.let(::persist)
        cut(cutMs ?: lastEmittedEndMs ?: checkNotNull(out.overlapFromMs))
    }

    /**
     * 옛 스트림을 마무리했다. 새 스트림은 그 뒤에 열렸으니 낸 말의 끝에서 자른다. 낸 말이 없으면 받은 소리의 끝이다 — 들은 말이
     * 있었는데 하나도 못 냈으면 그 자리는 남기지 않는다. 받은 소리의 끝을 남기면 새 부착이 그 앞을 옛 스트림 몫으로 버린다.
     */
    fun cutAtEnd() = branch.lock.withLock {
        val out = outgoing ?: return@withLock
        if (out.cutMs != null) return@withLock
        accumulator.drain(lastAxis)?.let(::persist)
        out.blind = lastEmittedEndMs == null && heardWords
        cut(lastEmittedEndMs ?: meetingMsOf(captureEndSamples))
    }

    private fun cut(cutMs: Long) {
        val out = outgoing ?: return
        out.cutMs = cutMs
        out.cut.countDown()
    }

    fun tail(): String = branch.lock.withLock { emittedTail }

    /**
     * 넘겨받는 동안 세션 행을 본다. 새 스트림이 들은 끝을 알리고, 옛 스트림이 자른 자리를 읽고, 든 것을 이을 수 있는지 본다. 부착이
     * 끝나도 자른 자리를 알 때까지는 계속한다 — 든 것은 옛 스트림이 낸 말과 겹쳐서 자른 자리 없이는 못 낸다.
     * [TranscriptionWaits.handoverHold] 까지 모르거나, 옛 서버가 살아 있다고 적기를 [TranscriptionWaits.handoverStall] 넘게 멈췄으면
     * 가장 늦게 저장된 발화를 자른 자리로 보고 이은 뒤 넘기기를 거둔다. 자른 자리를
     * 안 뒤로도 그만큼 새 스트림이 이음매 너머를 확정하지 않으면 그때 잇는다 — 들고 있는 동안은 이 부착을 겹쳐서 넘기지 못한다.
     */
    private fun watchHandover(incoming: Incoming) = Thread.ofVirtual().name("transcription-handover-$sessionId").start {
        val deadline = System.nanoTime() + waits.handoverHold.toNanos()
        var settleBy: Long? = null
        var reportedHeardMs: Long? = null
        while (true) {
            if (branch.lock.withLock { incoming.cut == null }) {
                runCatching { handoverHandler.handoverCut(sessionId, incoming.fromEpoch) }.getOrNull()
                    ?.let(incoming::cutKnown)
            }
            val heardMs = incoming.heardMs
            if (heardMs != null && heardMs != reportedHeardMs && !claimed.get()) {
                runCatching {
                    handoverHandler.recordHandoverHeard(sessionId, incoming.fromEpoch, epoch, heardMs)
                }
                    .onSuccess { reportedHeardMs = heardMs }
            }
            val uncut = branch.lock.withLock { incoming.cut == null }
            val fromStalledMs = if (uncut) {
                runCatching {
                    handoverHandler.handoverFromStalledMs(sessionId, incoming.fromEpoch)
                }.getOrNull()
            } else {
                null
            }
            val fromDead = fromStalledMs != null && fromStalledMs > waits.handoverStall.toMillis()
            val expired = uncut && (fromDead || System.nanoTime() > deadline)
            if (expired && fromDead) {
                metrics.handoverCut(HandoverCutCause.FROM_DEAD, published = false)
                log.info(
                    "옛 서버가 자른 자리 없이 멎어 가장 늦게 저장된 발화로 잇습니다: sessionId={}, epoch={}, fromEpoch={}, stalledMs={}",
                    sessionId,
                    epoch,
                    incoming.fromEpoch,
                    fromStalledMs,
                )
            }
            if (expired) lastTranscribed()?.let(incoming::cutKnown)
            val released = branch.lock.withLock {
                // 대신 쓸 이음매도 없으면 다 낸다. 있으면 그 이음매로 새 스트림이 너머를 확정하기를 기다린다
                val cut = incoming.cut
                if (cut != null && settleBy == null) settleBy = System.nanoTime() + waits.handoverHold.toNanos()
                val overdue = settleBy?.let { System.nanoTime() > it } == true
                incoming.release(force = if (cut == null) expired else incoming.streamOver || overdue)
                incoming.released
            }
            if (expired) runCatching { handoverHandler.abandonHandover(sessionId, incoming.fromEpoch) }
            if (released) return@start
            Thread.sleep(waits.poll.toMillis())
        }
    }

    /**
     * 부착이 끝나 업체 스트림도 끝났다(마무리했거나 닫았다). 넘겨받는 중이면 자른 자리를 알 때 든 것을 잇는다 — 모르면 지키는
     * 스레드가 기다린다. 세션이 끝나는 길([terminal])이면 모르더라도 지금 잇는다 — 늦게 이으면 닫힌 세션이 유예 밖 발화로 버린다.
     * 스트림 끝 알림에 맡기지 않는다: 업체 오류로 끊긴 뒤 새 소리 없이 끝나면 알림이 다시 안 온다.
     */
    fun endHandover(terminal: Boolean) {
        val incoming = incoming ?: return
        if (incoming.released) return
        if (terminal && branch.lock.withLock { incoming.cut == null }) lastTranscribed()?.let(incoming::cutKnown)
        branch.lock.withLock {
            incoming.streamEnded(over = true)
            if (terminal || incoming.cut != null) incoming.release(force = true)
        }
    }

    /** 옛 스트림이 자른 자리를 끝내 모를 때 대신 쓰는 이음매. 가장 늦게 저장된 발화다. */
    private fun lastTranscribed(): HandoverCut? = runCatching {
        // 이 부착이 든 말보다 뒤에 끝난 발화는 다음 부착이 낸 것이다. 그걸 이음매로 쓰면 이 부착만 들은 말을 버린다
        handoverHandler.lastTranscribed(sessionId, branch.lock.withLock { incoming?.heldEndMs() })
    }.getOrNull()

    /** stop 이 넘겨받는 중이면 옛 스트림이 자르기를 [until] 까지 기다린다. */
    fun awaitHandoverCut(until: Long) {
        val incoming = incoming ?: return
        while (System.nanoTime() < until) {
            if (branch.lock.withLock { incoming.cut != null || incoming.released }) return
            runCatching { handoverHandler.handoverCut(sessionId, incoming.fromEpoch) }.getOrNull()?.let {
                incoming.cutKnown(it)
                return
            }
            Thread.sleep(minOf(waits.poll.toNanos(), until - System.nanoTime()).coerceAtLeast(0) / 1_000_000)
        }
    }

    /** 넘겨받는 쪽. [held]·[cut]·[streamFromMs]·[streamOver] 는 branch.lock 안에서만 만진다. */
    private inner class Incoming(val fromEpoch: Int) {
        val held = ArrayList<SonioxRealtimeTranscriptionEvent.Token>()
        var cut: HandoverCut? = null

        @Volatile
        var released = false

        /** 지금 스트림이 처음 답한 자리. 스트림이 끊기면 지운다. */
        private var streamFromMs: Long? = null

        /** 부착이 끝나 스트림이 더는 토큰을 안 낸다. */
        var streamOver = false
            private set

        /** 마지막 응답의 확정 전 글자. 이을 때 같이 넘긴다 — 확정만 넘기면 이은 순간 화면에서 한 번 사라진다. */
        private var pending: List<SonioxRealtimeTranscriptionEvent.Token> = emptyList()

        /** 새 스트림이 문맥을 들은 뒤로 답한 끝(회의 축). 지키는 스레드가 세션 행에 알린다. */
        @Volatile
        var heardMs: Long? = null
            private set

        /** 자른 자리를 알기 전에 온 공백. [pendingGaps] 로 잠근다. */
        private val pendingGaps = ArrayList<Triple<TranscriptGap.Kind, Long, Long>>()

        /** 공백을 이 자리 뒤만 남긴다. 자른 자리를 모른 채 거뒀으면 [Long.MIN_VALUE] 다. */
        @Volatile
        private var knownCutMs: Long? = null

        /** 확정이 아니어도 답은 답이다. 갓 연 스트림은 첫 말을 뭉개므로 문맥만큼 들은 뒤부터 센다. */
        fun hear(tokens: List<SonioxRealtimeTranscriptionEvent.Token>) {
            tokens.forEach { token ->
                if (token.isMarker) return@forEach
                val from = streamFromMs ?: token.startMs.also { streamFromMs = it }
                if (token.endMs - from >= waits.handoverContext.toMillis()) {
                    heardMs = maxOf(heardMs ?: token.endMs, token.endMs)
                }
            }
        }

        /** 스트림이 끝난 자리는 발화 끝이다. 표시를 들어 둔다 — 이을 때 `<end>` 없는 확정이 다음 스트림의 말과 붙거나 누산기에 남는다. */
        fun streamEnded(over: Boolean) {
            streamFromMs = null
            pending = emptyList()
            if (over) streamOver = true
            if (held.lastOrNull()?.isMarker == false) held += STREAM_END
        }

        fun hold(tokens: List<SonioxRealtimeTranscriptionEvent.Token>) {
            pending = tokens.filterNot { it.isMarker || it.isFinal }
            tokens.filterTo(held) { it.isMarker || it.isFinal }
            release(force = false)
            if (!released) show()
        }

        /**
         * 자른 자리를 알면 확정을 들고 있는 동안에도 이음매 뒤를 화면에 먼저 보인다. 옛 스트림은 이미 멈췄고, 새 스트림이 이음매
         * 너머를 확정하기까지 몇 초가 걸린다 — 그동안 화면이 멈추지 않게. 확정 전 글자도 같은 이음매로 뗀다 — 새 스트림이 이음매 앞을
         * 확정하기 전에는 옛 스트림이 이미 낸 말이 확정 전 글자로 온다.
         */
        private fun show() {
            val cut = cut ?: return
            val all = held + pending
            val shown = all.drop(spliceAt(cut, all).startIndex)
            val current = shown.drop(shown.indexOfLast { it.isMarker } + 1)
            val confirmedText = current.filter { it.isFinal }.joinToString("") { it.text }.trimStart()
            val pendingText = current.filterNot { it.isFinal }.joinToString("") { it.text }
            emitPartial(confirmedText, if (confirmedText.isEmpty()) pendingText.trimStart() else pendingText)
        }

        private fun spliceAt(cut: HandoverCut, tokens: List<SonioxRealtimeTranscriptionEvent.Token> = held) =
            HandoverSplice.startIndex(
                tokens,
                cut.cutMs,
                cut.tail,
                cut.atEnd,
                providerFromSamples?.let(::meetingMsOf) ?: Long.MIN_VALUE,
            )

        /** 든 확정 중 가장 늦게 끝난 자리(회의 축). */
        fun heldEndMs(): Long? = held.lastOrNull { !it.isMarker }?.endMs

        fun cutKnown(cut: HandoverCut) {
            branch.lock.withLock {
                if (this.cut != null) return
                this.cut = cut
            }
            gapsFrom(cut.cutMs)
        }

        /**
         * 새 스트림이 못 들은 구간. 옛 스트림이 자른 자리 앞은 옛 스트림이 들었으니 뒤만 남긴다 — 옛 web 이 옛 소켓을 곧바로 닫아
         * 옛 스트림이 못 들은 밀린 조각도, 새 스트림이 업체 오류로 답하지 않은 구간도 같다. 자른 자리를 모르면 알 때까지 미룬다.
         */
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

        /**
         * 새 스트림이 이음매가 걸린 구간을 다 확정했으면([HandoverSplice.settled]) 이음매 뒤를 발화로 넘긴다. 몇 초로는 안 푼다 — 푼
         * 뒤에 온 확정은 이음매를 안 거치므로, 늦게 온 겹친 확정이 두 번 남는다. 조용해서 확정이 안 오면 낼 것도 없다. [force] 면
         * 곧바로 넘긴다(스트림이 끝나 더 올 토큰이 없다). 자른 자리를 모르고(저장된 발화도 없으면) 다 넘기면 겹친 말은 저장이
         * 시간으로 빼지만, 밀려 찍힌 끝 음절은 안 빠질 수 있다.
         */
        fun release(force: Boolean) {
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
                "넘겨받은 스트림을 옛 스트림이 자른 자리에 이었습니다: sessionId={}, epoch={}, fromEpoch={}, cutMs={}, rule={}, " +
                    "droppedTokens={}, forced={}",
                sessionId,
                epoch,
                fromEpoch,
                cut?.cutMs,
                splice?.rule,
                droppedTokens,
                !settled,
            )
            accept(rest + pending, SAME_AXIS)
            // 스트림이 끝난 뒤에 이었으면 `<end>` 없이 남은 확정을 낸다
            if (streamOver) accumulator.drain(SAME_AXIS)?.let(::persist)
        }
    }

    /** 줄에 미뤄 둔 발화를 순서대로 저장한다. DB 에 또 못 닿으면 거기서 멈춘다. */
    fun flushPendingUtterances() {
        branch.lock.withLock {
            while (true) {
                val head = pendingUtterances.firstOrNull() ?: return
                if (!save(head)) return
                pendingUtterances.removeFirst()
            }
        }
    }

    fun pendingUtteranceCount(): Int = branch.lock.withLock { pendingUtterances.size }

    fun flushDeferred() {
        flushPendingUtterances()
        gaps.flush()
        retryStoreOrigin()
    }

    private fun persist(utterance: UtteranceAccumulator.Utterance) {
        emittedTail = "$emittedTail ${utterance.text}".takeLast(TAIL_CHARS)
        lastEmittedEndMs = utterance.endedAtMs
        val pending = PendingUtterance(activeUtteranceId, utterance, clock.instant())
        // 발화가 끝났으니 다음 발화는 새 id 다. 클라이언트가 이 id 의 final 을 받아야 partial 을 지운다
        activeUtteranceId = TSID.Factory.getTsid().toString()
        // 순번이 저장할 때 매겨지므로 앞선 것이 줄에 있으면 뒤에 선다
        if (pendingUtterances.isEmpty() && save(pending)) return
        if (pendingUtterances.size >= MAX_PENDING_UTTERANCES) {
            pendingUtterances.removeFirst()
            log.error("DB 에 닿지 못한 발화가 상한을 넘어 가장 오래된 것을 버립니다: sessionId={}", sessionId)
        }
        pendingUtterances.addLast(pending)
        if (ended) orphans += this
    }

    /** 저장했거나 다시 해도 소용없으면(세션이 발화를 안 받음) true. DB 에 못 닿았으면 false. */
    private fun save(pending: PendingUtterance): Boolean {
        val utterance = pending.utterance
        val result = try {
            persistTranscriptSegmentHandler(
                PersistTranscriptSegmentCommand(sessionId, utterance, pending.receivedAt),
            ) ?: return true
        } catch (exception: BaseException) {
            log.warn(
                "발화를 받지 않는 세션이라 버립니다: sessionId={}, exception={}",
                sessionId,
                exception.javaClass.simpleName,
            )
            return true
        } catch (exception: Exception) {
            metrics.transcriptFailed()
            log.warn(
                "발화 저장 실패, 줄에 두고 다시 저장합니다: sessionId={}, exception={}",
                sessionId,
                exception.javaClass.simpleName,
            )
            return false
        }
        persistedSegmentCount++
        finalLatency(result.endedAtMs)?.let(metrics::finalLatency)
        publishTopicEvent(
            NoteTranscriptFinalEvent(
                noteId = noteId,
                transcriptionSessionId = sessionId,
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
            ),
        )
        emit(
            TranscriptionStreamEvent.Final(
                segmentId = result.segmentId,
                utteranceId = pending.utteranceId,
                sequence = result.sequence,
                text = result.text,
                startedAtMs = result.startedAtMs,
                endedAtMs = result.endedAtMs,
                // 실시간에는 항상 비어 있다. 화자는 PRO-32 가 회의 뒤에 채운다
                speakerLabel = null,
            ),
        )
        return true
    }

    private fun emitPartial(confirmedText: String, pendingText: String) {
        // 끝난 부착은 화면에 새 글자를 안 낸다. 노트 토픽은 소켓과 달리 막히지 않아 남의 화면에 뜬다.
        // 드레인이 발화 끝을 기다리는 동안은 아직 받아 적는 중이다
        // 겹쳐서 넘기는 동안은 새 부착이 확정을 들고 있다. 자르기 전까지 이 부착이 화면을 잇는다
        val handingOver = outgoing?.let { it.cutMs == null } == true
        if (claimed.get() && endpoint == null && !handingOver) return
        if (confirmedText.isBlank() && pendingText.isBlank()) return
        publishTopicEvent(
            NoteTranscriptPartialEvent(
                noteId = noteId,
                transcriptionSessionId = sessionId,
                utteranceId = activeUtteranceId,
                confirmedText = confirmedText,
                pendingText = pendingText,
            ),
        )
        emit(TranscriptionStreamEvent.Partial(activeUtteranceId, confirmedText, pendingText))
    }

    private fun publishTopicEvent(event: NoteTopicEvent) {
        runCatching { eventPublisher.publishEvent(event) }
            .onFailure {
                log.error(
                    "노트 실시간 이벤트 발행 실패: noteId={}, eventType={}",
                    event.noteId,
                    event::class.simpleName,
                    it,
                )
            }
    }

    private companion object {
        /** 발화 끝은 2.8~26초에 한 번이라 DB 없이 9~87분을 버틴다. */
        const val MAX_PENDING_UTTERANCES = 200

        const val ORIGIN_POLL_MILLIS = 20L

        /** 확정 지연을 잴 수 있는 창. 조각이 100ms 면 1분이다. 발화는 그보다 짧다. */
        const val MAX_ARRIVALS = 600

        /** 넘길 때 남기는 끝 글자. 이음매는 끝 12자만 본다. */
        const val TAIL_CHARS = 64

        val SAME_AXIS: (Long) -> Long = { it }

        /** 넘겨받는 동안 스트림이 끝난 자리에 들어 두는 발화 끝 표시. */
        val STREAM_END = SonioxRealtimeTranscriptionEvent.Token(
            SonioxRealtimeTranscriptionEvent.Token.END_MARKER,
            0,
            0,
            true,
            null,
            null,
        )

        /** 스트림 시각을 회의 축으로. 끝은 배타적이라 마지막 1ms 가 속한 구간으로 되짚는다(`UtteranceAccumulator` 와 같다). */
        fun SonioxRealtimeTranscriptionEvent.Token.onMeetingAxis(
            toMeetingMs: (Long) -> Long,
        ): SonioxRealtimeTranscriptionEvent.Token {
            if (isMarker) return this
            val start = toMeetingMs(startMs)
            val end = if (endMs > startMs) maxOf(start, toMeetingMs(endMs - 1) + 1) else start
            return copy(startMs = start, endMs = end)
        }
    }
}

private class Arrival(val endSamples: Long, val atNanos: Long)

/** 넘겨주는 쪽의 상태. 드레인 스레드와 업체 갈래가 같이 본다. */
internal class Outgoing {
    /** 새 부착이 붙었을 때 받은 끝(회의 축). */
    @Volatile
    var overlapFromMs: Long? = null

    /** 이 자리 뒤의 `<end>` 에서 자른다. 새 부착이 붙기 전엔 없다. */
    @Volatile
    var cutFromMs: Long? = null

    @Volatile
    var cutMs: Long? = null

    /** 넘겨받는 새 부착이 세션 행에 알린 들은 끝(회의 축). 드레인 스레드가 읽어 둔다. */
    @Volatile
    var successorHeardMs: Long? = null

    /** 들은 말을 하나도 못 내고 잘랐다. 자른 자리를 남기지 않는다. */
    @Volatile
    var blind = false

    val cut = CountDownLatch(1)

    @Volatile
    var socketClosed = false
}

private class HeldChunk(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray, val late: Boolean)

/** [receivedAt] 은 업체에게서 받은 시각. 줄에서 늦게 저장해도 닫힌 세션의 유예를 이 시각으로 잰다. */
private class PendingUtterance(
    val utteranceId: String,
    val utterance: UtteranceAccumulator.Utterance,
    val receivedAt: java.time.Instant,
)
