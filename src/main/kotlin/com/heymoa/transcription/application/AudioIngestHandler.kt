package com.heymoa.transcription.application

import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.security.MessageDigest

/**
 * 버퍼가 낸 오브젝트를 S3 에 올리고 행으로 남긴다 (APP-416).
 *
 * **세션 상태를 안 들고 있다.** 버퍼와 순번은 스트림 컨텍스트가 들고, 여기는 「이 바이트를
 * 이 자리에 남겨라」만 한다. 맵을 하나 더 두면 그 맵의 수명이 세션 수명과 어긋나는 순간이 생긴다.
 */
@Component
class AudioIngestHandler(
    private val store: AudioObjectStore,
    private val repository: AudioObjectRepository,
    private val properties: TranscriptionProperties,
    private val metrics: TranscriptionMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    val enabled: Boolean get() = store.enabled

    fun newBuffer(): SessionAudioBuffer = SessionAudioBuffer(
        limitBytes = properties.audio.bufferLimit.toBytes(),
        flushInterval = properties.audio.flushInterval,
        // ms 임계를 샘플로 옮긴다. 1 샘플 차이로 자르면 오브젝트가 파편화된다
        captureJumpThresholdSamples =
        properties.audio.captureJumpThreshold.toMillis() * CaptureContract.SAMPLE_RATE / 1_000L,
    )

    fun nextObjectSeq(sessionId: String): Int = repository.nextObjectSeq(sessionId)

    /**
     * 올리고 남긴다. 실패하면 **`null` 을 돌려주고 삼킨다** — 소리를 잃는 것은 열화지만 전사가
     * 멈추는 것은 장애다. 잃은 자리는 `chunk_seq` 구멍으로 남아 `UPLOAD` 공백이 된다.
     *
     * 재시도는 SDK 가 한다(기본 3회·백오프). 여기서 큐를 따로 들지 않는 이유가 그것이다 —
     * 순간적인 오류는 SDK 가 먹고, 지속되는 장애는 어차피 큐를 채우다 터진다.
     */
    fun ingest(
        noteId: String,
        sessionId: String,
        objectSeq: Int,
        pending: SessionAudioBuffer.PendingObject,
    ): AudioObject? {
        val key = objectKey(noteId, sessionId, objectSeq)
        val checksum = sha256Hex(pending.audio)
        return try {
            when (store.put(key, pending.audio, checksum)) {
                AudioObjectStore.PutOutcome.STORED, AudioObjectStore.PutOutcome.ALREADY_STORED -> Unit

                AudioObjectStore.PutOutcome.CONFLICT -> {
                    // 세션당 이 키를 쓰는 사람은 하나뿐이어야 한다. 여기 오면 그 전제가 깨진 것이다.
                    log.error(
                        "오디오 오브젝트 충돌 — 같은 키에 다른 내용이 있습니다: sessionId={}, key={}",
                        sessionId,
                        key,
                    )
                    metrics.audioObjectFailed()
                    return null
                }
            }
            val saved = repository.save(
                AudioObject.create(
                    transcriptionSessionId = sessionId,
                    objectSeq = objectSeq,
                    s3Key = key,
                    bytes = pending.audio.size.toLong(),
                    checksum = checksum,
                    firstChunkSeq = pending.firstChunkSeq,
                    lastChunkSeq = pending.lastChunkSeq,
                    captureStartSamples = pending.captureStartSamples,
                ),
            )
            metrics.audioObjectStored(pending.audio.size)
            log.debug(
                "오디오 오브젝트 적재: sessionId={}, objectSeq={}, bytes={}, chunkSeq={}..{}",
                sessionId,
                objectSeq,
                pending.audio.size,
                pending.firstChunkSeq,
                pending.lastChunkSeq,
            )
            saved
        } catch (exception: Exception) {
            log.error(
                "오디오 오브젝트 적재 실패: sessionId={}, objectSeq={}, bytes={}",
                sessionId,
                objectSeq,
                pending.audio.size,
                exception,
            )
            metrics.audioObjectFailed()
            null
        }
    }

    /**
     * `notes/{noteId}/` **하나가 삭제 뿌리다.** 노트를 지울 때 그 접두어만 쓸면 되고 나중에
     * 무엇을 더 넣어도 삭제가 따라온다.
     *
     * 순번은 zero-padding 이다 — **S3 나열은 문자열 순서라** `10` 이 `9` 보다 앞에 온다.
     * 6자리면 100만 개 = 8,300시간이라 한 세션이 절대 못 넘는다.
     */
    private fun objectKey(noteId: String, sessionId: String, objectSeq: Int): String =
        "notes/$noteId/sessions/$sessionId/${objectSeq.toString().padStart(OBJECT_SEQ_PAD, '0')}.pcm"

    private fun sha256Hex(audio: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) }

    companion object {
        private const val OBJECT_SEQ_PAD = 6
    }
}
