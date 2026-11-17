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
        fun recordingPrefixes(noteId: String) = listOf("notes/$noteId/sessions/", "notes/$noteId/merged/")
    }
}
