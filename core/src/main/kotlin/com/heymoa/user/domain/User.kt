package com.heymoa.user.domain

import com.heymoa.shared.domain.Language
import java.time.Instant

/**
 * 계정이 있는 사용자. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `UserEntity` 가 한다(APP-997). [id] 와 감사
 * 시각은 저장 전에는 null 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 */
class User private constructor(
    val id: String?,
    val name: String,
    val email: String,
    val image: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    /**
     * 탈퇴한 시각(PRO-69). 차 있으면 이메일은 자리표시 주소이고 로그인·토큰·세션이 거절된다. 이 열은 탈퇴 한 문장
     * (`UserRepository.markDeleted`)만 쓴다.
     */
    val deletedAt: Instant? = null,
    /** 고른 화면 언어(PRO-65). 고르지 않았으면 null 이다. 이 열은 언어 변경 한 문장(`UserRepository.changeLanguage`)만 쓴다. */
    val language: Language? = null,
) {
    val isDeleted: Boolean get() = deletedAt != null

    companion object {
        fun create(name: String, email: String, image: String?) = User(null, name, email, image, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            name: String,
            email: String,
            image: String?,
            createdAt: Instant,
            updatedAt: Instant,
            deletedAt: Instant? = null,
            language: Language? = null,
        ) = User(id, name, email, image, createdAt, updatedAt, deletedAt, language)
    }
}
