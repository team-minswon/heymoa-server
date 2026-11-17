package com.heymoa.analysis.application

import com.heymoa.shared.domain.KnowledgeTaskStatus

interface MeetingTaskStatusQueryDao {
    fun findByNoteIds(noteIds: Collection<String>): Map<String, KnowledgeTaskStatus>
}
