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

/**
 * 버퍼가 낸 오브젝트를 S3 에 올리고 행으로 남긴다.
 *
 * ACK 의 근거는 S3 뿐이다. 행은 뒤에서 남긴다 — DB 가 90초 페일오버하는 동안에도 소리는 올라가고
 * ACK 가 나가야 브라우저가 버퍼를 비운다. 못 남긴 행은 줄에 두고 [retryPendingRows] 가 다시 남긴다.
 * 줄은 메모리라 프로세스와 같이 죽는다. 그래서 행이 될 값을 오브젝트 메타데이터에 같이 싣고, [reconcileSession]·
 * [reconcileNote] 가 S3 목록에서 되살린다.
 *
 * 주인 확인을 안 한다. 키에 에포크가 들어가 있어 밀려난 부착의 쓰기가 새 부착의 것과 안 겹치고,
 * 조립은 겹친 조각만 큰 에포크에서 쓴다([AudioObject.retain]).
 *
 * 행이 생기는 길은 여기 둘뿐이다([retryPendingRows]·S3 대조). 그래서 세션이 봉인된 뒤 들어온 행을 봉인에 더하는
 * 일([TranscriptionSessionLifecycleHandler.resealClosed])도 여기서 부른다 — 행을 남기는 쪽이 봉인을 부르는지에 기대면
 * 봉인을 안 부르는 길(detach·드레인)에서 빠진다.
 */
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

    /** S3 에는 있는데 아직 행이 없는 오브젝트. 프로세스가 죽으면 사라진다 — [reconcileSession] 이 S3 에서 되살린다. */
    private val pendingRows = ConcurrentLinkedQueue<RowDraft>()

    val enabled: Boolean get() = store.enabled

    fun newBuffer(): SessionAudioBuffer = SessionAudioBuffer(
        flushBytes = properties.audio.flushBytes.toBytes(),
        flushInterval = properties.audio.flushInterval,
    )

    /**
     * S3 에 올린다. 올라갔으면 true — 그 조각까지 ACK 해도 된다. 행은 줄에만 넣는다 — [retryPendingRows] 가 남긴다.
     *
     * 재시도는 SDK 가 한다(기본 3회·백오프). false 면 부르는 쪽이 그 오브젝트를 들고 다시 부른다.
     */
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
                // 키에 에포크와 첫 조각 번호가 들어간다. 같은 부착이 같은 번호로 다른 바이트를 썼다는 뜻이다.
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

    /**
     * S3 에는 있는데 행이 없는 오브젝트를 행으로 남긴다. ACK 는 S3 만 보고 나가므로 행을 남기기 전에 프로세스가
     * 죽으면 그 소리는 합본에서 빠진다 — 좌표를 오브젝트 메타데이터에 같이 실어 두는 이유다.
     * 부착·봉인·조립 전에 부른다. 트랜잭션 밖에서 부른다(S3 호출이다). 실패는 삼킨다 — 부르는 쪽은 행만으로 간다.
     */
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

    /** 이 세션의 첫 조각의 캡처 위치(행 기준). 행이 없으면 null. */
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
            // 실패해도 행만으로 계속한다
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
        // 오브젝트마다 남기면 장애 뒤 한 번에 수백 줄이다. 개수만 한 줄로 남긴다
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

    /** 줄을 비우다 DB 에 못 닿은 마지막 시각(nanoTime). [pendingRows] 잠금 안에서만 읽고 쓴다. */
    private var lastRowFailureAt: Long? = null

    /**
     * 줄에 든 행을 남긴다. 하나라도 DB 에 못 닿으면 거기서 멈춘다 — 장애 중에 줄 길이만큼 기다리지 않는다.
     *
     * 한 번에 한 스레드만 비운다(드레인은 세션마다 스레드로 부른다). 건너뛰지 않고 기다린다 — 부르는 쪽은 돌아온 뒤
     * 행이 남아 있다고 믿고 넘긴다. 기다리는 사이 앞선 스레드가 DB 에 못 닿았으면 제가 실패한 것으로 치고 돌아간다.
     */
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

    /**
     * 재봉인이 실패한 세션 → 그 구간. 행은 이미 남아 줄 비우기·대조가 그 세션을 다시 내지 않으므로 다음 [resealClosed] 호출 때 함께
     * 다시 시도한다. 성공하거나 세션이 없어 건너뛰면(재봉인이 조용히 돌아오면) 빠진다. 같은 세션이 [MAX_RESEAL_ATTEMPTS] 번 연달아
     * 실패하면 그만둔다 — 원인이 남아 있는 실패를 호출마다 다시 잠그고 WARN 을 쌓지 않는다. 이 맵 잠금 안에서만 읽고 쓴다.
     */
    // shortcut: 메모리라 재기동하면 실패한 재봉인을 잃는다(봉인 길이·사용량이 덜 센 채 남는다), 재기동 뒤 누락이 관측되면 DB 표시로 옮긴다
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
                // 행은 남았다. 봉인 길이만 낡는다 — 소리 유실이 아니라 WARN 이다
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
                // 삭제 정리 뒤 올라온 파일도 회수합니다. 조회나 회수가 실패하면 다음 flush에서 다시 시도합니다.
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

        /** 한 세션의 재봉인을 연달아 몇 번까지 시도하나(첫 시도 포함). 일시적인 잠금 대기는 한두 번에 풀린다. */
        const val MAX_RESEAL_ATTEMPTS = 5
    }

    private fun sha256Hex(audio: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) }

    /** 실패한 엔티티를 다시 쓰지 않는다 — 저장이 한 번 id 를 매기면 두 번째 save 가 merge 로 바뀐다. */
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

        /** 행이 되는 값 전부. S3 키 이름에 붙는 사용자 메타데이터라 소문자·하이픈이다. */
        fun toMetadata(): Map<String, String> = mapOf(
            SESSION_ID to sessionId,
            EPOCH to epoch.toString(),
            FIRST_CHUNK_SEQ to firstChunkSeq.toString(),
            LAST_CHUNK_SEQ to lastChunkSeq.toString(),
            CAPTURE_START_SAMPLES to captureStartSamples.toString(),
            BYTES to bytes.toString(),
        )

        companion object {
            /** 메타데이터가 없거나 크기가 목록과 다르면 null. */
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
