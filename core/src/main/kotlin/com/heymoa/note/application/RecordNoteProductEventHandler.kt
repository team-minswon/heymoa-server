package com.heymoa.note.application

import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.ProjectReader
import org.springframework.stereotype.Component

/**
 * 회의 하나에 걸린 제품 사건(분석·화자 분리·녹음 끊김)을 남긴다. 워크스페이스는 회의 → 프로젝트로 찾는다 —
 * 분석 요청·화자 분리 잡·녹음 세션은 워크스페이스를 들고 있지 않다.
 *
 * 사람을 주지 않으면 회의를 시작한 사람으로 센다. 그것도 없으면(옛 회의) 묶을 사람이 없어 보내지 않는다.
 */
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
