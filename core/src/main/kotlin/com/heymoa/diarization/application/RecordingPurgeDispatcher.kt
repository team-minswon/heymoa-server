package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationOutboxEvent
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AudioObjectStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 큐로 안 보내고 그 회의의 녹음을 S3 에서 직접 비운다 (APP-1374). 녹음 접두어 둘(`sessions/`·`merged/`)만 지운다 — 노트는 살아 있고,
 * 같은 `notes/{noteId}/` 아래에 나중에 무엇이 더 놓여도 이 삭제가 따라 지우지 않게 접두어를 넓히지 않는다.
 *
 * 두 번 돌아도 같다 — 빈 접두어면 성공이다. 실패는 던져서 발행기 재시도에 맡기고, 상한을 넘기면 `outbox.failed.rows`(eventType 태그)에
 * 남는다. S3 수명주기의 `notes/` 30일 만료가 마지막 그물이다.
 */
@Component
class RecordingPurgeDispatcher(private val store: AudioObjectStore, private val clock: Clock) : OutboxDispatcher {
    private val log = LoggerFactory.getLogger(javaClass)

    override val eventType = DiarizationOutboxEvent.NOTE_RECORDING_PURGE.name

    override fun dispatch(event: OutboxEvent) {
        val noteId = event.aggregateId
        val jobId = event.payload["jobId"]
        if (!store.enabled) {
            log.info("회의 녹음 정리 건너뜀: noteId={}, jobId={}, reason=store_disabled", noteId, jobId)
            return
        }
        val objects = recordingPrefixes(noteId).flatMap(store::list)
        objects.map { it.key }.chunked(AudioObjectStore.MAX_DELETE_BATCH).forEach(store::delete)
        log.info(
            "회의 녹음 정리 완료: noteId={}, jobId={}, cause={}, objectCount={}, bytes={}, lagMs={}",
            noteId,
            jobId,
            event.payload["cause"],
            objects.size,
            objects.sumOf { it.bytes },
            Duration.between(
                Instant.parse(event.payload.getValue("requestedAt") as String),
                clock.instant(),
            ).toMillis(),
        )
    }

    companion object {
        /** 녹음이 놓이는 자리. 쓰는 쪽은 `AudioIngestHandler`(조각)와 `AssembleDiarizationJobService`(합본)다. */
        fun recordingPrefixes(noteId: String) = listOf("notes/$noteId/sessions/", "notes/$noteId/merged/")
    }
}
