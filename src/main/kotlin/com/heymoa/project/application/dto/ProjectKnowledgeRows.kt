package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import com.querydsl.core.annotations.QueryProjection

/**
 * 승인 지식 조회가 표에서 그대로 뽑는 한 줄들.
 *
 * **근거 ID 는 여기 없다.** 항목·관계의 근거는 조인 표에 있어 행 하나로 안 나오고, 조회가 ID 묶음을
 * 따로 읽어 붙인다. 그래서 밖에 나가는 `ProjectKnowledge*` 와 모양이 다르고 이름도 다르다.
 *
 * **`@QueryProjection` 을 쓰는 이유**는 raw `Tuple` 이면 select 목록과 꺼내는 자리가 따로 바뀔 수
 * 있어서다 — 필드를 빼먹어도 컴파일이 되고 런타임에야 터진다.
 */
data class ApprovedKnowledgeItemRow @QueryProjection constructor(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assigneeText: String?,
    val dueText: String?,
)

data class ApprovedKnowledgeRelationRow @QueryProjection constructor(
    val id: String,
    val sourceItemId: String,
    val sourceRevision: Long,
    val targetItemId: String,
    val targetRevision: Long,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String,
    val conditions: String?,
    val current: Boolean,
)

/** 원본 제안 참조는 둘 다 있거나 둘 다 없다. 표에서는 열 둘이라 여기서 합친다. */
data class ApprovedKnowledgeEvidenceRow @QueryProjection constructor(
    val id: String,
    val noteId: String,
    val segmentId: String,
    val text: String,
    val proposalId: String?,
    val proposalRevision: Long?,
)
