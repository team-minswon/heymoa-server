package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.AssigneeEmbeddable
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant
import java.time.LocalDate

/**
 * 프로젝트 지식 조회가 표에서 그대로 뽑는 한 줄들.
 *
 * **근거와 끝점 판·현재성은 여기 없다.** 근거는 인용·조인 표에 있어 행 하나로 안 나오고, 관계 끝점의 판과 종료는 노드·할 일
 * 표에 있다. 조회가 따로 읽어 붙이므로 밖에 나가는 `ProjectKnowledge*` 와 모양이 다르고 이름도 다르다.
 *
 * **`@QueryProjection` 을 쓰는 이유**는 raw `Tuple` 이면 select 목록과 꺼내는 자리가 따로 바뀔 수
 * 있어서다 — 필드를 빼먹어도 컴파일이 되고 런타임에야 터진다.
 */
data class KnowledgeNodeRow @QueryProjection constructor(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val endedAt: Instant?,
)

data class ProjectTaskRow @QueryProjection constructor(
    val id: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: AssigneeEmbeddable?,
    val due: LocalDate?,
)

data class KnowledgeRelationRow @QueryProjection constructor(
    val id: String,
    val sourceKind: KnowledgeEndpointKind,
    val sourceId: String,
    val targetKind: KnowledgeEndpointKind,
    val targetId: String,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String?,
    val conditions: String?,
    val endedAt: Instant?,
)

data class KnowledgeEvidenceRow @QueryProjection constructor(
    val segmentId: String,
    val noteId: String,
    val text: String,
    val startedAtMs: Long,
)
