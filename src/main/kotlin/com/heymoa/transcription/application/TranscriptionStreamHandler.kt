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
    private val attachments = ConcurrentHashMap<String, Attachment>()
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
     * 뒤늦게 낸 발화·공백도 여기로 온다([Attachment.keepIfUnsaved]).
     */
    // ponytail: 인스턴스 메모리라 이 서버가 죽으면 잃는다(드레인은 ERROR 로 알린다). 넘기려면 Valkey 에 둔다
    private val orphans = ConcurrentHashMap.newKeySet<Attachment>()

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
        val attachment = Attachment(userId, socketId, sink, attached, resendFromSeq, reconcile)
        var previous: Attachment? = null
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
            onLate(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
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

    private fun complete(attachment: Attachment, finalChunkSeq: Int) {
        val sessionId = attachment.sessionId
        val stoppedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        if (!attachment.storedThrough(finalChunkSeq)) {
            audioIngestHandler.retryPendingRows()
            attachment.branch.close(waits.providerFinish)
            attachment.endHandover(terminal = false)
            attachment.flushPendingUtterances()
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
        attachment.awaitHandoverCut(stoppedAt + waits.handoverReserve.toNanos())
        attachment.finishProvider(properties.soniox.finalDrainTimeout)
        attachment.endHandover(terminal = true)
        attachment.flushPendingUtterances()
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

    private fun release(attachment: Attachment, cause: EndCause) {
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
            provider.join()
            attachment.endHandover(terminal = false)
            attachment.flushPendingUtterances()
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
            val state = try {
                lifecycleHandler.renewLease(attachment.sessionId, attachment.epoch)
            } catch (exception: Exception) {
                dbReachable = false
                log.warn(
                    "전사 리스 갱신 실패, 주인으로 보고 계속합니다: sessionId={}, exception={}",
                    attachment.sessionId,
                    exception.javaClass.simpleName,
                )
                return@forEach
            }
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
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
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
        attachment: Attachment,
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
        val endpointWaitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - endpointStartedAt)
        // 끝날 때까지 맵에 둔다 — 올리는 동안 오는 조각을 받아 업체로 넘겨야 한다
        attachment.draining = true
        val flushStartedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        // 올리고 행까지 남긴 뒤에 옮기라고 한다. 먼저 말하면 다른 인스턴스의 durable 이 꼬리를 모른다
        audioIngestHandler.retryPendingRows()
        val flushedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - flushStartedAt)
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
        // 넘겨받는 중이었으면 자른 자리를 시한까지 기다려 든 것을 낸다. 지키는 스레드에 맡기면 프로세스와 함께 사라진다
        attachment.awaitHandoverCut(stopAt - waits.handoverReserve.toNanos())
        attachment.endHandover(terminal = true)
        attachments.remove(attachment.sessionId, attachment)
        attachment.flushPendingUtterances()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

    private fun openHandover(attachment: Attachment): Boolean = try {
        lifecycleHandler.openHandover(attachment.sessionId, attachment.epoch)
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
    private fun <T> keepingHandoverAlive(attachment: Attachment, block: () -> T): T {
        val done = CountDownLatch(1)
        // 인터럽트로 멈추지 않는다 — 가상 스레드는 소켓 입출력 중 인터럽트되면 그 JDBC 연결을 닫는다
        Thread.ofVirtual().name("transcription-handover-alive-${attachment.sessionId}").start {
            do {
                runCatching { lifecycleHandler.markHandoverAlive(attachment.sessionId, attachment.epoch) }
            } while (!done.await(waits.poll.toMillis(), TimeUnit.MILLISECONDS))
            // 적는 이 스레드에서 치워야 마지막 적기가 행을 되살리지 않는다. 못 자른 넘기기의 행은 남는다 — 새 부착이 멎은 것을 본다
            runCatching { lifecycleHandler.clearHandoverAlive(attachment.sessionId) }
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
    private fun handOver(attachment: Attachment, spreadMs: Long, stopAt: Long): Pair<Long, Long> {
        val out = attachment.startHandover()
        attachment.draining = true
        val flushStartedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
        audioIngestHandler.retryPendingRows()
        val flushedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - flushStartedAt)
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
                lifecycleHandler.handoverAccepted(attachment.sessionId, attachment.epoch)
            }.getOrDefault(false)
        val overlapStartedAt = System.nanoTime()
        if (accepted) {
            attachment.beginOverlap(waits.handoverContext)
            val capAt = minOf(overlapStartedAt + waits.handoverCap.toNanos(), lastCutAt)
            while (!out.socketClosed && System.nanoTime() < capAt) {
                // DB 가 안 되면 멈춘 것으로 본다 — 자르지 않고 받아 적는 쪽이 안 잃는다
                out.successorHeardMs =
                    runCatching { lifecycleHandler.handoverHeard(attachment.sessionId, attachment.epoch) }.getOrNull()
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
                lifecycleHandler.closeHandover(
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
            if (succeeded) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - overlapStartedAt) else null,
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - reattachedAt),
        )
        attachment.branch.close()
        attachments.remove(attachment.sessionId, attachment)
        attachment.flushPendingUtterances()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

    /** 새 부착이 [deadline] 전에 붙으면 true. DB 가 안 되면 아직 안 붙은 것으로 본다. */
    private fun awaitSuccessor(attachment: Attachment, out: Outgoing, deadline: Long): Boolean {
        while (!out.socketClosed && System.nanoTime() < deadline) {
            val lease = runCatching { lifecycleHandler.renewLease(attachment.sessionId, attachment.epoch) }
                .getOrDefault(LeaseState.HELD)
            if (lease == LeaseState.SUPERSEDED) return true
            if (lease == LeaseState.CLOSED) return false
            Thread.sleep(waits.poll.toMillis())
        }
        return false
    }

    private fun reattach(reason: String = REATTACH_REASON, maxDelayMs: Int = 0, overlap: Boolean = false) =
        TranscriptionStreamEvent.Reattach(
            delayMs = ThreadLocalRandom.current().nextInt(maxDelayMs + 1),
            reason = reason,
            overlap = overlap,
        )

    private fun find(sessionId: String, socketId: String): Attachment? =
        attachments[sessionId]?.takeIf { it.socketId == socketId }

    /**
     * 더 새 부착에 밀렸다. 올리지 않는다 — 브라우저가 새 부착에 다시 보낸다. 업체는 걸친 문장을 마무리하게
     * finish 로 닫되 새 부착의 시작을 막지 않게 스레드에서 한다 (D-11). [started] 가 아니면 경합에 져 아무것도
     * 안 보낸 부착이라 닫기만 한다.
     */
    private fun supersede(attachment: Attachment, started: Boolean = true) {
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
            attachment.finishProvider()
            attachment.endHandover(terminal = false)
            attachment.flushPendingUtterances()
            ended(attachment, EndCause.SUPERSEDED)
        }
    }

    /**
     * 쉬던 부착에 조각이 다시 왔다. 쉬는 동안 리스를 안 밀어 DB 를 안 봤으니, 업체로 보내기 전에 아직 주인인지 한 번
     * 민다. 망이 먹통인 사이 회의가 끝났으면 밀린 조각이 업체로 가 발화가 전부 닫힌 세션에 버려진다.
     */
    private fun confirmOwnerOnResume(attachment: Attachment, idleMs: Long) {
        val state = try {
            lifecycleHandler.renewLease(attachment.sessionId, attachment.epoch)
        } catch (exception: Exception) {
            log.warn(
                "전사 리스 갱신 실패, 주인으로 보고 계속합니다: sessionId={}, exception={}",
                attachment.sessionId,
                exception.javaClass.simpleName,
            )
            LeaseState.HELD
        }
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
    private fun fold(attachment: Attachment) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        Thread.ofVirtual().name("transcription-fold-${attachment.sessionId}").start {
            attachment.durable?.finish(waits.flush)
            attachment.branch.close(waits.providerFinish)
            attachment.endHandover(terminal = true)
            attachment.flushPendingUtterances()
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
    private fun ended(attachment: Attachment, cause: EndCause) {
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
        attachment: Attachment,
        code: TranscriptionStreamEvent.Code,
        message: String,
        detail: String,
    ) {
        // 다른 서버의 새 부착에 밀린 것을 다음 리스 갱신 전까지 모를 수 있다. 그 세션은 새 부착 것이라 끊지 않는다.
        // DB 가 안 되면 주인으로 본다 — 끊는 쪽도 에포크를 보므로 새 부착은 안 끊긴다
        val lease = runCatching { lifecycleHandler.renewLease(attachment.sessionId, attachment.epoch) }
            .getOrDefault(LeaseState.HELD)
        if (lease == LeaseState.SUPERSEDED) {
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
        attachment.branch.close(waits.providerFinish)
        attachment.endHandover(terminal = true)
        attachment.flushPendingUtterances()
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
    private fun seal(attachment: Attachment, finalChunkSeq: Int?, caller: String) {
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

    private inner class Attachment(
        val userId: String,
        val socketId: String,
        val sink: TranscriptionAttachmentSink,
        attached: AttachedTranscriptionSession,
        resendFromSeq: Int?,
        private val reconcile: Thread,
    ) : SonioxBranch.Listener {
        val sessionId = attached.sessionId
        val noteId = attached.noteId
        val epoch = attached.epoch
        private val noteOffsetMs = attached.noteOffsetMs
        private val transcribedThroughMs = attached.transcribedThroughMs
        private val sessionStartedAt = attached.startedAt
        private val attachedAtNanos = System.nanoTime()
        val gaps = TranscriptGapRecorder(sessionId, epoch, gapRepository)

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
                onOverflow = {
                    emit(reattach(BUFFER_FULL_REASON, REATTACH_JITTER_MILLIS))
                    // 서버가 닫은 소켓은 연결 해제 이벤트가 이 부착을 못 찾는다. 스스로 떼야 리스를 더 안 민다
                    release(this, EndCause.BUFFER_FULL)
                    sink.close()
                },
            )
        } else {
            null
        }
        val branch =
            SonioxBranch(
                sessionId,
                epoch,
                sonioxClient,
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
                Thread.ofVirtual().name("transcription-resume-$sessionId").start { confirmOwnerOnResume(this, idleMs) }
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
            providerFinishMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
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
        private fun watchHandover(incoming: Incoming) =
            Thread.ofVirtual().name("transcription-handover-$sessionId").start {
                val deadline = System.nanoTime() + waits.handoverHold.toNanos()
                var settleBy: Long? = null
                var reportedHeardMs: Long? = null
                while (true) {
                    if (branch.lock.withLock { incoming.cut == null }) {
                        runCatching { lifecycleHandler.handoverCut(sessionId, incoming.fromEpoch) }.getOrNull()
                            ?.let(incoming::cutKnown)
                    }
                    val heardMs = incoming.heardMs
                    if (heardMs != null && heardMs != reportedHeardMs && !claimed.get()) {
                        runCatching {
                            lifecycleHandler.recordHandoverHeard(sessionId, incoming.fromEpoch, epoch, heardMs)
                        }
                            .onSuccess { reportedHeardMs = heardMs }
                    }
                    val uncut = branch.lock.withLock { incoming.cut == null }
                    val fromStalledMs = if (uncut) {
                        runCatching {
                            lifecycleHandler.handoverFromStalledMs(sessionId, incoming.fromEpoch)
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
                    if (expired) runCatching { lifecycleHandler.abandonHandover(sessionId, incoming.fromEpoch) }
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
            lifecycleHandler.lastTranscribed(sessionId, branch.lock.withLock { incoming?.heldEndMs() })
        }.getOrNull()

        /** stop 이 넘겨받는 중이면 옛 스트림이 자르기를 [until] 까지 기다린다. */
        fun awaitHandoverCut(until: Long) {
            val incoming = incoming ?: return
            while (System.nanoTime() < until) {
                if (branch.lock.withLock { incoming.cut != null || incoming.released }) return
                runCatching { lifecycleHandler.handoverCut(sessionId, incoming.fromEpoch) }.getOrNull()?.let {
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
    }

    private class Arrival(val endSamples: Long, val atNanos: Long)

    /** 넘겨주는 쪽의 상태. 드레인 스레드와 업체 갈래가 같이 본다. */
    private class Outgoing {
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

/**
 * 전사가 기다리는 상한과 주기. 기본값이 운영 값이다 — 시험만 줄여 넣는다. 기다림을 지우지 않고 짧게 할 뿐이라 시한을 넘는
 * 갈래는 시험에서도 진짜로 시한을 넘는다.
 */
data class TranscriptionWaits(
    /** 적재·전사 스레드가 줄을 들여다보는 주기. 끝내라는 표시를 이 주기로 알아챈다. */
    val poll: Duration = Duration.ofMillis(250),
    /** 못 올린 오브젝트를 다시 올리기까지. */
    val uploadRetry: Duration = Duration.ofSeconds(1),
    /** stop·해제·드레인이 남은 소리를 올리려고 기다리는 상한. S3 는 호출당 15초 상한이 따로 있다. */
    val flush: Duration = Duration.ofSeconds(10),
    /**
     * 끊김·밀려남·드레인 때 업체의 마지막 응답을 기다리는 상한 (D-11). 그동안 회의 하나가 업체 칸 둘을 쓴다.
     * 드레인은 ECS stopTimeout 30초 안에 S3([flush])와 이것이 들어가야 한다.
     */
    val providerFinish: Duration = Duration.ofSeconds(3),
    /**
     * 드레인에서 부착들이 차례로 옮기는 폭. ALB 가 소켓을 끊기 약 60초 전에 시작하므로(qa.md 「드레인 신호 실측」) 넉넉하다.
     * ponytail: 부착 수와 무관한 고정 폭이다. 태스크당 수백 부착이면 새 서버의 부착 처리량을 재고 늘린다.
     */
    val drainSpread: Duration = Duration.ofSeconds(3),
    /**
     * 드레인에서 부착마다 발화 끝(`<end>`)을 기다리는 상한 (APP-725). 진짜 업체 흉내에서 0.3~4.4초였다. 드레인이 부착을
     * 기다리는 시한은 [drainSpread] + 이것 + [flush] + [providerFinish] = 22초다. ECS 에서는 제어면 신호로 SIGTERM 보다
     * 약 55초 먼저 시작한다. 컨텍스트 종료로만 알면 graceful shutdown(최대 20초)과 더해 stopTimeout 30초를 넘을 수 있다.
     */
    val drainEndpoint: Duration = Duration.ofSeconds(6),
    /** 브라우저는 소켓이 받는 대로 밀린 조각을 곧바로 민다. 드는 동안은 업체로 안 가므로 짧게 둔다. */
    val originChunkWait: Duration = Duration.ofSeconds(2),
    /** 마무리가 원점을 기다리는 상한. 가장 앞 조각 기다림에 행 쓰기 한 번 몫을 더했다. stop 은 S3 10초 + 업체 10초라 25초 안이다. */
    val originSettle: Duration = originChunkWait.plusSeconds(3),
    /** 두 스트림 겹치기(APP-728). 옛 서버가 reattach 뒤 새 부착을 기다리는 상한. 넘으면 옛 스트림을 마무리하고 그 끝에서 자른다. */
    val handoverAttach: Duration = Duration.ofSeconds(5),
    /** 새 부착이 붙은 뒤 이만큼 지난 소리의 `<end>` 에서 자른다. 흉내에서 1초는 갓 연 스트림이 첫 말을 뭉갰고 3초는 안 뭉갰다. */
    val handoverContext: Duration = Duration.ofSeconds(3),
    /** 새 부착이 붙은 뒤 `<end>` 가 이때까지 안 오면 옛 스트림의 마지막 어절 앞에서 자른다. 흉내에서 넘김의 6% 가 여기 닿았다. */
    val handoverCap: Duration = Duration.ofSeconds(16),
    /**
     * 새 부착이 옛 스트림의 자른 자리를 모른 채 기다리는 상한. 옛 서버가 자르기까지 최악은 새 부착 대기 + [handoverCap] + 마무리
     * [providerFinish] 다. 넘으면 옛 서버가 죽은 것으로 보고 가장 늦게 저장된 발화를 이음매로 쓰고 넘기기를 거둔다. 자른 자리를 안 뒤
     * 새 스트림이 이음매 너머를 확정하기를 기다리는 상한이기도 하다 — 흉내에서 최대 9초였다.
     */
    val handoverHold: Duration = Duration.ofSeconds(30),
    /**
     * 옛 스트림의 `<end>` 자리보다 새 스트림이 들은 끝이 이만큼 넘게 뒤처지면 새 스트림이 멈춘 것으로 보고 자르지 않는다. 새 부착이 들은
     * 끝을 세션 행에 알리고 옛 서버가 읽기까지 주기 둘(0.5초)과 업체 응답 지연(수백 ms)이 끼므로 그보다 넉넉히 둔다.
     */
    val handoverStall: Duration = Duration.ofSeconds(3),
    /** 드레인 시한 앞에 남기는 몫. 겹침은 이만큼 앞에서 자른다 — 멈춘 새 스트림 대신 옛 스트림을 마무리하는 [providerFinish] 가 들어간다. */
    val handoverReserve: Duration = providerFinish.plusSeconds(2),
)
