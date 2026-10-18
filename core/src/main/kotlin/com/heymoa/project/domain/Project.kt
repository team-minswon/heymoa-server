package com.heymoa.project.domain

import com.heymoa.shared.domain.singleLine
import java.time.Instant

/**
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `ProjectEntity` 가 한다(APP-991). [id] 는 저장 전에는 null 이고
 * 저장소의 `save` 가 돌려준 인스턴스에 채워진다. 변경 감지로 저장되지 않으니 [update]·[advanceApproval] 한 서비스가 `save` 를
 * 명시한다. 감사 시각은 저장 전 `Instant.EPOCH` 다(감사 기반 클래스가 그랬듯).
 */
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

    /** 설명이 바뀌면 판을 올리고 true 를 돌려줍니다. 이름만 바뀌면 판은 그대로입니다. */
    fun update(name: String, description: String?): Boolean {
        val nextName = normalizeName(name)
        val nextDescription = normalizeDescription(description)
        val changed = this.description != nextDescription
        if (changed) descriptionRevision++
        this.name = nextName
        this.description = nextDescription
        return changed
    }

    /** 확정과 사람의 할 일 변경이 올립니다. 부르는 쪽이 프로젝트 행을 잠근 뒤라 기대값을 받지 않습니다. */
    fun advanceApproval() {
        approvalVersion++
    }

    companion object {
        const val MAX_NAME_LENGTH = 100

        /** 워크스페이스를 만들 때 함께 만드는 프로젝트의 이름. */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 저장된 값은 이미 정규화돼 있어 다시 검증하지 않는다. */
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
