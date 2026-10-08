package com.heymoa.project.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.project.domain.Project
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 프로젝트의 JPA 매핑이다. 규칙은 도메인 모델 [Project] 가 갖고, 여기는 열과 id 부여만 안다. */
@Entity
@Table(name = "projects")
class ProjectEntity private constructor(@Column(length = 13, nullable = false) val workspaceId: String) :
    AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = Project.MAX_NAME_LENGTH, nullable = false)
    var name: String = ""
        protected set

    @Column(length = Project.MAX_DESCRIPTION_LENGTH)
    var description: String? = null
        protected set

    @Column(nullable = false)
    var descriptionRevision: Long = 0
        protected set

    @Column(nullable = false)
    var approvalVersion: Long = 0
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
    fun reflect(project: Project) {
        name = project.name
        description = project.description
        descriptionRevision = project.descriptionRevision
        approvalVersion = project.approvalVersion
    }

    fun toDomain(): Project = Project.restore(
        id = requireNotNull(id) { "저장되지 않은 프로젝트 엔티티는 도메인 모델로 옮길 수 없습니다" },
        workspaceId = workspaceId,
        name = name,
        description = description,
        descriptionRevision = descriptionRevision,
        approvalVersion = approvalVersion,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(project: Project): ProjectEntity = ProjectEntity(project.workspaceId).also { it.reflect(project) }
    }
}
