package com.heymoa.workspace.domain

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.singleLine
import java.time.Instant

/**
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `WorkspaceEntity` 가 한다(APP-997). [id] 와 감사 시각은 저장 전에는
 * null 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다. 변경 감지로 저장되지 않으니 [update] 한 서비스가 `save` 를 명시한다.
 */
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
    /** 삭제 상태(PRO-69). 바꾸는 길은 [beginDeletion] 하나이고 워크스페이스 락 안에서 부른다. */
    var status: WorkspaceStatus = status
        private set

    var deletingSince: Instant? = deletingSince
        private set

    val isDeleting: Boolean get() = status == WorkspaceStatus.DELETING

    /** ACTIVE → DELETING. 이미 삭제 중이면 바꾸지 않는다(취소·되돌림 없음). */
    fun beginDeletion(now: Instant) {
        check(status == WorkspaceStatus.ACTIVE) { "이미 삭제 중인 워크스페이스입니다: id=$id" }
        status = WorkspaceStatus.DELETING
        deletingSince = now
    }

    var name: String = name
        private set

    var description: String? = description
        private set

    /** 끄면 이 워크스페이스로 외부 에이전트를 새로 맡길 수 없다(APP-939). 이미 맡긴 것의 회수는 부르는 쪽이 같은 트랜잭션에서 한다. */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 저장된 값은 이미 정규화돼 있어 다시 검증하지 않는다. */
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
