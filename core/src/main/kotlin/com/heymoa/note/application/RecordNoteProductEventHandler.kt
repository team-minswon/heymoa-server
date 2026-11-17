package com.heymoa.note.application

import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.ProjectReader
import org.springframework.stereotype.Component

@Component
class RecordNoteProductEventHandler(
    private val notes: NoteRepository,
    private val projects: ProjectReader,
    private val events: ProductEvents,
) {
    operator fun invoke(
        name: ProductEventName,
        noteId: String,
        userId: String? = null,
        properties: Map<String, Any> = emptyMap(),
    ) {
        val note = notes.findById(noteId) ?: return
        val actor = userId ?: note.meetingStartedById ?: return
        events.record(ProductEvent(name, actor, projects.findById(note.projectId)?.workspaceId, properties))
    }
}
