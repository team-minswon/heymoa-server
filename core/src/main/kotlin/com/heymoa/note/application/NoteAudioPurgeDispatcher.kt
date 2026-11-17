package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AudioObjectStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Component
class NoteAudioPurgeDispatcher(private val store: AudioObjectStore, private val clock: Clock) : OutboxDispatcher {
    private val log = LoggerFactory.getLogger(javaClass)

    override val eventType = NoteOutboxEvent.NOTE_AUDIO_PURGE.name

    override fun dispatch(event: OutboxEvent) {
        val noteId = event.aggregateId
        if (!store.enabled) {
            log.info("노트 오디오 정리 건너뜀: noteId={}, reason=store_disabled", noteId)
            return
        }
        val keys = (store.list("notes/$noteId/") + store.list("share-mails/$noteId/")).map { it.key }
        keys.chunked(AudioObjectStore.MAX_DELETE_BATCH).forEach(store::delete)
        val deletedAt = Instant.parse(event.payload.getValue("deletedAt") as String)
        log.info(
            "노트 오디오 정리 완료: noteId={}, objectCount={}, lagMs={}",
            noteId,
            keys.size,
            Duration.between(deletedAt, clock.instant()).toMillis(),
        )
    }
}
