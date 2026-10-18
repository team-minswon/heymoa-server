package com.heymoa.workspace.domain

import com.heymoa.shared.domain.TermText
import java.time.Instant

/**
 * 워크스페이스 전체의 전사 용어 한 개다. 순수 도메인 모델이라 JPA 를 모른다. [id] 는 저장 전에는 null 이고 저장소의 `save` 가 돌려준
 * 인스턴스에 채워진다. 한 번 넣으면 바뀌지 않는다 — 고치려면 지우고 다시 더한다.
 */
class WorkspaceTerm private constructor(
    val id: String?,
    val workspaceId: String,
    val term: String,
    val createdAt: Instant,
) {
    /** 대소문자를 무시한 비교 키. 같은 워크스페이스 안에서 유일하다. */
    val key: String get() = TermText.key(term)

    companion object {
        const val MAX_COUNT = 200

        fun create(workspaceId: String, term: String): WorkspaceTerm =
            WorkspaceTerm(null, workspaceId, TermText.normalize(term), Instant.EPOCH)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(id: String, workspaceId: String, term: String, createdAt: Instant): WorkspaceTerm =
            WorkspaceTerm(id, workspaceId, term, createdAt)
    }
}
