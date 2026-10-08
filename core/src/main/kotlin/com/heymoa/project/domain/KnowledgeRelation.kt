package com.heymoa.project.domain

import java.time.Instant

/**
 * 확정이 분석 결과에서 저장한 관계. 내용은 바뀌지 않고, 닫히지 않았고 두 끝점이 현재면 현재다 — 현재성은 조회가 계산한다.
 * 닫히는 것은 회의 원장에서 온 관계가 확정 뒤 원장에서 닫혔을 때뿐이다.
 *
 * JPA 를 모르는 도메인 모델이다. 매핑은 영속 모듈의 `KnowledgeRelationEntity` 가 하고, [id] 는 저장 전에는 null 이다.
 * [end] 한 서비스가 `save` 를 명시한다.
 */
class KnowledgeRelation private constructor(
    val id: String?,
    val projectId: String,
    val approvalId: String,
    val source: KnowledgeEndpoint,
    val target: KnowledgeEndpoint,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String?,
    val conditions: String?,
    evidenceSegmentIds: List<String>,
    endedAt: Instant?,
) {
    /** 근거 발화 ID. 오름차순이다. */
    val evidenceIds: List<String> = evidenceSegmentIds.sorted()

    /** 회의 원장에서 닫힌 시각. 비어 있으면 끝점만으로 현재성을 정한다. */
    var endedAt: Instant? = endedAt
        private set

    /** 이미 닫혔으면 처음 닫힌 시각을 둔다. */
    fun end(at: Instant) {
        if (endedAt == null) endedAt = at
    }

    init {
        require(kind.isNotBlank() && label.isNotBlank()) { "관계 종류·이름은 비울 수 없습니다." }
        // 회의 원장에서 온 관계는 이유가 없다(null). 있으면 공백이 아니다
        require(reason?.isBlank() != true) { "관계 이유는 공백일 수 없습니다." }
        require(definitionVersion > 0) { "정의 버전은 1 이상입니다." }
        require(conditions?.isBlank() != true) { "조건은 공백일 수 없습니다." }
        require(evidenceSegmentIds.distinct().size == evidenceSegmentIds.size) { "근거 발화가 중복됩니다." }
        require(source != target) { "관계의 두 끝점이 같습니다." }
    }

    companion object {
        fun create(
            projectId: String,
            approvalId: String,
            source: KnowledgeEndpoint,
            target: KnowledgeEndpoint,
            kind: String,
            label: String,
            definitionVersion: Long,
            reason: String?,
            conditions: String? = null,
            evidenceSegmentIds: List<String> = emptyList(),
        ) = KnowledgeRelation(
            null, projectId, approvalId, source, target, kind, label, definitionVersion, reason, conditions,
            evidenceSegmentIds.toList(), null,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            projectId: String,
            approvalId: String,
            source: KnowledgeEndpoint,
            target: KnowledgeEndpoint,
            kind: String,
            label: String,
            definitionVersion: Long,
            reason: String?,
            conditions: String?,
            evidenceSegmentIds: List<String>,
            endedAt: Instant?,
        ) = KnowledgeRelation(
            id, projectId, approvalId, source, target, kind, label, definitionVersion, reason, conditions,
            evidenceSegmentIds, endedAt,
        )
    }
}
