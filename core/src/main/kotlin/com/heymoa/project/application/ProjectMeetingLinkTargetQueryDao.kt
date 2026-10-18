package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.shared.domain.KnowledgeReference

/** 관계가 선택한 프로젝트 승격 항목의 정확한 판을 묶음 조회합니다. */
interface ProjectMeetingLinkTargetQueryDao {
    fun find(projectId: String, references: Collection<KnowledgeReference>): List<ProjectKnowledgeItem>
}
