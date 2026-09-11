package com.heymoa.project.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import io.hypersistence.tsid.TSID
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "projects")
class Project private constructor(
    @Column(length = 13, nullable = false)
    val workspaceId: String,
    name: String,
    description: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_NAME_LENGTH, nullable = false)
    var name: String = normalizeName(name)
        protected set

    @Column(length = MAX_DESCRIPTION_LENGTH)
    var description: String? = normalizeDescription(description)
        protected set

    @Column(nullable = false)
    var descriptionRevision: Long = 0
        protected set

    @Column(nullable = false)
    var approvalVersion: Long = 0
        protected set

    init {
        require(TSID.isValid(workspaceId)) { "워크스페이스 ID는 13자리여야 합니다." }
    }

    fun update(name: String, description: String?) {
        val nextName = normalizeName(name)
        val nextDescription = normalizeDescription(description)
        if (this.description != nextDescription) descriptionRevision++
        this.name = nextName
        this.description = nextDescription
    }

    fun advanceApproval(expected: Long) {
        if (approvalVersion != expected) {
            throw ProjectKnowledgeConflictException()
        }
        approvalVersion++
    }

    /** 사람의 할 일 변경. 대상 할 일의 판 CAS 가 경합을 막으므로 프로젝트 판은 기대값 없이 올립니다. */
    fun advanceApproval() {
        approvalVersion++
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000

        fun create(workspaceId: String, name: String, description: String? = null): Project =
            Project(workspaceId, name, description)

        private fun normalizeName(value: String): String = singleLine(value).also {
            require(it.isNotEmpty() && it.length <= MAX_NAME_LENGTH) {
                "프로젝트 이름은 1~100자여야 합니다."
            }
        }

        private fun normalizeDescription(value: String?): String? = value
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.also {
                require(it.length <= MAX_DESCRIPTION_LENGTH) {
                    "프로젝트 설명은 1,000자 이하여야 합니다."
                }
            }
    }
}
