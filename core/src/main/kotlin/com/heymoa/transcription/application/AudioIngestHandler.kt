package com.heymoa.transcription.application

import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.SessionAudioBuffer
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue

@Component
class AudioIngestHandler(
    private val store: AudioObjectStore,
    private val repository: AudioObjectRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val properties: TranscriptionProperties,
    private val metrics: TranscriptionMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val pendingRows = ConcurrentLinkedQueue<RowDraft>()

    val enabled: Boolean get() = store.enabled

    fun newBuffer(): SessionAudioBuffer = SessionAudioBuffer(
        flushBytes = properties.audio.flushBytes.toBytes(),
        flushInterval = properties.audio.flushInterval,
    )

    /** 재시도는 SDK 가 합니다(기본 3회·백오프). */
    fun put(noteId: String, sessionId: String, epoch: Int, pending: SessionAudioBuffer.PendingObject): Boolean {
        val draft = RowDraft(
            sessionId = sessionId,
            epoch = epoch,
            key = "notes/$noteId/sessions/$sessionId/$epoch-${pending.firstChunkSeq}.pcm",
            checksum = sha256Hex(pending.audio),
            bytes = pending.audio.size.toLong(),
            firstChunkSeq = pending.firstChunkSeq,
            lastChunkSeq = pending.lastChunkSeq,
            captureStartSamples = pending.captureStartSamples,
        )
        val key = draft.key
        try {
            if (store.put(key, pending.audio, draft.checksum, draft.toMetadata()) ==
                AudioObjectStore.PutOutcome.CONFLICT
            ) {
                log.error("오디오 오브젝트 충돌: sessionId={}, key={}", sessionId, key)
                metrics.audioObjectFailed()
                return false
            }
        } catch (exception: Exception) {
            log.warn(
                "오디오 오브젝트 적재 실패: sessionId={}, epoch={}, firstChunkSeq={}, bytes={}, exception={}",
                sessionId,
                epoch,
                pending.firstChunkSeq,
                pending.audio.size,
                exception.javaClass.simpleName,
            )
            metrics.audioObjectFailed()
            return false
        }
        metrics.audioObjectStored(pending.audio.size)
        log.debug(
            "오디오 오브젝트 적재 완료: sessionId={}, epoch={}, bytes={}, fromSeq={}, toSeq={}",
            sessionId,
            epoch,
            pending.audio.size,
            pending.firstChunkSeq,
            pending.lastChunkSeq,
        )
        pendingRows.add(draft)
        return true
    }

    fun reconcileSession(sessionId: String) {
        if (!enabled) return
        runReconcile(sessionId) {
            val noteId = sessionRepository.findNoteIdById(sessionId) ?: return@runReconcile
            reconcile(
                "notes/$noteId/sessions/$sessionId/",
                repository.findAllBySessionId(sessionId).mapTo(HashSet()) { it.s3Key },
            )
        }
    }

    fun captureOriginSamples(sessionId: String): Long? = repository.captureOriginSamples(sessionId)

    fun reconcileNote(noteId: String) {
        if (!enabled) return
        runReconcile(noteId) {
            reconcile(
                "notes/$noteId/sessions/",
                repository.findAllByNoteIdOrderByCapture(noteId).mapTo(HashSet()) { it.s3Key },
            )
        }
    }

    private fun runReconcile(target: String, action: () -> Unit) {
        try {
            action()
        } catch (exception: Exception) {
            log.warn("S3 오디오 행 대조 실패: target={}, exception={}", target, exception.javaClass.simpleName)
        }
    }

    private fun reconcile(prefix: String, known: Set<String>) {
        val saved = ArrayList<RowDraft>()
        var noMetadataCount = 0
        for (listed in store.list(prefix)) {
            if (listed.key in known || !listed.key.endsWith(PCM_SUFFIX)) continue
            val draft = RowDraft.of(listed, store.metadata(listed.key))
            if (draft == null) {
                noMetadataCount++
                continue
            }
            if (save(draft)) saved += draft
        }
        if (saved.isNotEmpty() || noMetadataCount > 0) {
            log.warn(
                "S3 오디오 오브젝트 행 복구 완료: prefix={}, restoredCount={}, noMetadataCount={}",
                prefix,
                saved.size,
                noMetadataCount,
            )
        }
        resealClosed(saved)
    }

    private var lastRowFailureAt: Long? = null

    fun retryPendingRows() {
        val calledAt = System.nanoTime()
        val saved = ArrayList<RowDraft>()
        synchronized(pendingRows) {
            if (lastRowFailureAt?.let { it - calledAt > 0 } == true) return
            for (i in 0 until pendingRows.size) {
                val draft = pendingRows.peek() ?: break
                if (!save(draft)) {
                    lastRowFailureAt = System.nanoTime()
                    break
                }
                pendingRows.remove(draft)
                saved += draft
            }
        }
        resealClosed(saved)
    }

    private val failedReseals = HashMap<String, FailedReseal>()

    private data class FailedReseal(val range: IntRange, val attempts: Int)

    private fun resealClosed(saved: List<RowDraft>) {
        val targets = saved.groupBy { it.sessionId }
            .mapValuesTo(HashMap()) { (_, drafts) ->
                drafts.minOf { it.firstChunkSeq }..drafts.maxOf { it.lastChunkSeq }
            }
        val attempts = HashMap<String, Int>()
        synchronized(failedReseals) {
            failedReseals.forEach { (sessionId, failed) ->
                targets.merge(sessionId, failed.range, ::span)
                attempts[sessionId] = failed.attempts
            }
            failedReseals.clear()
        }
        targets.forEach { (sessionId, range) ->
            try {
                lifecycleHandler.resealClosed(sessionId, range.first, range.last)
            } catch (exception: Exception) {
                val attempt = (attempts[sessionId] ?: 0) + 1
                val retry = attempt < MAX_RESEAL_ATTEMPTS
                if (retry) synchronized(failedReseals) { failedReseals[sessionId] = FailedReseal(range, attempt) }
                log.warn(
                    "닫힌 세션의 재봉인 실패: sessionId={}, fromSeq={}, toSeq={}, attempt={}, retry={}, exception={}",
                    sessionId,
                    range.first,
                    range.last,
                    attempt,
                    retry,
                    exception.javaClass.simpleName,
                )
            }
        }
    }

    private fun span(a: IntRange, b: IntRange): IntRange = minOf(a.first, b.first)..maxOf(a.last, b.last)

    private fun save(draft: RowDraft): Boolean = try {
        repository.save(draft.toEntity())
        true
    } catch (exception: DataIntegrityViolationException) {
        try {
            if (sessionRepository.findNoteIdById(draft.sessionId) == null) {
                store.delete(listOf(draft.key))
                log.info("삭제된 세션의 오디오 정리 완료: sessionId={}, key={}", draft.sessionId, draft.key)
            } else {
                log.info("오디오 오브젝트 행 저장 무시: sessionId={}, key={}, reason=already_exists", draft.sessionId, draft.key)
            }
            true
        } catch (failure: Exception) {
            log.warn("오디오 오브젝트 재확인 실패: sessionId={}, exception={}", draft.sessionId, failure.javaClass.simpleName)
            false
        }
    } catch (exception: Exception) {
        log.warn(
            "오디오 오브젝트 행 저장 실패: sessionId={}, key={}, exception={}",
            draft.sessionId,
            draft.key,
            exception.javaClass.simpleName,
        )
        false
    }

    private companion object {
        const val PCM_SUFFIX = ".pcm"

        const val MAX_RESEAL_ATTEMPTS = 5
    }

    private fun sha256Hex(audio: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) }

    /** 실패한 엔티티를 다시 쓰지 않습니다 — 저장이 한 번 id 를 매기면 두 번째 save 가 merge 로 바뀝니다. */
    private data class RowDraft(
        val sessionId: String,
        val epoch: Int,
        val key: String,
        val checksum: String,
        val bytes: Long,
        val firstChunkSeq: Int,
        val lastChunkSeq: Int,
        val captureStartSamples: Long,
    ) {
        fun toEntity(): AudioObject = AudioObject.create(
            transcriptionSessionId = sessionId,
            objectSeq = firstChunkSeq,
            s3Key = key,
            bytes = bytes,
            checksum = checksum,
            firstChunkSeq = firstChunkSeq,
            lastChunkSeq = lastChunkSeq,
            captureStartSamples = captureStartSamples,
            epoch = epoch,
        )

        /** S3 사용자 메타데이터 키라 소문자·하이픈입니다. */
        fun toMetadata(): Map<String, String> = mapOf(
            SESSION_ID to sessionId,
            EPOCH to epoch.toString(),
            FIRST_CHUNK_SEQ to firstChunkSeq.toString(),
            LAST_CHUNK_SEQ to lastChunkSeq.toString(),
            CAPTURE_START_SAMPLES to captureStartSamples.toString(),
            BYTES to bytes.toString(),
        )

        companion object {
            fun of(listed: AudioObjectStore.Listed, metadata: Map<String, String>?): RowDraft? {
                metadata ?: return null
                val bytes = metadata[BYTES]?.toLongOrNull() ?: return null
                if (bytes != listed.bytes) return null
                return RowDraft(
                    sessionId = metadata[SESSION_ID] ?: return null,
                    epoch = metadata[EPOCH]?.toIntOrNull() ?: return null,
                    key = listed.key,
                    checksum = metadata[AudioObjectStore.CHECKSUM_METADATA_KEY] ?: return null,
                    bytes = bytes,
                    firstChunkSeq = metadata[FIRST_CHUNK_SEQ]?.toIntOrNull() ?: return null,
                    lastChunkSeq = metadata[LAST_CHUNK_SEQ]?.toIntOrNull() ?: return null,
                    captureStartSamples = metadata[CAPTURE_START_SAMPLES]?.toLongOrNull() ?: return null,
                )
            }

            const val SESSION_ID = "session-id"
            const val EPOCH = "epoch"
            const val FIRST_CHUNK_SEQ = "first-chunk-seq"
            const val LAST_CHUNK_SEQ = "last-chunk-seq"
            const val CAPTURE_START_SAMPLES = "capture-start-samples"
            const val BYTES = "bytes"
        }
    }
}
