package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

@Component
class NoteSharePdfPurgeDispatcher(private val store: NoteShareMailPdfStore) : OutboxDispatcher {
    override val eventType = NoteOutboxEvent.NOTE_SHARE_PDF_PURGE.name

    override fun dispatch(event: OutboxEvent) {
        store.delete(event.payload.getValue("objectKey") as String)
    }
}
