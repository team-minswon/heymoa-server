package com.heymoa.project.domain

import com.heymoa.shared.domain.singleLine
import java.time.Instant

class Project private constructor(
    val id: String?,
    val workspaceId: String,
    name: String,
    description: String?,
    descriptionRevision: Long,
    approvalVersion: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    var name: String = name
        private set

    var description: String? = description
        private set

    var descriptionRevision: Long = descriptionRevision
        private set

    var approvalVersion: Long = approvalVersion
        private set

    fun update(name: String, description: String?): Boolean {
        val nextName = normalizeName(name)
        val nextDescription = normalizeDescription(description)
        val changed = this.description != nextDescription
        if (changed) descriptionRevision++
        this.name = nextName
        this.description = nextDescription
        return changed
    }

    fun advanceApproval() {
        approvalVersion++
    }

    companion object {
        const val MAX_NAME_LENGTH = 100

        const val DEFAULT_NAME = "일반"
        const val MAX_DESCRIPTION_LENGTH = 1_000

        fun create(workspaceId: String, name: String, description: String? = null): Project = Project(
            id = null,
            workspaceId = workspaceId,
            name = normalizeName(name),
            description = normalizeDescription(description),
            descriptionRevision = 0,
            approvalVersion = 0,
            createdAt = Instant.EPOCH,
            updatedAt = Instant.EPOCH,
        )

        fun restore(
            id: String,
            workspaceId: String,
            name: String,
            description: String?,
            descriptionRevision: Long,
            approvalVersion: Long,
            createdAt: Instant,
            updatedAt: Instant,
        ) = Project(id, workspaceId, name, description, descriptionRevision, approvalVersion, createdAt, updatedAt)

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
