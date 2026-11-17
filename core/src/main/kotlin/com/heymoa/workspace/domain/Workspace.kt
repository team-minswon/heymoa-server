package com.heymoa.workspace.domain

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.singleLine
import java.time.Instant

class Workspace private constructor(
    val id: String?,
    name: String,
    description: String?,
    agentAccessAllowed: Boolean,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    status: WorkspaceStatus = WorkspaceStatus.ACTIVE,
    deletingSince: Instant? = null,
) {
    var status: WorkspaceStatus = status
        private set

    var deletingSince: Instant? = deletingSince
        private set

    val isDeleting: Boolean get() = status == WorkspaceStatus.DELETING

    fun beginDeletion(now: Instant) {
        check(status == WorkspaceStatus.ACTIVE) { "이미 삭제 중인 워크스페이스입니다: id=$id" }
        status = WorkspaceStatus.DELETING
        deletingSince = now
    }

    var name: String = name
        private set

    var description: String? = description
        private set

    var agentAccessAllowed: Boolean = agentAccessAllowed
        private set

    fun changeAgentAccess(allowed: Boolean) {
        agentAccessAllowed = allowed
    }

    fun update(name: String, description: String?) {
        this.name = normalizeName(name)
        this.description = normalizeDescription(description)
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000
        private const val DEFAULT_NAME_SUFFIX = "'s 워크스페이스"

        fun create(name: String, description: String? = null): Workspace = Workspace(
            id = null,
            name = normalizeName(name),
            description = normalizeDescription(description),
            agentAccessAllowed = true,
            createdAt = null,
            updatedAt = null,
        )

        fun createDefault(userName: String, language: Language? = null): Workspace =
            create(defaultName(userName, language))

        fun restore(
            id: String,
            name: String,
            description: String?,
            agentAccessAllowed: Boolean,
            createdAt: Instant,
            updatedAt: Instant,
            status: WorkspaceStatus = WorkspaceStatus.ACTIVE,
            deletingSince: Instant? = null,
        ) = Workspace(id, name, description, agentAccessAllowed, createdAt, updatedAt, status, deletingSince)

        private fun defaultName(userName: String, language: Language?): String {
            val suffix = if (language == Language.EN) "'s workspace" else DEFAULT_NAME_SUFFIX
            return userName.trim().take(MAX_NAME_LENGTH - suffix.length) + suffix
        }

        private fun normalizeName(value: String): String = singleLine(value).also {
            require(it.isNotEmpty() && it.length <= MAX_NAME_LENGTH) {
                "워크스페이스 이름은 1~100자여야 합니다."
            }
        }

        private fun normalizeDescription(value: String?): String? = value
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.also {
                require(it.length <= MAX_DESCRIPTION_LENGTH) {
                    "워크스페이스 설명은 1,000자 이하여야 합니다."
                }
            }
    }
}
