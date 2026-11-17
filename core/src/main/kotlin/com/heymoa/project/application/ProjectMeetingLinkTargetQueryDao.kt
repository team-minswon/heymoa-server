package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.shared.domain.KnowledgeReference

interface ProjectMeetingLinkTargetQueryDao {
    fun find(projectId: String, references: Collection<KnowledgeReference>): List<ProjectKnowledgeItem>
}
