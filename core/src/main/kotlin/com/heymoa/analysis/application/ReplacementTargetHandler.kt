package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.application.NoteRepository
import org.springframework.stereotype.Component

/**
 * 대체 제안이 끝내자고 가리킨 노드의 내용과 출처를 읽습니다. 제안 계산([MeetingReviewSuggestionHandler])과 떼어 둬서 이 조회의
 * 실패가 선택 검증과 확정으로 번지지 않습니다.
 */
@Component
class ReplacementTargetHandler(private val notes: NoteRepository, private val knowledge: ProjectKnowledgeReader) {
    /**
     * 대상 노드 ID 로 찾은 내용과 출처입니다. 수신이 대상을 이 프로젝트의 노드로 확인했고, 확정된 회의는 지워지지 않으며 노트의 프로젝트는
     * 바뀌지 않으므로 하나라도 없으면 불변식 위반입니다.
     */
    fun targets(noteId: String, suggestions: Collection<MeetingReviewSuggestions>): Map<String, KnowledgeNodeOrigin> {
        val ids = suggestions.flatMap { suggested -> suggested.replacements.map { it.target.itemId } }.toSet()
        if (ids.isEmpty()) return emptyMap()
        val projectId = checkNotNull(notes.findById(noteId)) { "검토 조회 중 노트가 없습니다: noteId=$noteId" }.projectId
        val found = knowledge.nodeOrigins(projectId, ids).associateBy { it.itemId }
        check(found.keys == ids) { "대체 제안의 대상 노드가 이 프로젝트에 없습니다: noteId=$noteId, missing=${ids - found.keys}" }
        return found
    }

    /**
     * 할 일 변경 제안이 가리킨 할 일마다, 그 할 일을 만든 검토 항목의 원래 명제입니다. 웹이 회의 간 연결(명제 기준)과 같은 지난 항목을
     * 가리키는 카드를 맞춰 보는 데 씁니다. 사람이 더한 항목이나 공개 경로로 만든 할 일은 원래 명제가 없어 빠집니다.
     */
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
