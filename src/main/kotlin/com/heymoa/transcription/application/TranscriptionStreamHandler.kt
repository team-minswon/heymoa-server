package com.heymoa.transcription.application

import com.heymoa.common.domain.BaseException
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.UtteranceAccumulator
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock

/**
 * 실시간 전사의 받는 쪽.
 *
 * **세션은 녹음 한 번이고, 연결은 거기 붙는 부착이다.** 연결이 끊겨도 세션은 ACTIVE 로 남는다. 끝나는 길은
 * 셋뿐이다 — stop, 회의 종료, 재개 창 동안 아무도 안 붙음(워치독).
 *
 * 부착마다 갈래가 둘이다. **정본**([DurableAudioWriter])은 S3 로 가고 ACK 를 낸다. **전사**([SonioxBranch])는
 * 업체로 간다. 둘은 스레드도 줄도 따로라 업체가 매달려도 정본이 안 멈춘다. 프레임 경로는 DB 를 묻지 않는다 —
 * 주인 확인은 5초마다 리스를 밀 때([renewLeases]) 한다.
 */
@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    private val sonioxClient: SonioxRealtimeTranscriptionClient,
    private val properties: TranscriptionProperties,
    private val metrics: TranscriptionMetrics,
    private val eventPublisher: ApplicationEventPublisher,
    private val audioIngestHandler: AudioIngestHandler,
    private val clock: Clock,
    private val taskMetadata: EcsTaskMetadataClient,
    private val gapRepository: TranscriptGapRepository,
    private val waits: TranscriptionWaits = TranscriptionWaits(),
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 세션마다 이 인스턴스에 붙은 부착 하나. 다른 인스턴스의 부착은 리스 갱신이 알아챈다. */
    private val attachments = ConcurrentHashMap<String, TranscriptionAttachment>()
    private val draining = AtomicBoolean()

    /** 드레인이 끝났다. 두 번째 드레인(컨텍스트 종료)은 첫 드레인이 넘길 때까지 여기서 기다린다. */
    private val drained = CountDownLatch(1)

    /**
     * 세션마다, 에포크마다 이 인스턴스의 업체 갈래가 보낸 가장 큰 조각 번호. 부착이 떨어져도 남는다 — 옛 갈래는
     * finish 로 그 소리를 마무리하거나 못 답한 구간을 UNANSWERED 로 남기므로, 새 부착이 다시 보내면 같은 말이 두 번
     * 저장된다. 에포크로 나누는 까닭은 부착 자신이 보낸 번호를 빼기 위해서다 — 넣으면 자기 실시간 조각보다 앞선 밀린
     * 조각이 NOT_SENT 없이 사라진다. 부착 시점 스냅샷이 아닌 까닭은 옛 갈래가 새 부착 뒤에도 finish 로 줄을 마저
     * 보내서다. 세션이 이 인스턴스에서 끝날 때 지운다.
     */
    // ponytail: 인스턴스 메모리라 다른 서버로 다시 붙으면 모른다(transcribedThroughMs 만 막는다). 넘기려면 Valkey 에 둔다
    private val providerSentThrough = ConcurrentHashMap<String, ConcurrentHashMap<Int, Int>>()

    /**
     * 끝났는데 DB 에 못 쓴 발화·공백이 남은 부착. 리스 주기가 계속 다시 쓴다 — 떼면 아무도 다시 안 본다. 끝난 뒤 업체 갈래가
     * 뒤늦게 낸 발화·공백도 여기로 온다([TranscriptionAttachment.keepIfUnsaved]).
     */
    // ponytail: 인스턴스 메모리라 이 서버가 죽으면 잃는다(드레인은 ERROR 로 알린다). 넘기려면 Valkey 에 둔다
    private val orphans = ConcurrentHashMap.newKeySet<TranscriptionAttachment>()

    private val attachmentContext = AttachmentContext(
        properties,
        waits,
        clock,
        metrics,
        sonioxClient,
        audioIngestHandler,
        lifecycleHandler,
        handoverHandler,
        persistTranscriptSegmentHandler,
        eventPublisher,
        gapRepository,
        providerSentThrough,
        orphans,
    )

    /** 밀린 행·발화·공백을 쓰는 스레드. 리스 스레드가 저장을 기다리지 않게 따로 돈다. 리스 스레드만 바꾼다. */
    @Volatile
    private var flushing: Thread? = null

    /**
     * 붙는다. 같은 세션의 옛 부착이 이 인스턴스에 있으면 곧바로 밀어낸다(다른 인스턴스면 5초 안에 스스로 안다).
     * 거절은 [BaseException] 으로 던진다.
     */
    fun attach(
        userId: String,
        sessionId: String,
        clientInstanceId: String?,
        resendFromSeq: Int?,
        socketId: String,
        sink: TranscriptionAttachmentSink,
        report: ReconnectReport = ReconnectReport.INITIAL,
    ) {
        if (draining.get()) {
            sink.emit(reattach(maxDelayMs = BOUNCE_JITTER_MILLIS))
            sink.close()
            return
        }
        // 올리고 아직 행으로 못 남긴 것을 먼저 남긴다 — 이 인스턴스의 줄, 그리고 죽은 인스턴스가 S3 에만 남긴 것.
        // durable 은 행에서 센다
        audioIngestHandler.retryPendingRows()
        // S3 가 느리면 행만으로 붙는다 — 행은 S3 에 있는 것만 적으므로 durable 이 작아질 뿐 커지지 않는다.
        // 서버가 보낸 재부착이면 옛 태스크가 flush 로 행까지 남겼으니 기다릴 것이 없다
        val wait = if (report.reason ==
            ReconnectReason.SERVER_REATTACH
        ) {
            Duration.ZERO
        } else {
            properties.audio.reconcileBeforeAttach
        }
        val reconcile = reconcileWithin(sessionId, wait) { elapsedMs ->
            log.warn("부착 전 오디오 대조가 늦어 뒤로 미룹니다: sessionId={}, elapsedMs={}", sessionId, elapsedMs)
        }
        val attached = lifecycleHandler.attach(userId, sessionId, clientInstanceId)
        val attachment = TranscriptionAttachment(
            userId,
            socketId,
            sink,
            attached,
            resendFromSeq,
            reconcile,
            attachmentContext,
            onBufferFull = ::bufferFull,
            onResume = ::confirmOwnerOnResume,
        )
        var previous: TranscriptionAttachment? = null
        // 두 부착이 겹쳐 들어오면 DB 가 매긴 에포크 순서가 이긴다. 맵에 늦게 들어온 쪽이 아니다
        val winner = attachments.compute(sessionId) { _, current ->
            if (current == null || attachment.epoch > current.epoch) {
                previous = current
                attachment
            } else {
                current
            }
        }
        if (winner !== attachment) {
            supersede(attachment, started = false)
            return
        }
        previous?.let(::supersede)
        attachment.start()
        // 드레인이 목록을 뜬 뒤에 맵에 들어왔으면 그 목록에 없다. 맵에 넣은 뒤에 보므로 둘 중 하나는 반드시 본다
        if (draining.get()) {
            drain(attachment)
            return
        }
        attachment.resolveOriginIfPending()
        val connected = attachment.emit(
            TranscriptionStreamEvent.Connected(sessionId, attachment.epoch, attachment.durableThroughAtAttach),
        )
        // reason 이하 셋은 브라우저가 connect 헤더로 알린 값이다. 끊김 분포를 운영에서 다시 볼 유일한 길이다 (D-17)
        log.info(
            "전사 부착: userId={}, noteId={}, sessionId={}, epoch={}, clientInstanceId={}, durableThroughSeq={}, " +
                "resendFromSeq={}, reason={}, disconnectedMs={}, pendingChunks={}, taskId={}",
            userId,
            attachment.noteId,
            sessionId,
            attachment.epoch,
            clientInstanceId,
            attachment.durableThroughAtAttach,
            resendFromSeq,
            report.reason.wire,
            report.disconnectedMs,
            report.pendingChunks,
            taskMetadata.taskId,
        )
        val disconnectedMs = report.disconnectedMs
        if (report.reason != ReconnectReason.INITIAL && disconnectedMs != null && disconnectedMs >= 0) {
            metrics.reattachGap(report.reason, Duration.ofMillis(disconnectedMs))
            // connected 를 못 넘겼으면 브라우저는 다시 두드린다. 그 시도가 이어진 끊김을 한 표본으로 잰다
            report.socketOpenedAt?.takeIf { connected }?.let { opened ->
                val serverSide = Duration.between(opened, clock.instant()).coerceAtLeast(Duration.ZERO)
                metrics.reattachDuration(report.reason, Duration.ofMillis(disconnectedMs) + serverSide)
            }
        }
    }

    /**
     * S3 대조(LIST·HEAD 는 호출마다 15초, 합계는 상한이 없다)를 상한까지만 기다린다. 넘으면 [onLate] 를 부른다 — 대조는
     * 뒤에서 마친다. 대조 스레드를 돌려준다.
     */
    private fun reconcileWithin(
        sessionId: String,
        wait: Duration = properties.audio.reconcileBeforeAttach,
        onLate: (elapsedMs: Long) -> Unit,
    ): Thread {
        val startedAt = System.nanoTime()
        val reconcile = Thread.ofVirtual().name("transcription-reconcile-$sessionId")
            .start { audioIngestHandler.reconcileSession(sessionId) }
        if (wait.isZero) return reconcile
        if (!reconcile.join(wait)) {
            onLate(millisSince(startedAt))
        }
        return reconcile
    }

    fun receiveAudio(sessionId: String, socketId: String, chunkSeq: Int, captureSamples: Long, audio: ByteArray) {
        val attachment = find(sessionId, socketId) ?: return
        val maxAudioFrameBytes = minOf(
            properties.websocket.maxBinaryMessageSize.toBytes(),
            CaptureContract.MAX_FRAME_BYTES.toLong(),
        )
        if (audio.isEmpty() || audio.size % CaptureContract.BYTES_PER_SAMPLE != 0 || audio.size > maxAudioFrameBytes) {
            protocolError(
                attachment,
                TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                "PCM 오디오 frame은 비어 있지 않은 짝수 byte이며 허용된 최대 크기 이하여야 합니다.",
                "audioBytes=${audio.size}, maxAudioFrameBytes=$maxAudioFrameBytes",
            )
            return
        }
        if (!attachment.accept(chunkSeq, captureSamples, audio)) return
        metrics.audioReceived(audio.size)
    }

    /** 좌표 없는 조각. 계약이 INVALID_AUDIO_FRAME 으로 끊기로 한 자리다. */
    fun invalidAudioFrame(sessionId: String, socketId: String, detail: String) {
        val attachment = find(sessionId, socketId) ?: return
        protocolError(
            attachment,
            TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
            "PCM 오디오 frame 은 chunkSeq 와 captureSamples 를 함께 실어야 합니다.",
            detail,
        )
    }

    fun clientProtocolError(sessionId: String, socketId: String) {
        val attachment = find(sessionId, socketId) ?: return
        protocolError(
            attachment,
            TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
            "지원하지 않는 STOMP message입니다.",
            "unsupported STOMP message",
        )
    }

    /**
     * 사용자가 멈췄다. 남은 소리를 올리고, 업체의 마지막 응답을 기다리고, 봉인하고, 완료한다.
     * 업체가 끝내 답하지 않아도 완료한다 — 그 뒤 발화만 못 받는다.
     *
     * **[finalChunkSeq] 까지 빈칸 없이 저장됐을 때만 완료한다.** 브라우저는 completed 를 받으면 들고 있던 것을
     * 놓는다. 못 올렸거나 빈칸이 있으면 세션을 열어 둔 채 다시 붙으라고 한다 — 브라우저가 이어진 끝 다음부터 다시
     * 보내고 stop 을 다시 보낸다.
     */
    fun stop(sessionId: String, socketId: String, finalChunkSeq: Int) {
        val attachment = find(sessionId, socketId) ?: return
        if (!attachment.claim()) return
        // **끝날 때까지 맵에 둔다** — 리스 갱신이 계속 민다. stop 은 최대 20초(S3 10초 + 업체 10초)이고, 그 사이 리스가
        // 식으면 남이 회의를 끝내 마지막 발화가 거절된다 (D-10)
        try {
            complete(attachment, finalChunkSeq)
        } finally {
            attachments.remove(sessionId, attachment)
            ended(attachment, EndCause.STOP)
        }
    }

    private fun complete(attachment: TranscriptionAttachment, finalChunkSeq: Int) {
        val sessionId = attachment.sessionId
        val stoppedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        if (!attachment.storedThrough(finalChunkSeq)) {
            audioIngestHandler.retryPendingRows()
            windDown(attachment, terminal = false) { attachment.branch.close(waits.providerFinish) }
            log.warn(
                "저장이 끝나지 않아 세션을 완료하지 않고 다시 붙게 합니다: sessionId={}, epoch={}, finalChunkSeq={}, " +
                    "ackedThroughSeq={}",
                sessionId,
                attachment.epoch,
                finalChunkSeq,
                attachment.durable?.ackedThroughSeq,
            )
            attachment.emit(reattach(STORE_INCOMPLETE_REASON, REATTACH_JITTER_MILLIS))
            attachment.sink.close()
            return
        }
        // 넘겨받는 중이면 옛 스트림이 자르기를 기다린다. 새 web 은 stop 전에 옛 소켓을 닫아 옛 서버가 곧바로 마무리한다
        windDown(attachment, terminal = true) {
            attachment.awaitHandoverCut(stoppedAt + waits.handoverReserve.toNanos())
            attachment.finishProvider(properties.soniox.finalDrainTimeout)
        }
        seal(attachment, finalChunkSeq, "stop")
        try {
            if (!lifecycleHandler.complete(sessionId, attachment.epoch)) {
                log.info("더 새 부착이 있어 옛 부착의 stop 으로 끝내지 않습니다: sessionId={}, epoch={}", sessionId, attachment.epoch)
                attachment.emit(TranscriptionStreamEvent.Superseded(sessionId))
                attachment.sink.close()
                return
            }
            providerSentThrough.remove(sessionId)
            metrics.sessionCompleted(attachment.sessionElapsed())
            log.info(
                "전사 세션 완료: userId={}, sessionId={}, epoch={}, heldMs={}, audioBytes={}, segmentCount={}, " +
                    "pendingUtterances={}",
                attachment.userId,
                sessionId,
                attachment.epoch,
                attachment.elapsed().toMillis(),
                attachment.audioBytes,
                attachment.persistedSegmentCount,
                attachment.pendingUtteranceCount(),
            )
            attachment.emit(TranscriptionStreamEvent.Completed(sessionId))
        } catch (exception: Exception) {
            log.error("전사 세션 완료 상태 저장 실패: sessionId={}", sessionId, exception)
            runCatching {
                lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR, attachment.epoch)
            }
                .onFailure { log.error("전사 세션 중단 상태 저장 실패: sessionId={}", sessionId, it) }
            metrics.sessionInterrupted(TranscriptionSessionEndReason.INTERNAL_ERROR, attachment.sessionElapsed())
            attachment.emit(
                TranscriptionStreamEvent.Error(TranscriptionStreamEvent.Code.INTERNAL_ERROR, "전사 세션을 완료하지 못했습니다."),
            )
        }
    }

    /**
     * 소켓이 끊겼다. **세션은 안 끝낸다** — 브라우저가 같은 세션에 다시 붙어 버퍼를 이어 보낸다.
     * 남은 소리를 올리고, 업체는 걸친 문장을 마무리하게 finish 로 닫는다 (D-11).
     */
    fun detach(sessionId: String, socketId: String) {
        val attachment = find(sessionId, socketId) ?: return
        // 겹쳐서 넘기는 중이면 드레인이 마무리한다. 옛 web 은 reattach 를 받자마자 이 소켓을 닫는다
        attachment.outgoing?.let {
            it.socketClosed = true
            return
        }
        release(attachment, EndCause.DETACH)
    }

    private fun bufferFull(attachment: TranscriptionAttachment) {
        attachment.emit(reattach(BUFFER_FULL_REASON, REATTACH_JITTER_MILLIS))
        // 서버가 닫은 소켓은 연결 해제 이벤트가 이 부착을 못 찾는다. 스스로 떼야 리스를 더 안 민다
        release(attachment, EndCause.BUFFER_FULL)
        attachment.sink.close()
    }

    private fun release(attachment: TranscriptionAttachment, cause: EndCause) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        Thread.ofVirtual().name("transcription-detach-${attachment.sessionId}").start {
            // S3 는 최대 10초라 업체 마무리(3초)를 그 뒤에 세우면 걸친 문장이 기다리다 잘린다
            val provider = Thread.ofVirtual().name("transcription-finish-${attachment.sessionId}")
                .start { attachment.finishProvider() }
            attachment.durable?.finish(waits.flush)
            // 행을 곧바로 남긴다. 브라우저는 1초 안에 다른 인스턴스로 다시 붙고, 그쪽 durable 은 행에서 센다.
            // 리스 주기(5초)를 기다리면 이미 올린 꼬리를 다시 받아 S3 에 두 번, 업체에도 두 번 간다
            audioIngestHandler.retryPendingRows()
            windDown(attachment, terminal = false, provider::join)
            ended(attachment, cause)
        }
    }

    /**
     * 5초마다 리스를 민다. 이 인스턴스의 부착이 아직 주인인지를 여기서 안다 — 다른 인스턴스의 새 부착에
     * 밀렸으면 superseded, 회의가 끝났으면 접는다. DB 가 안 되면 **주인이라고 보고** 다음 주기에 다시 묻는다.
     *
     * 뒤에 미뤄 둔 행·발화·공백은 **리스를 다 민 뒤 따로** 쓴다. 한 회의의 발화가 노트 잠금에 걸려 기다리는 동안
     * 다른 회의의 리스가 식으면 남이 그 회의를 끝낸다. 앞 쓰기가 아직 돌면 이번은 건너뛴다.
     */
    fun renewLeases() {
        var dbReachable = true
        attachments.values.forEach { attachment ->
            if (!attachment.wantsLease() || !dbReachable) return@forEach
            val state = leaseOrHeld(attachment) {
                dbReachable = false
                logLeaseFailure(attachment, it)
            }
            if (!dbReachable) return@forEach
            when (state) {
                LeaseState.HELD -> Unit
                LeaseState.SUPERSEDED -> supersede(attachment)
                LeaseState.CLOSED -> fold(attachment)
            }
        }
        if (flushing?.isAlive != true) {
            flushing = Thread.ofVirtual().name("transcription-flush").start(::flushDeferred)
        }
    }

    private fun flushDeferred() {
        audioIngestHandler.retryPendingRows()
        attachments.values.forEach { it.flushDeferred() }
        flushOrphans()
    }

    private fun flushOrphans() {
        orphans.forEach { orphan ->
            orphan.flushDeferred()
            if (orphan.hasUnsaved() || !orphans.remove(orphan)) return@forEach
            // 뺀 사이 업체 갈래가 또 남겼으면 도로 넣는다. 그쪽은 이미 들어 있다고 보고 안 넣었을 수 있다
            if (orphan.hasUnsaved()) {
                orphans += orphan
                return@forEach
            }
            log.info("끝난 전사 부착의 밀린 발화를 저장했습니다: sessionId={}, epoch={}", orphan.sessionId, orphan.epoch)
        }
    }

    /**
     * 이 서버가 내려간다. 부착마다 남은 소리를 올리고 행을 남긴 뒤 [TranscriptionStreamEvent.Reattach] 를 보내 다른
     * 서버로 옮기게 하고 닫는다. 세션은 안 끝낸다. 한 번만 돈다 — 두 번째 부름은 첫 부름이 끝날 때까지 기다린다.
     *
     * **흩는 것은 여기서, 소켓을 살린 채 한다.** 부착들이 [TranscriptionWaits.drainSpread] 안에서 차례로 옮겨 새 서버로 한꺼번에 몰리지 않는다.
     * 브라우저에게 기다리라고 하면 소켓을 버린 채 기다려 끊김이 실시간 복구 창(3초)을 넘고 그만큼 글자가 빈다.
     *
     * 올리는 동안 들어온 조각은 S3 로 안 가고 옛 업체 갈래에만 간다(D-12) — 브라우저가 새 부착에 다시 보내므로
     * S3 에는 거기서 남고, 업체에는 새 부착이 가장 새 3초만 보내므로 여기서 안 들으면 글자가 빈다.
     *
     * [within] 은 이 서버가 소켓을 잃기까지 남은 시간이다. 겹쳐서 넘기기는 그 안에 자른다.
     */
    fun drainAll(within: Duration) {
        val stopAt = System.nanoTime() + within.toNanos()
        val handover = waits.handoverAttach.plus(waits.handoverCap)
        val budget = minOf(
            waits.drainSpread.plus(maxOf(waits.drainEndpoint, handover)).plus(waits.flush).plus(waits.providerFinish),
            within,
        )
        if (!draining.compareAndSet(false, true)) {
            drained.await(budget.toMillis(), TimeUnit.MILLISECONDS)
            return
        }
        try {
            moveAll(budget, stopAt)
        } finally {
            drained.countDown()
        }
    }

    private fun moveAll(budget: Duration, stopAt: Long) {
        val all = attachments.values.toList()
        val startedAt = System.nanoTime()
        log.info("서버가 내려가 전사 부착을 옮깁니다: attachments={}", all.size)
        val results = ConcurrentHashMap.newKeySet<Pair<Long, Long>>()
        val deadline = startedAt + budget.toNanos()
        all.mapIndexed { index, attachment ->
            val spreadMs = waits.drainSpread.toMillis() * index / all.size
            Thread.ofVirtual().name("transcription-drain-${attachment.sessionId}").start {
                Thread.sleep(spreadMs)
                drain(attachment, spreadMs, waits.drainEndpoint, stopAt)?.let(results::add)
            }
        }.forEach { it.join(Duration.ofNanos((deadline - System.nanoTime()).coerceAtLeast(1))) }
        audioIngestHandler.retryPendingRows()
        flushOrphans()
        val lost = orphans.sumOf { it.pendingUtteranceCount() }
        if (lost > 0) {
            // 줄은 이 인스턴스 메모리다. 내려가면 다시 쓸 주기가 없다 — 사람이 봐야 하는 유실이다 (D-17)
            log.error("서버가 내려가 못 쓴 발화를 잃습니다: orphans={}, pendingUtterances={}", orphans.size, lost)
        }
        log.info(
            "전사 부착 옮기기 끝: attachments={}, elapsedMs={}, flushMs={}, spreadMs={}, providerFinishMs={}",
            all.size,
            millisSince(startedAt),
            results.maxOfOrNull { it.first },
            results.maxOfOrNull { it.second },
            all.mapNotNull { it.providerFinishMs }.maxOrNull(),
        )
    }

    /**
     * 부착 하나를 옮긴다. 올린 시간과 차례를 기다린 시간을 돌려준다. 다른 길이 먼저 끝냈으면 null.
     *
     * 말 도중에 넘기면 옛 스트림이 반쪽 단어를 강제로 확정하고 새 스트림은 나머지 반쪽부터 듣는다(APP-725). 그래서 먼저
     * 발화 끝(`<end>`)을 [endpointWait] 까지 기다린다. 기다리는 동안은 드레인 표시 전이라 조각이 여느 때처럼 S3 와 업체 둘
     * 다로 간다 — 올리기는 그 뒤라 기다린 소리까지 올리고 ACK 한다.
     */
    private fun drain(
        attachment: TranscriptionAttachment,
        spreadMs: Long = 0,
        endpointWait: Duration = Duration.ZERO,
        stopAt: Long = System.nanoTime(),
    ): Pair<Long, Long>? {
        if (!attachment.claim()) return null
        // 아직 넘겨받는 중이면 자기 확정을 들고 있어 발화 끝에서 자를 수 없다. 한 스트림으로 넘긴다
        if (!endpointWait.isZero && !attachment.takingOver && openHandover(attachment)) {
            return keepingHandoverAlive(attachment) { handOver(attachment, spreadMs, stopAt) }
        }
        val endpointStartedAt = System.nanoTime()
        val atEndpoint = !endpointWait.isZero && attachment.awaitEndpoint(endpointWait)
        val endpointWaitMs = millisSince(endpointStartedAt)
        // 끝날 때까지 맵에 둔다 — 올리는 동안 오는 조각을 받아 업체로 넘겨야 한다
        attachment.draining = true
        val flushStartedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        // 올리고 행까지 남긴 뒤에 옮기라고 한다. 먼저 말하면 다른 인스턴스의 durable 이 꼬리를 모른다
        audioIngestHandler.retryPendingRows()
        val flushedMs = millisSince(flushStartedAt)
        val event = reattach()
        attachment.emit(event)
        log.info(
            "전사 부착을 다른 서버로 넘깁니다: sessionId={}, epoch={}, ackedThroughSeq={}, flushMs={}, spreadMs={}, " +
                "atEndpoint={}, endpointWaitMs={}",
            attachment.sessionId,
            attachment.epoch,
            attachment.durable?.ackedThroughSeq,
            flushedMs,
            spreadMs,
            atEndpoint,
            endpointWaitMs,
        )
        // 브라우저는 reattach 를 받자마자 이 소켓을 버린다. 그 뒤로 올 조각이 없으니 여기서 마무리한다
        attachment.finishProvider()
        // 넘겨받는 중이었으면 자른 자리를 시한까지 기다려 든 것을 낸다. 지키는 스레드에 맡기면 프로세스와 함께 사라진다.
        // windDown 과 달리 맵에서 빼는 것이 이음 뒤·저장 앞이다
        attachment.awaitHandoverCut(stopAt - waits.handoverReserve.toNanos())
        attachment.endHandover(terminal = true)
        attachments.remove(attachment.sessionId, attachment)
        attachment.flushPendingUtterances()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

    private fun openHandover(attachment: TranscriptionAttachment): Boolean = try {
        handoverHandler.openHandover(attachment.sessionId, attachment.epoch)
    } catch (exception: Exception) {
        log.warn(
            "겹쳐서 넘기기를 못 열어 한 스트림으로 넘깁니다: sessionId={}, exception={}",
            attachment.sessionId,
            exception.javaClass.simpleName,
        )
        false
    }

    /**
     * 넘기는 내내 옛 서버가 살아 있다고 세션 행에 적는다. 새 부착은 이것이 [TranscriptionWaits.handoverStall] 넘게 멎으면 자른 자리를
     * 기다리지 않는다. 업체 마무리·발화 저장처럼 한 번에 몇 초 걸리는 자리도 덮도록 따로 돈다.
     */
    private fun <T> keepingHandoverAlive(attachment: TranscriptionAttachment, block: () -> T): T {
        val done = CountDownLatch(1)
        // 인터럽트로 멈추지 않는다 — 가상 스레드는 소켓 입출력 중 인터럽트되면 그 JDBC 연결을 닫는다
        Thread.ofVirtual().name("transcription-handover-alive-${attachment.sessionId}").start {
            do {
                runCatching { handoverHandler.markHandoverAlive(attachment.sessionId, attachment.epoch) }
            } while (!done.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS))
        }
        return try {
            block()
        } finally {
            done.countDown()
        }
    }

    /**
     * 두 스트림 겹치기(APP-728). reattach 를 보낸 뒤에도 소켓과 업체 스트림을 살려 둔다 — 브라우저는 새 소켓과 이 소켓 둘 다에
     * 보내고, 이 소켓으로 온 소리는 업체로만 간다(S3·ACK 는 새 부착 몫). 새 부착이 붙으면(리스가 SUPERSEDED) 새 스트림이
     * [TranscriptionWaits.handoverContext] 를 들은 뒤의 `<end>` 에서 자르고, 자른 자리와 끝 글자를 세션 행에 남긴다. 새 부착은
     * 그걸 읽어 새 스트림의 확정을 그 뒤부터 낸다.
     *
     * **새 스트림이 따라오지 않으면 자르지 않는다.** 새 부착이 세션 행에 알리는 들은 끝이 `<end>` 자리보다
     * [TranscriptionWaits.handoverStall] 넘게 뒤처져 있으면 그 `<end>` 를 건너뛰고 계속 받아 적는다 — 흉내에서 새 스트림이 업체
     * 오류로 멈춘 넘김에서 20초가 빠졌다. 새 스트림이 살아나면 그 뒤의 `<end>` 에서 자른다.
     *
     * 상한([TranscriptionWaits.handoverCap], 그리고 [stopAt] 에서 [TranscriptionWaits.handoverReserve] 앞)까지 못 자르면, 새 스트림이
     * 따라오고 있으면 마지막 어절 앞에서 자르고, 아니면 옛 스트림을 마무리해 받은 소리를 다 적고 그 끝에서 자른다. 새 부착이 안 붙거나
     * 브라우저가 이 소켓을 먼저 닫아도(옛 web, stop) 마무리하고 그 끝에서 자른다.
     */
    private fun handOver(attachment: TranscriptionAttachment, spreadMs: Long, stopAt: Long): Pair<Long, Long> {
        val out = attachment.startHandover()
        attachment.draining = true
        val flushStartedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        audioIngestHandler.retryPendingRows()
        val flushedMs = millisSince(flushStartedAt)
        attachment.emit(reattach(overlap = true))
        val reattachedAt = System.nanoTime()
        log.info(
            "전사 부착을 겹쳐서 다른 서버로 넘깁니다: sessionId={}, epoch={}, ackedThroughSeq={}, flushMs={}, spreadMs={}",
            attachment.sessionId,
            attachment.epoch,
            attachment.durable?.ackedThroughSeq,
            flushedMs,
            spreadMs,
        )
        val lastCutAt = stopAt - waits.handoverReserve.toNanos()
        val succeeded = awaitSuccessor(
            attachment,
            out,
            minOf(reattachedAt + waits.handoverAttach.toNanos(), lastCutAt - waits.handoverContext.toNanos()),
        )
        // 겹치기를 모르는 서버(롤백·섞인 배포)도 에포크를 올린다. 확정을 안 들어 겹치는 동안 둘이 같은 말을 적으므로 곧바로 끝낸다
        val accepted = succeeded &&
            runCatching {
                handoverHandler.handoverAccepted(attachment.sessionId, attachment.epoch)
            }.getOrDefault(false)
        val overlapStartedAt = System.nanoTime()
        if (accepted) {
            attachment.beginOverlap(waits.handoverContext)
            val capAt = minOf(overlapStartedAt + waits.handoverCap.toNanos(), lastCutAt)
            while (!out.socketClosed && System.nanoTime() < capAt) {
                // DB 가 안 되면 멈춘 것으로 본다 — 자르지 않고 받아 적는 쪽이 안 잃는다
                out.successorHeardMs =
                    runCatching { handoverHandler.handoverHeard(attachment.sessionId, attachment.epoch) }.getOrNull()
                if (out.cut.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS)) break
            }
        }
        val keepsUp = accepted && !out.socketClosed && attachment.successorKeepsUp()
        // 새 스트림이 듣기 전부터 확정 전인 말은 옛 스트림만 들었다. 마무리해 확정을 받는다
        val unconfirmed = keepsUp && attachment.unconfirmedBeforeOverlap()
        val how = when {
            out.cutMs != null -> HandoverCutCause.ENDPOINT

            keepsUp && !unconfirmed -> {
                attachment.cutAtCap()
                HandoverCutCause.CAP
            }

            else -> {
                attachment.finishProvider()
                attachment.cutAtEnd()
                when {
                    out.socketClosed -> HandoverCutCause.SOCKET_CLOSED

                    !succeeded -> HandoverCutCause.NO_SUCCESSOR

                    !accepted -> HandoverCutCause.LEGACY

                    unconfirmed -> HandoverCutCause.UNCONFIRMED

                    // 새 스트림이 멈췄거나, 조용해서 따라온 것을 못 봤다
                    else -> HandoverCutCause.UNHEARD
                }
            }
        }
        val cutMs = checkNotNull(out.cutMs)
        // 자른 자리까지 저장했을 때만 남긴다. 못 저장한 발화를 두고 남기면 새 부착이 그 말을 옛 스트림 몫으로 버리고, 옛 서버가 줄에 둔
        // 채 내려가면 아무도 안 적는다. 안 남기면 새 부착은 기다리다 가장 늦게 저장된 발화에서 잇는다
        attachment.flushPendingUtterances()
        val unsaved = attachment.pendingUtteranceCount()
        val publishable = unsaved == 0 && !out.blind
        if (!publishable) {
            log.warn(
                "겹친 옛 스트림의 자른 자리 앞을 다 적지 못해 자른 자리를 안 남깁니다: sessionId={}, epoch={}, unsaved={}, blind={}",
                attachment.sessionId,
                attachment.epoch,
                unsaved,
                out.blind,
            )
        }
        val published = publishable &&
            runCatching {
                handoverHandler.closeHandover(
                    attachment.sessionId,
                    attachment.epoch,
                    cutMs,
                    attachment.tail(),
                    how == HandoverCutCause.ENDPOINT,
                )
            }.onFailure {
                // 새 부착은 기다리다 가장 늦게 저장된 발화에서 잇는다
                log.warn(
                    "겹친 옛 스트림의 자른 자리를 못 남겼습니다: sessionId={}, epoch={}, exception={}",
                    attachment.sessionId,
                    attachment.epoch,
                    it.javaClass.simpleName,
                )
            }.getOrDefault(false)
        metrics.handoverCut(how, published)
        log.info(
            "겹친 옛 스트림을 잘랐습니다: sessionId={}, epoch={}, cutMs={}, cause={}, successor={}, successorHeardMs={}, " +
                "overlapMs={}, reattachToCutMs={}",
            attachment.sessionId,
            attachment.epoch,
            cutMs,
            how.wire,
            succeeded,
            out.successorHeardMs,
            if (succeeded) millisSince(overlapStartedAt) else null,
            millisSince(reattachedAt),
        )
        attachment.branch.close()
        attachments.remove(attachment.sessionId, attachment)
        attachment.flushPendingUtterances()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

    /** 새 부착이 [deadline] 전에 붙으면 true. DB 가 안 되면 아직 안 붙은 것으로 본다. */
    private fun awaitSuccessor(attachment: TranscriptionAttachment, out: Outgoing, deadline: Long): Boolean {
        while (!out.socketClosed && System.nanoTime() < deadline) {
            val lease = leaseOrHeld(attachment)
            if (lease == LeaseState.SUPERSEDED) return true
            if (lease == LeaseState.CLOSED) return false
            Thread.sleep(waits.poll.toMillis())
        }
        return false
    }

    /**
     * 리스를 민다. DB 가 안 되면 [onFailure] 를 부르고 주인이라고 본다 — 세션을 끊는 쪽도 에포크를 보므로 새 부착은 안 다친다.
     */
    private fun leaseOrHeld(attachment: TranscriptionAttachment, onFailure: (Exception) -> Unit = {}): LeaseState =
        try {
            lifecycleHandler.renewLease(attachment.sessionId, attachment.epoch)
        } catch (exception: Exception) {
            onFailure(exception)
            LeaseState.HELD
        }

    private fun logLeaseFailure(attachment: TranscriptionAttachment, exception: Exception) = log.warn(
        "전사 리스 갱신 실패, 주인으로 보고 계속합니다: sessionId={}, exception={}",
        attachment.sessionId,
        exception.javaClass.simpleName,
    )

    /**
     * 끝내는 길이 공통으로 밟는 세 단계. 업체를 마무리해야 마지막 발화가 나오고, 넘겨받던 것을 이어야 그 발화가 이음매를 거치며,
     * 그 뒤에 밀린 발화를 저장해야 둘 다 줄에 든다. 무엇을 먼저 올리고 무엇을 봉인할지는 길마다 달라 부르는 쪽에 둔다.
     */
    private fun windDown(attachment: TranscriptionAttachment, terminal: Boolean, finishProvider: () -> Unit) {
        finishProvider()
        attachment.endHandover(terminal)
        attachment.flushPendingUtterances()
    }

    private fun reattach(reason: String = REATTACH_REASON, maxDelayMs: Int = 0, overlap: Boolean = false) =
        TranscriptionStreamEvent.Reattach(
            delayMs = ThreadLocalRandom.current().nextInt(maxDelayMs + 1),
            reason = reason,
            overlap = overlap,
        )

    private fun find(sessionId: String, socketId: String): TranscriptionAttachment? =
        attachments[sessionId]?.takeIf { it.socketId == socketId }

    /**
     * 더 새 부착에 밀렸다. 올리지 않는다 — 브라우저가 새 부착에 다시 보낸다. 업체는 걸친 문장을 마무리하게
     * finish 로 닫되 새 부착의 시작을 막지 않게 스레드에서 한다 (D-11). [started] 가 아니면 경합에 져 아무것도
     * 안 보낸 부착이라 닫기만 한다.
     */
    private fun supersede(attachment: TranscriptionAttachment, started: Boolean = true) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        attachment.durable?.abandon()
        attachment.emit(TranscriptionStreamEvent.Superseded(attachment.sessionId))
        attachment.sink.close()
        if (!started) {
            attachment.branch.close()
            ended(attachment, EndCause.SUPERSEDED)
            return
        }
        Thread.ofVirtual().name("transcription-supersede-${attachment.sessionId}").start {
            windDown(attachment, terminal = false) { attachment.finishProvider() }
            ended(attachment, EndCause.SUPERSEDED)
        }
    }

    /**
     * 쉬던 부착에 조각이 다시 왔다. 쉬는 동안 리스를 안 밀어 DB 를 안 봤으니, 업체로 보내기 전에 아직 주인인지 한 번
     * 민다. 망이 먹통인 사이 회의가 끝났으면 밀린 조각이 업체로 가 발화가 전부 닫힌 세션에 버려진다.
     */
    private fun confirmOwnerOnResume(attachment: TranscriptionAttachment, idleMs: Long) {
        val state = leaseOrHeld(attachment) { logLeaseFailure(attachment, it) }
        if (state == LeaseState.HELD) {
            attachment.releaseHeld()
            return
        }
        log.info(
            "쉬던 전사 부착이 닫힌 세션을 알고 끊습니다: sessionId={}, epoch={}, sessionStatus={}, idleMs={}",
            attachment.sessionId,
            attachment.epoch,
            state,
            idleMs,
        )
        if (state == LeaseState.SUPERSEDED) supersede(attachment) else fold(attachment)
    }

    /**
     * 세션이 다른 경로(워치독·새 시작)로 닫혔다. 남은 소리를 올리고 봉인한다. 받은 것을 빈칸 없이 다 저장했을 때만
     * 정상 종료(completed)로 말한다 — 아니면 브라우저가 들고 있게, 다시 받을 수 없는 세션이라고 말한다.
     */
    private fun fold(attachment: TranscriptionAttachment) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        Thread.ofVirtual().name("transcription-fold-${attachment.sessionId}").start {
            attachment.durable?.finish(waits.flush)
            windDown(attachment, terminal = true) { attachment.branch.close(waits.providerFinish) }
            seal(attachment, finalChunkSeq = null, "fold")
            providerSentThrough.remove(attachment.sessionId)
            // 누가 닫았는지는 행에 있다. 워치독·새 시작·회의 종료가 모두 이 길로 온다
            val endReason = runCatching { lifecycleHandler.closedReason(attachment.sessionId) }.getOrNull()
            endReason?.let { metrics.sessionInterrupted(it, attachment.sessionElapsed()) }
            // 확인 스레드는 쉬다 온 조각이 S3 줄에 서기 전에 접을 수 있다. 그 조각은 닫힌 세션 몫이라 빼고 센다
            val stored = attachment.storedThrough(
                if (attachment.checkingOwner) attachment.highestBeforeResume else attachment.highestChunkSeq,
            )
            // 쉬다 다시 온 조각은 업체로 안 갔다. 다 저장했어도 completed 면 브라우저가 그 구간을 전사된 것으로 안다
            if (!attachment.checkingOwner && stored) {
                attachment.emit(TranscriptionStreamEvent.Completed(attachment.sessionId))
            } else {
                // 다 저장했으면 유실이 아니다. 사정은 앞 줄(쉬던 전사 부착이 닫힌 세션을 알고 끊습니다)이 말한다
                if (!stored) {
                    log.error(
                        "세션이 닫혔는데 받은 소리를 다 저장하지 못했습니다: sessionId={}, epoch={}, endReason={}, " +
                            "highestChunkSeq={}, ackedThroughSeq={}",
                        attachment.sessionId,
                        attachment.epoch,
                        endReason,
                        attachment.highestChunkSeq,
                        attachment.durable?.ackedThroughSeq,
                    )
                }
                attachment.emit(closedError(endReason))
            }
            attachment.sink.close()
            ended(attachment, EndCause.CLOSED)
        }
    }

    private fun closedError(endReason: TranscriptionSessionEndReason?) =
        if (endReason == TranscriptionSessionEndReason.MEETING_ENDED) {
            TranscriptionStreamEvent.Error(
                TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
                "회의가 끝나 이 기기에 남은 소리를 더 받을 수 없습니다.",
                TranscriptionStreamEvent.Reason.MEETING_ENDED,
            )
        } else {
            TranscriptionStreamEvent.Error(
                TranscriptionStreamEvent.Code.SESSION_NOT_CONNECTABLE,
                "녹음이 다른 곳에서 끝나 이 기기에 남은 소리를 더 받을 수 없습니다.",
                TranscriptionStreamEvent.Reason.SESSION_CLOSED,
            )
        }

    /**
     * 부착 하나가 끝났다. 끝나는 길마다 한 줄이라 한 녹음의 부착을 시간순으로 되짚을 수 있다.
     * DB 줄에 발화나 공백이 남았으면 [orphans] 로 넘겨 리스 주기가 계속 다시 쓴다. 아직 유실이 아니라 WARN 이다 —
     * 잃는 것은 줄이 상한(200)을 넘을 때와 서버가 내려갈 때이고, 둘 다 ERROR 를 따로 낸다.
     */
    private fun ended(attachment: TranscriptionAttachment, cause: EndCause) {
        // 표시를 먼저 한다. 업체 갈래는 finally 에서 마지막 발화·공백을 뒤늦게 내는데, 아래 셈보다 늦으면 스스로 고아 줄에 든다
        attachment.ended = true
        attachment.gaps.close()
        log.info(
            "전사 부착 끝: sessionId={}, epoch={}, cause={}, heldMs={}, lastAckSeq={}, providerFinishMs={}",
            attachment.sessionId,
            attachment.epoch,
            cause.wire,
            attachment.elapsed().toMillis(),
            attachment.durable?.ackedThroughSeq,
            attachment.providerFinishMs,
        )
        attachment.keepIfUnsaved()
        val pending = attachment.pendingUtteranceCount()
        if (pending > 0) {
            log.warn(
                "못 쓴 발화를 남기고 전사 부착이 끝납니다: sessionId={}, epoch={}, pendingUtterances={}, cause={}",
                attachment.sessionId,
                attachment.epoch,
                pending,
                cause.wire,
            )
        }
    }

    private fun protocolError(
        attachment: TranscriptionAttachment,
        code: TranscriptionStreamEvent.Code,
        message: String,
        detail: String,
    ) {
        // 다른 서버의 새 부착에 밀린 것을 다음 리스 갱신 전까지 모를 수 있다. 그 세션은 새 부착 것이라 끊지 않는다
        if (leaseOrHeld(attachment) == LeaseState.SUPERSEDED) {
            log.info(
                "밀려난 전사 부착의 프로토콜 오류라 세션은 두고 이 부착만 끝냅니다: sessionId={}, epoch={}, errorCode={}, detail={}",
                attachment.sessionId,
                attachment.epoch,
                code,
                detail,
            )
            supersede(attachment)
            return
        }
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        attachment.durable?.finish(waits.flush)
        windDown(attachment, terminal = true) { attachment.branch.close(waits.providerFinish) }
        seal(attachment, finalChunkSeq = null, "protocol_error")
        providerSentThrough.remove(attachment.sessionId)
        val reason = TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR
        log.warn(
            "전사 세션 중단: userId={}, sessionId={}, reason={}, errorCode={}, detail={}",
            attachment.userId,
            attachment.sessionId,
            reason,
            code,
            detail,
        )
        runCatching { lifecycleHandler.interrupt(attachment.sessionId, reason, attachment.epoch) }
            .onFailure { log.error("전사 세션 중단 상태 저장 실패: sessionId={}", attachment.sessionId, it) }
        metrics.sessionInterrupted(reason, attachment.sessionElapsed())
        attachment.emit(TranscriptionStreamEvent.Error(code, message))
        ended(attachment, EndCause.PROTOCOL_ERROR)
    }

    /**
     * 행에서 소리 길이를 세므로 행을 먼저 맞춘다. 대조는 상한까지만 기다린다 — stop 이 web 의 대기(25초)를 넘기면
     * 브라우저가 녹음이 끝났는지 모른다. 대조를 건너뛰어도 봉인 판정은 부풀지 않는다: COMPLETE 는 이 부착의 ACK 로
     * 세고, 행은 더할 뿐이다. 소리 길이는 행만큼만 센다. 실패는 삼킨다 — 봉인 못 한 세션은 워치독이 봉인한다.
     */
    private fun seal(attachment: TranscriptionAttachment, finalChunkSeq: Int?, caller: String) {
        audioIngestHandler.retryPendingRows()
        reconcileWithin(attachment.sessionId) { elapsedMs ->
            log.warn(
                "봉인 전 오디오 대조가 늦어 뒤로 미룹니다: caller={}, noteId={}, sessionId={}, elapsedMs={}",
                caller,
                attachment.noteId,
                attachment.sessionId,
                elapsedMs,
            )
        }
        runCatching {
            lifecycleHandler.sealAudio(
                attachment.sessionId,
                finalChunkSeq,
                attachment.durable?.ackedThroughSeq ?: attachment.highestChunkSeq,
                attachment.captureSpanSamples(),
                attachment.epoch,
                receivedSpanSamples = if (attachment.storedThrough(attachment.highestChunkSeq)) {
                    0
                } else {
                    attachment.captureSpanSamples()
                },
            )
        }.onFailure { log.error("세션 오디오 봉인 실패: sessionId={}", attachment.sessionId, it) }
    }

    /** 부착이 끝난 까닭. 로그의 `cause=` 값이다. */
    private enum class EndCause {
        DETACH,
        SUPERSEDED,
        DRAIN,
        BUFFER_FULL,
        STOP,
        CLOSED,
        PROTOCOL_ERROR,
        ;

        val wire: String get() = name.lowercase()
    }

    private companion object {
        /** 저장이 덜 끝났거나 버퍼가 찬 부착을 다시 붙게 할 때, 한 서버의 브라우저가 한꺼번에 몰리지 않게 흩뿌린다. */
        const val REATTACH_JITTER_MILLIS = 3_000

        /** 드레인 중인 서버가 새 부착을 돌려보낼 때. ALB 가 아직 이 태스크로 보내는 몇 초 동안 같은 곳을 연달아 두드리지 않게. */
        const val BOUNCE_JITTER_MILLIS = 500
        const val REATTACH_REASON = "SERVER_DRAINING"
        const val BUFFER_FULL_REASON = "BUFFER_FULL"
        const val STORE_INCOMPLETE_REASON = "STORE_INCOMPLETE"
    }
}
