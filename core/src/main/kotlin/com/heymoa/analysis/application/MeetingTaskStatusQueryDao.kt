package com.heymoa.analysis.application

import com.heymoa.shared.domain.KnowledgeTaskStatus

/** 승인 검토 항목의 원본 명제에 실제로 연결된 업무 상태를 노트 묶음으로 읽습니다. */
interface MeetingTaskStatusQueryDao {
    fun findByNoteIds(noteIds: Collection<String>): Map<String, KnowledgeTaskStatus>
}
