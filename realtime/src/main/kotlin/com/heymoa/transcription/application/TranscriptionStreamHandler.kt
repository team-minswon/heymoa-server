package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.event.NoteTopicEvent
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.HandoverCut
import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.application.dto.LeaseState
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.HandoverSplice
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.UtteranceAccumulator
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
 * 세션은 녹음 한 번이고, 연결은 거기 붙는 부착이다. 연결이 끊겨도 세션은 ACTIVE 로 남는다. 끝나는 길은
 * 셋뿐이다 — stop, 회의 종료, 재개 창 동안 아무도 안 붙음(워치독).
 *
 * 이 클래스는 세션마다 부착([TranscriptionAttachment]) 하나를 맵에 두고, 부착을 끝내는 길(stop·해제·밀려남·접힘·드레인·
 * 프로토콜 오류)을 고른다. 길마다 순서가 다르다 — 공통 세 단계만 [windDown] 이 묶는다. 프레임 경로는 DB 를 묻지 않는다 —
 * 주인 확인은 5초마다 리스를 밀 때([renewLeases]) 한다.
 */
@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val handoverHandler: TranscriptionHandoverHandler,
    private val persistTranscriptSegmentHandler: PersistTranscriptSegmentHandler,
    private val sonioxClient: SonioxRealtimeTranscriptionClient,
    private val transcriptionContext: TranscriptionContextPort,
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
        transcriptionContext,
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
        // 노트는 부착(lifecycleHandler.attach)이 돌려줘야 안다. 대조는 그 앞에 띄우므로 사용자만 싣는다
        val reconcile = reconcileWithin(sessionId, noteId = null, userId, wait) { elapsedMs ->
            log.warn("부착 전 오디오 대조 실패: sessionId={}, reason=timeout, elapsedMs={}", sessionId, elapsedMs)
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
        attachment.chunks.resolveOriginIfPending()
        val connected = attachment.emit(
            TranscriptionStreamEvent.Connected(sessionId, attachment.epoch, attachment.durableThroughAtAttach),
        )
        // reason 이하 셋은 브라우저가 connect 헤더로 알린 값이다. 끊김 분포를 운영에서 다시 볼 유일한 길이다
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
            metrics.reattachGap(report.reason, Duration.ofMillis(disconnectedMs), attachment.traffic)
            // connected 를 못 넘겼으면 브라우저는 다시 두드린다. 그 시도가 이어진 끊김을 한 표본으로 잰다
            report.socketOpenedAt?.takeIf { connected }?.let { opened ->
                val serverSide = Duration.between(opened, clock.instant()).coerceAtLeast(Duration.ZERO)
                metrics.reattachDuration(
                    report.reason,
                    Duration.ofMillis(disconnectedMs) + serverSide,
                    attachment.traffic,
                )
            }
        }
    }

    /**
     * S3 대조(LIST·HEAD 는 호출마다 15초, 합계는 상한이 없다)를 상한까지만 기다린다. 넘으면 [onLate] 를 부른다 — 대조는
     * 뒤에서 마친다. 대조 스레드를 돌려준다.
     */
    private fun reconcileWithin(
        sessionId: String,
        noteId: String?,
        userId: String,
        wait: Duration = properties.audio.reconcileBeforeAttach,
        onLate: (elapsedMs: Long) -> Unit,
    ): Thread {
        val startedAt = System.nanoTime()
        val reconcile = Thread.ofVirtual().name("transcription-reconcile-$sessionId").start {
            withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId) {
                audioIngestHandler.reconcileSession(sessionId)
            }
        }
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
     * [finalChunkSeq] 까지 빈칸 없이 저장됐을 때만 완료한다. 브라우저는 completed 를 받으면 들고 있던 것을
     * 놓는다. 못 올렸거나 빈칸이 있으면 세션을 열어 둔 채 다시 붙으라고 한다 — 브라우저가 이어진 끝 다음부터 다시
     * 보내고 stop 을 다시 보낸다.
     */
    fun stop(sessionId: String, socketId: String, finalChunkSeq: Int) {
        val attachment = find(sessionId, socketId) ?: return
        if (!attachment.claim()) return
        // 끝날 때까지 맵에 둔다 — 리스 갱신이 계속 민다. stop 은 최대 20초(S3 10초 + 업체 10초)이고, 그 사이 리스가
        // 식으면 남이 회의를 끝내 마지막 발화가 거절된다
        attachment.logContext {
            try {
                complete(attachment, finalChunkSeq)
            } finally {
                attachments.remove(sessionId, attachment)
                ended(attachment, EndCause.STOP)
            }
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
                "전사 세션 완료 거절: sessionId={}, epoch={}, finalChunkSeq={}, reason=unsaved_audio, " +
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
        seal(attachment, finalChunkSeq, "stop", SealCause.STOPPED)
        try {
            val result = lifecycleHandler.complete(sessionId, attachment.epoch)
            if (result == CompleteResult.SUPERSEDED) {
                log.info("전사 세션 완료 무시: sessionId={}, epoch={}, reason=superseded", sessionId, attachment.epoch)
                attachment.emit(TranscriptionStreamEvent.Superseded(sessionId))
                attachment.sink.close()
                return
            }
            providerSentThrough.remove(sessionId)
            // 이미 닫혔으면 닫은 쪽(워치독·회의 종료)이 중단으로 셌다
            if (result ==
                CompleteResult.COMPLETED
            ) {
                metrics.sessionCompleted(attachment.sessionElapsed(), attachment.traffic)
            }
            log.info(
                "전사 세션 완료: userId={}, sessionId={}, epoch={}, elapsedMs={}, audioBytes={}, segmentCount={}, " +
                    "pendingUtteranceCount={}",
                attachment.userId,
                sessionId,
                attachment.epoch,
                attachment.elapsed().toMillis(),
                attachment.chunks.audioBytes,
                attachment.utterances.persistedSegmentCount,
                attachment.utterances.pendingCount(),
            )
            attachment.emit(TranscriptionStreamEvent.Completed(sessionId))
        } catch (exception: Exception) {
            log.error("전사 세션 완료 상태 저장 실패: sessionId={}", sessionId, exception)
            val interrupted = runCatching {
                lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR, attachment.epoch)
            }
                .onFailure { log.error("전사 세션 중단 상태 저장 실패: sessionId={}", sessionId, it) }
            // 저장에 실패했으면 세션은 ACTIVE 로 남고 워치독이 닫으며 센다
            if (interrupted.getOrDefault(false)) {
                metrics.sessionInterrupted(
                    TranscriptionSessionEndReason.INTERNAL_ERROR,
                    attachment.sessionElapsed(),
                    attachment.traffic,
                )
            }
            attachment.emit(
                TranscriptionStreamEvent.Error(TranscriptionStreamEvent.Code.INTERNAL_ERROR, "전사 세션을 완료하지 못했습니다."),
            )
        }
    }

    /**
     * 소켓이 끊겼다. 세션은 안 끝낸다 — 브라우저가 같은 세션에 다시 붙어 버퍼를 이어 보낸다.
     * 남은 소리를 올리고, 업체는 걸친 문장을 마무리하게 finish 로 닫는다.
     */
    fun detach(sessionId: String, socketId: String) {
        val attachment = find(sessionId, socketId) ?: return
        // 겹쳐서 넘기는 중이면 드레인이 마무리한다. 옛 web 은 reattach 를 받자마자 이 소켓을 닫는다
        attachment.sender?.let {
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
        attachment.startLogged("transcription-detach-${attachment.sessionId}") {
            // S3 는 최대 10초라 업체 마무리(3초)를 그 뒤에 세우면 걸친 문장이 기다리다 잘린다
            val provider = attachment.startLogged("transcription-finish-${attachment.sessionId}") {
                attachment.finishProvider()
            }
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
     * 밀렸으면 superseded, 회의가 끝났으면 접는다. DB 가 안 되면 주인이라고 보고 다음 주기에 다시 묻는다.
     *
     * 뒤에 미뤄 둔 행·발화·공백은 리스를 다 민 뒤 따로 쓴다. 한 회의의 발화가 노트 잠금에 걸려 기다리는 동안
     * 다른 회의의 리스가 식으면 남이 그 회의를 끝낸다. 앞 쓰기가 아직 돌면 이번은 건너뛴다.
     */
    fun renewLeases() {
        var dbReachable = true
        // 리스·미룬 저장은 부착 여럿을 한 스레드가 훑는다. 부착 하나를 다루는 동안만 그 노트를 싣는다
        attachments.values.forEach { attachment ->
            attachment.logContext {
                if (!attachment.wantsLease() || !dbReachable) return@logContext
                val state = attachment.renewLeaseOrHeld {
                    dbReachable = false
                    logLeaseFailure(attachment, it)
                }
                if (!dbReachable) return@logContext
                when (state) {
                    LeaseState.HELD -> Unit
                    LeaseState.SUPERSEDED -> supersede(attachment)
                    LeaseState.CLOSED -> fold(attachment)
                    LeaseState.DELETED -> discardDeleted(attachment)
                }
            }
        }
        if (flushing?.isAlive != true) {
            flushing = Thread.ofVirtual().name("transcription-flush").start(::flushDeferred)
        }
    }

    /** 삭제된 회의의 메모리 버퍼를 올리지 않고 업체 연결과 소켓을 닫습니다. */
    private fun discardDeleted(attachment: TranscriptionAttachment) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        attachment.durable?.abandon()
        attachment.gaps.discard()
        attachment.utterances.discard()
        attachment.startLogged("transcription-deleted-${attachment.sessionId}") {
            windDown(attachment, terminal = true) { attachment.branch.close(waits.providerFinish) }
            providerSentThrough.remove(attachment.sessionId)
            attachment.emit(TranscriptionStreamEvent.Completed(attachment.sessionId))
            attachment.sink.close()
            orphans.remove(attachment)
            ended(attachment, EndCause.CLOSED)
        }
    }

    private fun flushDeferred() {
        audioIngestHandler.retryPendingRows()
        attachments.values.forEach { it.logContext(it::flushDeferred) }
        flushOrphans()
    }

    private fun flushOrphans() {
        orphans.forEach { orphan ->
            orphan.logContext {
                orphan.flushDeferred()
                if (orphan.hasUnsaved() || !orphans.remove(orphan)) return@logContext
                // 뺀 사이 업체 갈래가 또 남겼으면 도로 넣는다. 그쪽은 이미 들어 있다고 보고 안 넣었을 수 있다
                if (orphan.hasUnsaved()) {
                    orphans += orphan
                    return@logContext
                }
                log.info("끝난 전사 부착의 밀린 발화 저장 완료: sessionId={}, epoch={}", orphan.sessionId, orphan.epoch)
            }
        }
    }

    /**
     * 이 서버가 내려간다. 부착마다 남은 소리를 올리고 행을 남긴 뒤 [TranscriptionStreamEvent.Reattach] 를 보내 다른
     * 서버로 옮기게 하고 닫는다. 세션은 안 끝낸다. 한 번만 돈다 — 두 번째 부름은 첫 부름이 끝날 때까지 기다린다.
     *
     * 흩는 것은 여기서, 소켓을 살린 채 한다. 부착들이 [TranscriptionWaits.drainSpread] 안에서 차례로 옮겨 새 서버로 한꺼번에
     * 몰리지 않는다. 브라우저에게 기다리라고 하면 소켓을 버린 채 기다려 끊김이 실시간 복구 창(3초)을 넘고 그만큼 글자가 빈다.
     *
     * 올리는 동안 들어온 조각은 S3 로 안 가고 옛 업체 갈래에만 간다 — 브라우저가 새 부착에 다시 보내므로
     * S3 에는 거기서 남고, 업체에는 새 부착이 가장 새 3초만 보내므로 여기서 안 들으면 글자가 빈다.
     *
     * [within] 은 이 서버가 소켓을 잃기까지 남은 시간이다. 겹쳐서 넘기기는 그 안에 자른다.
     */
    fun drainAll(within: Duration) {
        val stopAt = System.nanoTime() + within.toNanos()
        val budget = waits.drainBudget(within)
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
        log.info("전사 부착 옮기기 시작: attachmentCount={}", all.size)
        val results = ConcurrentHashMap.newKeySet<Pair<Long, Long>>()
        val deadline = startedAt + budget.toNanos()
        all.mapIndexed { index, attachment ->
            val spreadMs = waits.drainSpreadMs(index, all.size)
            attachment.startLogged("transcription-drain-${attachment.sessionId}") {
                Thread.sleep(spreadMs)
                drain(attachment, spreadMs, waits.drainEndpoint, stopAt)?.let(results::add)
            }
        }.forEach { it.join(Duration.ofNanos((deadline - System.nanoTime()).coerceAtLeast(1))) }
        audioIngestHandler.retryPendingRows()
        flushOrphans()
        val lost = orphans.sumOf { it.utterances.pendingCount() }
        if (lost > 0) {
            // 줄은 이 인스턴스 메모리다. 내려가면 다시 쓸 주기가 없다 — 사람이 봐야 하는 유실이다
            log.error("서버가 내려가 못 쓴 발화를 잃습니다: orphans={}, pendingUtterances={}", orphans.size, lost)
        }
        log.info(
            "전사 부착 옮기기 완료: attachmentCount={}, elapsedMs={}, flushElapsedMs={}, spreadElapsedMs={}, providerFinishElapsedMs={}",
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
     * 말 도중에 넘기면 옛 스트림이 반쪽 단어를 강제로 확정하고 새 스트림은 나머지 반쪽부터 듣는다. 그래서 먼저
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
        if (!endpointWait.isZero && !attachment.takingOver) {
            val sender = HandoverSender(attachment, handoverHandler, metrics, waits)
            if (sender.open()) return sender.keepingAlive { handOver(attachment, sender, spreadMs, stopAt) }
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
            "전사 부착 넘기기 완료: sessionId={}, epoch={}, ackedThroughSeq={}, flushElapsedMs={}, spreadElapsedMs={}, " +
                "atEndpoint={}, endpointWaitElapsedMs={}",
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
        attachment.utterances.flushPending()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

    /**
     * 두 스트림을 겹쳐서 넘긴다. 올리고 행을 남긴 뒤 겹치라는 reattach 를 보내고, 자르기는 [HandoverSender] 가 한다. 자른 뒤로는
     * 이 소켓으로 올 소리가 새 부착 몫이라 닫는다.
     */
    private fun handOver(
        attachment: TranscriptionAttachment,
        sender: HandoverSender,
        spreadMs: Long,
        stopAt: Long,
    ): Pair<Long, Long> {
        attachment.startHandover(sender)
        attachment.draining = true
        val flushStartedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        audioIngestHandler.retryPendingRows()
        val flushedMs = millisSince(flushStartedAt)
        attachment.emit(reattach(overlap = true))
        val reattachedAt = System.nanoTime()
        log.info(
            "전사 부착 겹쳐 넘기기 완료: sessionId={}, epoch={}, ackedThroughSeq={}, flushElapsedMs={}, spreadElapsedMs={}",
            attachment.sessionId,
            attachment.epoch,
            attachment.durable?.ackedThroughSeq,
            flushedMs,
            spreadMs,
        )
        sender.cut(reattachedAt, stopAt)
        attachment.branch.close()
        attachments.remove(attachment.sessionId, attachment)
        attachment.utterances.flushPending()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

    private fun logLeaseFailure(attachment: TranscriptionAttachment, exception: Exception) = log.warn(
        "전사 리스 갱신 실패: sessionId={}, exception={}",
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
        attachment.utterances.flushPending()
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
     * finish 로 닫되 새 부착의 시작을 막지 않게 스레드에서 한다. [started] 가 아니면 경합에 져 아무것도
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
        attachment.startLogged("transcription-supersede-${attachment.sessionId}") {
            windDown(attachment, terminal = false) { attachment.finishProvider() }
            ended(attachment, EndCause.SUPERSEDED)
        }
    }

    /**
     * 쉬던 부착에 조각이 다시 왔다. 쉬는 동안 리스를 안 밀어 DB 를 안 봤으니, 업체로 보내기 전에 아직 주인인지 한 번
     * 민다. 망이 먹통인 사이 회의가 끝났으면 밀린 조각이 업체로 가 발화가 전부 닫힌 세션에 버려진다.
     */
    private fun confirmOwnerOnResume(attachment: TranscriptionAttachment, idleMs: Long) {
        val state = attachment.renewLeaseOrHeld { logLeaseFailure(attachment, it) }
        if (state == LeaseState.HELD) {
            attachment.chunks.releaseHeld()
            return
        }
        log.info(
            "쉬던 전사 부착 종료 완료: sessionId={}, epoch={}, sessionStatus={}, idleMs={}",
            attachment.sessionId,
            attachment.epoch,
            state,
            idleMs,
        )
        when (state) {
            LeaseState.SUPERSEDED -> supersede(attachment)
            LeaseState.DELETED -> discardDeleted(attachment)
            LeaseState.CLOSED -> fold(attachment)
            LeaseState.HELD -> Unit
        }
    }

    /**
     * 세션이 다른 경로(워치독·새 시작)로 닫혔다. 남은 소리를 올리고 봉인한다. 받은 것을 빈칸 없이 다 저장했을 때만
     * 정상 종료(completed)로 말한다 — 아니면 브라우저가 들고 있게, 다시 받을 수 없는 세션이라고 말한다.
     */
    private fun fold(attachment: TranscriptionAttachment) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        attachment.startLogged("transcription-fold-${attachment.sessionId}") {
            attachment.durable?.finish(waits.flush)
            windDown(attachment, terminal = true) { attachment.branch.close(waits.providerFinish) }
            // 누가 닫았는지는 행에 있다. 워치독·새 시작·회의 종료가 모두 이 길로 온다. 중단은 닫은 쪽이 이미 셌다
            val endReason = runCatching { lifecycleHandler.closedReason(attachment.sessionId) }.getOrNull()
            seal(attachment, finalChunkSeq = null, "fold", SealCause.closedBy(endReason))
            providerSentThrough.remove(attachment.sessionId)
            // 확인 스레드는 쉬다 온 조각이 S3 줄에 서기 전에 접을 수 있다. 그 조각은 닫힌 세션 몫이라 빼고 센다
            val chunks = attachment.chunks
            val stored = attachment.storedThrough(
                if (chunks.checkingOwner) chunks.highestBeforeResume else chunks.highestChunkSeq,
            )
            // 쉬다 다시 온 조각은 업체로 안 갔다. 다 저장했어도 completed 면 브라우저가 그 구간을 전사된 것으로 안다
            if (!chunks.checkingOwner && stored) {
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
                        attachment.chunks.highestChunkSeq,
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
            "전사 부착 종료 완료: sessionId={}, epoch={}, cause={}, elapsedMs={}, lastAckSeq={}, providerFinishElapsedMs={}",
            attachment.sessionId,
            attachment.epoch,
            cause.wire,
            attachment.elapsed().toMillis(),
            attachment.durable?.ackedThroughSeq,
            attachment.providerFinishMs,
        )
        attachment.keepIfUnsaved()
        val pending = attachment.utterances.pendingCount()
        if (pending > 0) {
            log.warn(
                "미저장 발화를 남기고 전사 부착 종료: sessionId={}, epoch={}, pendingUtteranceCount={}, cause={}",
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
        if (attachment.renewLeaseOrHeld() == LeaseState.SUPERSEDED) {
            log.info(
                "전사 프로토콜 오류 무시: sessionId={}, epoch={}, errorCode={}, detail={}, reason=superseded",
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
        seal(attachment, finalChunkSeq = null, "protocol_error", SealCause.PROTOCOL_ERROR)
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
        val interrupted = runCatching { lifecycleHandler.interrupt(attachment.sessionId, reason, attachment.epoch) }
            .onFailure { log.error("전사 세션 중단 상태 저장 실패: sessionId={}", attachment.sessionId, it) }
        // 이미 닫혔으면 닫은 쪽이 셌다. 저장에 실패했으면 세션은 ACTIVE 로 남고 워치독이 닫으며 센다
        if (interrupted.getOrDefault(false)) {
            metrics.sessionInterrupted(reason, attachment.sessionElapsed(), attachment.traffic)
        }
        attachment.emit(TranscriptionStreamEvent.Error(code, message))
        ended(attachment, EndCause.PROTOCOL_ERROR)
    }

    /**
     * 행에서 소리 길이를 세므로 행을 먼저 맞춘다. 대조는 상한까지만 기다린다 — stop 이 web 의 대기(25초)를 넘기면
     * 브라우저가 녹음이 끝났는지 모른다. 대조를 건너뛰어도 봉인 판정은 부풀지 않는다: COMPLETE 는 이 부착의 ACK 로
     * 세고, 행은 더할 뿐이다. 소리 길이는 행만큼만 센다. 실패는 삼킨다 — 봉인 못 한 세션은 워치독이 봉인한다.
     */
    private fun seal(attachment: TranscriptionAttachment, finalChunkSeq: Int?, caller: String, cause: SealCause) {
        audioIngestHandler.retryPendingRows()
        reconcileWithin(attachment.sessionId, attachment.noteId, attachment.userId) { elapsedMs ->
            log.warn(
                "봉인 전 오디오 대조 실패: caller={}, noteId={}, sessionId={}, reason=timeout, elapsedMs={}",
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
                attachment.durable?.ackedThroughSeq ?: attachment.chunks.highestChunkSeq,
                attachment.chunks.captureSpanSamples(),
                attachment.epoch,
                receivedSpanSamples = if (attachment.storedThrough(attachment.chunks.highestChunkSeq)) {
                    0
                } else {
                    attachment.chunks.captureSpanSamples()
                },
                cause = cause,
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
