package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeRelationInvalidException
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(name = "approved_knowledge_relations")
class ApprovedKnowledgeRelation private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb", nullable = false) val source: KnowledgeReference,
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb", nullable = false) val target: KnowledgeReference,
    @Column(columnDefinition = "TEXT", nullable = false) val kind: String,
    @Column(columnDefinition = "TEXT", nullable = false) val label: String,
    @Column(nullable = false) val definitionVersion: Long,
    @Column(columnDefinition = "TEXT", nullable = false) val reason: String,
    @Column(columnDefinition = "TEXT") val conditions: String?,
    current: Boolean,
    @JdbcTypeCode(SqlTypes.ARRAY) @Column(columnDefinition = "text[]", nullable = false) val evidenceIds: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var current: Boolean = current
        protected set

    fun retire() {
        current = false
    }

    init {
        if (kind.isBlank() || label.isBlank() || reason.isBlank() || definitionVersion <= 0 ||
            conditions?.isBlank() == true || evidenceIds.distinct().size != evidenceIds.size
        ) {
            throw ProjectKnowledgeRelationInvalidException()
        }
    }

    companion object {
        fun create(
            projectId: String,
            source: KnowledgeReference,
            target: KnowledgeReference,
            kind: String,
            label: String,
            definitionVersion: Long,
            reason: String,
            conditions: String? = null,
            current: Boolean = true,
            evidenceIds: List<String> = emptyList(),
        ) = ApprovedKnowledgeRelation(
            projectId, source, target, kind, label, definitionVersion, reason, conditions,
            current, evidenceIds.toList(),
        )
    }
}
