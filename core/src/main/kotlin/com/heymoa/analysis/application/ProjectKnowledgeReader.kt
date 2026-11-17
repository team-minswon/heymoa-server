package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef

interface ProjectKnowledgeReader {
    fun hasNode(projectId: String, itemId: String): Boolean

    fun hasTask(projectId: String, taskId: String): Boolean

    /** 준 ID 중 이 프로젝트 노드의 내용과 출처. 할 일은 담지 않습니다. */
    fun nodeOrigins(projectId: String, itemIds: Collection<String>): List<KnowledgeNodeOrigin>

    /** 준 할 일 중 검토 항목에서 만들어진 것의 원래 명제. 없는 것은 빠집니다. */
    fun taskOrigins(projectId: String, taskIds: Collection<String>): Map<String, ReviewOriginalProposalRef>
}
