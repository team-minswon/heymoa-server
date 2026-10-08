package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummarySection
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

/**
 * 요약 진술의 JPA 매핑이다. 한 번 넣으면 바뀌지 않는다. 도메인 쪽 값은 [ProjectSummaryContent.Statement] 가 이미 있어
 * 별도 도메인 모델을 두지 않는다. 소스는 cascade·고아 제거·`id` 순 정렬로 같이 저장한다.
 */
@Entity
@Table(name = "project_summary_statements")
class ProjectSummaryStatementEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val requestId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false)
    val section: ProjectSummarySection,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val title: String,
    @Column(columnDefinition = "TEXT", nullable = false, updatable = false) val explanation: String,
    sources: List<ProjectSummaryStatementSourceEntity>,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true)
    @JoinColumn(name = "statement_id", nullable = false, updatable = false)
    @OrderBy("id ASC")
    protected val sourceRows: MutableList<ProjectSummaryStatementSourceEntity> = sources.toMutableList()

    companion object {
        fun from(requestId: String, statement: ProjectSummaryContent.Statement) = ProjectSummaryStatementEntity(
            requestId,
            statement.section,
            statement.title,
            statement.explanation,
            statement.sources.map(ProjectSummaryStatementSourceEntity::from),
        )
    }
}
