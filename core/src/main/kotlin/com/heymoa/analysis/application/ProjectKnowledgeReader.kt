package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef

/**
 * 분석이 프로젝트 지식을 읽는 포트입니다. 분석이 소유하고 구현은 프로젝트(`ProjectKnowledgeReaderImpl`)가 가집니다 —
 * 분석 application 이 프로젝트 저장소를 import 하지 않게 하려는 것이고, 호출자의 트랜잭션에 그대로 참여합니다.
 */
interface ProjectKnowledgeReader {
    /** 이 프로젝트에 편입된 지식 노드가 있는가. */
    fun hasNode(projectId: String, itemId: String): Boolean

    /** 이 프로젝트의 할 일이 있는가. */
    fun hasTask(projectId: String, taskId: String): Boolean

    /** 준 ID 중 이 프로젝트 노드의 내용과 출처. 할 일은 담지 않는다. */
    fun nodeOrigins(projectId: String, itemIds: Collection<String>): List<KnowledgeNodeOrigin>

    /** 준 할 일 중 검토 항목에서 만들어진 것의 원래 명제. 없는 것은 빠진다. */
    fun taskOrigins(projectId: String, taskIds: Collection<String>): Map<String, ReviewOriginalProposalRef>
}
