package com.heymoa.project.domain

import java.time.Instant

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
    val evidenceIds: List<String> = evidenceSegmentIds.sorted()

    var endedAt: Instant? = endedAt
        private set

    fun end(at: Instant) {
        if (endedAt == null) endedAt = at
    }

    init {
        require(kind.isNotBlank() && label.isNotBlank()) { "관계 종류·이름은 비울 수 없습니다." }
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
