package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderBy
import jakarta.persistence.Table

@Entity
@Table(name = "project_summary_statements")
class ProjectSummaryStatement private constructor(
    @Column(length = 13, nullable = false, updatable = false) val requestId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false)
    val section: ProjectSummarySection,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val title: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val explanation: String,
    sources: List<ProjectSummaryStatementSource>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true)
    @JoinColumn(name = "statement_id", nullable = false, updatable = false)
    @OrderBy("id ASC")
    protected val sourceRows: MutableList<ProjectSummaryStatementSource> = sources.toMutableList()

    val sources: List<ProjectSummaryStatementSource>
        get() = sourceRows.toList()

    fun toValue() = ProjectSummaryContent.Statement(section, title, explanation, sources.map { it.toValue() })

    companion object {
        fun of(requestId: String, statement: ProjectSummaryContent.Statement) = ProjectSummaryStatement(
            requestId,
            statement.section,
            statement.title,
            statement.explanation,
            statement.sources.map { ProjectSummaryStatementSource.of(it) },
        )
    }
}
