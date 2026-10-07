package com.heymoa.workspace.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "workspaces")
class Workspace private constructor(name: String, description: String?) : AuditableEntity() {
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

    /** 끄면 이 워크스페이스로 외부 에이전트를 새로 맡길 수 없다. 이미 맡긴 것의 회수는 부르는 쪽이 같은 트랜잭션에서 한다. */
    @Column(nullable = false)
    var agentAccessAllowed: Boolean = true
        protected set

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
            name = name,
            description = description,
        )

        fun createDefault(userName: String): Workspace = Workspace(
            name = defaultName(userName),
            description = null,
        )

        private fun defaultName(userName: String): String =
            userName.trim().take(MAX_NAME_LENGTH - DEFAULT_NAME_SUFFIX.length) + DEFAULT_NAME_SUFFIX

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
