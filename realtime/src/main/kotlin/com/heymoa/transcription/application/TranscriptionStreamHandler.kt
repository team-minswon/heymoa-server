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

    private val attachments = ConcurrentHashMap<String, TranscriptionAttachment>()
    private val draining = AtomicBoolean()

    private val drained = CountDownLatch(1)

    private val providerSentThrough = ConcurrentHashMap<String, ConcurrentHashMap<Int, Int>>()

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

    @Volatile
    private var flushing: Thread? = null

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
        audioIngestHandler.retryPendingRows()
        val wait = if (report.reason ==
            ReconnectReason.SERVER_REATTACH
        ) {
            Duration.ZERO
        } else {
            properties.audio.reconcileBeforeAttach
        }
        val reconcile = reconcileWithin(sessionId, noteId = null, userId, wait) { elapsedMs ->
            log.warn("부착 전 오디오 대조 실패: sessionId={}, reason=timeout, elapsedMs={}", sessionId, elapsedMs)
        }
        val attached = lifecycleHandler.attach(userId, sessionId, clientInstanceId)
        if (attached.stopping) {
            sink.emit(reattach("STOP_FINALIZING", BOUNCE_JITTER_MILLIS))
            sink.close()
            return
        }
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
        if (draining.get()) {
            drain(attachment)
            return
        }
        attachment.chunks.resolveOriginIfPending()
        val connected = attachment.emit(
            TranscriptionStreamEvent.Connected(sessionId, attachment.epoch, attachment.durableThroughAtAttach),
        )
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

    fun stop(sessionId: String, socketId: String, finalChunkSeq: Int) {
        val attachment = find(sessionId, socketId) ?: return
        if (!attachment.claim()) return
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
        try {
            if (!lifecycleHandler.beginStop(sessionId, attachment.epoch, finalChunkSeq)) {
                windDown(attachment, terminal = false) { attachment.branch.close(waits.providerFinish) }
                attachment.emit(TranscriptionStreamEvent.Superseded(sessionId))
                attachment.sink.close()
                return
            }
            windDown(attachment, terminal = true) {
                attachment.awaitHandoverCut(stoppedAt + waits.handoverReserve.toNanos())
                attachment.finishProvider(properties.soniox.finalDrainTimeout)
            }
            if (!awaitStopPersistence(attachment, finalChunkSeq)) {
                log.warn("전사 세션 완료 저장 시한 초과: sessionId={}, epoch={}", sessionId, attachment.epoch)
                interruptStop(attachment)
                return
            }
            val result = lifecycleHandler.complete(sessionId, attachment.epoch)
            if (result == CompleteResult.SUPERSEDED) {
                log.info("전사 세션 완료 무시: sessionId={}, epoch={}, reason=superseded", sessionId, attachment.epoch)
                attachment.emit(TranscriptionStreamEvent.Superseded(sessionId))
                attachment.sink.close()
                return
            }
            providerSentThrough.remove(sessionId)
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
            interruptStop(attachment)
        }
    }

    private fun awaitStopPersistence(attachment: TranscriptionAttachment, finalChunkSeq: Int): Boolean {
        val deadline = System.nanoTime() + waits.flush.toNanos()
        do {
            attachment.flushDeferred()
            if (attachment.branch.isClosed() && !attachment.hasUnsaved() &&
                seal(attachment, finalChunkSeq, "stop", SealCause.STOPPED)
            ) {
                return true
            }
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) return false
            TimeUnit.NANOSECONDS.sleep(minOf(waits.uploadRetry.toNanos(), remaining))
        } while (true)
    }

    private fun interruptStop(attachment: TranscriptionAttachment) {
        val sessionId = attachment.sessionId
        windDown(attachment, terminal = true) { attachment.branch.close(waits.providerFinish) }
        val interrupted = runCatching {
            lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR, attachment.epoch)
        }.onFailure { log.error("전사 세션 중단 상태 저장 실패: sessionId={}", sessionId, it) }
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

    fun detach(sessionId: String, socketId: String) {
        val attachment = find(sessionId, socketId) ?: return
        attachment.sender?.let {
            it.socketClosed = true
            return
        }
        release(attachment, EndCause.DETACH)
    }

    private fun bufferFull(attachment: TranscriptionAttachment) {
        attachment.emit(reattach(BUFFER_FULL_REASON, REATTACH_JITTER_MILLIS))
        release(attachment, EndCause.BUFFER_FULL)
        attachment.sink.close()
    }

    private fun release(attachment: TranscriptionAttachment, cause: EndCause) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        attachment.startLogged("transcription-detach-${attachment.sessionId}") {
            val provider = attachment.startLogged("transcription-finish-${attachment.sessionId}") {
                attachment.finishProvider()
            }
            attachment.durable?.finish(waits.flush)
            audioIngestHandler.retryPendingRows()
            windDown(attachment, terminal = false, provider::join)
            ended(attachment, cause)
        }
    }

    fun renewLeases() {
        var dbReachable = true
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
                if (orphan.hasUnsaved()) {
                    orphans += orphan
                    return@logContext
                }
                log.info("끝난 전사 부착의 밀린 발화 저장 완료: sessionId={}, epoch={}", orphan.sessionId, orphan.epoch)
            }
        }
    }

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

    private fun drain(
        attachment: TranscriptionAttachment,
        spreadMs: Long = 0,
        endpointWait: Duration = Duration.ZERO,
        stopAt: Long = System.nanoTime(),
    ): Pair<Long, Long>? {
        if (!attachment.claim()) return null
        if (!endpointWait.isZero && !attachment.takingOver) {
            val sender = HandoverSender(attachment, handoverHandler, metrics, waits)
            if (sender.open()) return sender.keepingAlive { handOver(attachment, sender, spreadMs, stopAt) }
        }
        val endpointStartedAt = System.nanoTime()
        val atEndpoint = !endpointWait.isZero && attachment.awaitEndpoint(endpointWait)
        val endpointWaitMs = millisSince(endpointStartedAt)
        attachment.draining = true
        val flushStartedAt = System.nanoTime()
        attachment.durable?.finish(waits.flush)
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
        attachment.finishProvider()
        attachment.awaitHandoverCut(stopAt - waits.handoverReserve.toNanos())
        attachment.endHandover(terminal = true)
        attachments.remove(attachment.sessionId, attachment)
        attachment.utterances.flushPending()
        attachment.sink.close()
        ended(attachment, EndCause.DRAIN)
        return flushedMs to spreadMs
    }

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

    private fun fold(attachment: TranscriptionAttachment) {
        if (!attachment.claim()) return
        attachments.remove(attachment.sessionId, attachment)
        attachment.startLogged("transcription-fold-${attachment.sessionId}") {
            attachment.durable?.finish(waits.flush)
            windDown(attachment, terminal = true) { attachment.branch.close(waits.providerFinish) }
            val endReason = runCatching { lifecycleHandler.closedReason(attachment.sessionId) }.getOrNull()
            seal(attachment, finalChunkSeq = null, "fold", SealCause.closedBy(endReason))
            providerSentThrough.remove(attachment.sessionId)
            val chunks = attachment.chunks
            val stored = attachment.storedThrough(
                if (chunks.checkingOwner) chunks.highestBeforeResume else chunks.highestChunkSeq,
            )
            if (!chunks.checkingOwner && stored) {
                attachment.emit(TranscriptionStreamEvent.Completed(attachment.sessionId))
            } else {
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

    private fun ended(attachment: TranscriptionAttachment, cause: EndCause) {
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
        if (interrupted.getOrDefault(false)) {
            metrics.sessionInterrupted(reason, attachment.sessionElapsed(), attachment.traffic)
        }
        attachment.emit(TranscriptionStreamEvent.Error(code, message))
        ended(attachment, EndCause.PROTOCOL_ERROR)
    }

    private fun seal(
        attachment: TranscriptionAttachment,
        finalChunkSeq: Int?,
        caller: String,
        cause: SealCause,
    ): Boolean {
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
        return runCatching {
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
        }.onFailure {
            if (caller == "stop") {
                log.warn("세션 오디오 봉인 재시도: sessionId={}, exception={}", attachment.sessionId, it.javaClass.simpleName)
            } else {
                log.error("세션 오디오 봉인 실패: sessionId={}", attachment.sessionId, it)
            }
        }.isSuccess
    }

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
        const val REATTACH_JITTER_MILLIS = 3_000

        const val BOUNCE_JITTER_MILLIS = 500
        const val REATTACH_REASON = "SERVER_DRAINING"
        const val BUFFER_FULL_REASON = "BUFFER_FULL"
        const val STORE_INCOMPLETE_REASON = "STORE_INCOMPLETE"
    }
}
