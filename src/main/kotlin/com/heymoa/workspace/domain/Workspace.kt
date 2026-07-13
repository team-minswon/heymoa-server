package com.heymoa.workspace.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "workspaces")
class Workspace private constructor(
    @Column(name = "name", length = MAX_NAME_LENGTH, nullable = false)
    private var persistedName: String,
    @Column(name = "description", length = MAX_DESCRIPTION_LENGTH)
    private var persistedDescription: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    val name: String
        get() = persistedName

    val description: String?
        get() = persistedDescription

    fun update(name: String, description: String?) {
        persistedName = normalizeName(name)
        persistedDescription = normalizeDescription(description)
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000
        private const val DEFAULT_NAME_SUFFIX = "'s 워크스페이스"

        fun create(name: String, description: String? = null): Workspace =
            Workspace(
                persistedName = normalizeName(name),
                persistedDescription = normalizeDescription(description),
            )

        fun defaultName(userName: String): String =
            userName.trim().take(MAX_NAME_LENGTH - DEFAULT_NAME_SUFFIX.length) + DEFAULT_NAME_SUFFIX

        private fun normalizeName(value: String): String = value.trim().also {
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
