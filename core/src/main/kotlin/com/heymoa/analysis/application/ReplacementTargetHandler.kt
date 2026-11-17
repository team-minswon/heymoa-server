package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.application.NoteRepository
import org.springframework.stereotype.Component

@Component
class ReplacementTargetHandler(private val notes: NoteRepository, private val knowledge: ProjectKnowledgeReader) {
    fun targets(noteId: String, suggestions: Collection<MeetingReviewSuggestions>): Map<String, KnowledgeNodeOrigin> {
        val ids = suggestions.flatMap { suggested -> suggested.replacements.map { it.target.itemId } }.toSet()
        if (ids.isEmpty()) return emptyMap()
        val projectId = checkNotNull(notes.findById(noteId)) { "검토 조회 중 노트가 없습니다: noteId=$noteId" }.projectId
        val found = knowledge.nodeOrigins(projectId, ids).associateBy { it.itemId }
        check(found.keys == ids) { "대체 제안의 대상 노드가 이 프로젝트에 없습니다: noteId=$noteId, missing=${ids - found.keys}" }
        return found
    }

    fun taskOrigins(
        noteId: String,
        suggestions: Collection<MeetingReviewSuggestions>,
    ): Map<String, ReviewOriginalProposalRef> {
        val ids = suggestions.flatMap { suggested -> suggested.taskChanges.map { it.target.itemId } }.toSet()
        if (ids.isEmpty()) return emptyMap()
        val projectId = checkNotNull(notes.findById(noteId)) { "검토 조회 중 노트가 없습니다: noteId=$noteId" }.projectId
        return knowledge.taskOrigins(projectId, ids)
    }
}
