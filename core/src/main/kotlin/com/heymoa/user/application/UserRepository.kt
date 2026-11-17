package com.heymoa.user.application

import com.heymoa.shared.domain.Language
import com.heymoa.user.domain.User

interface UserRepository {
    fun save(user: User): User
    fun findById(id: String): User?
    fun findByEmail(email: String): User?
    fun count(): Long

    /** 첫 녹음 시각을 처음 기록하면 true, 이미 있으면 false 입니다. 호출자의 트랜잭션에 묶여 롤백되면 표식도 사라집니다. */
    fun markFirstRecording(userId: String, at: java.time.Instant): Boolean

    fun changeLanguage(userId: String, language: Language): Boolean
    fun findAllByIdIn(ids: Collection<String>): List<User>

    fun isActive(id: String): Boolean

    /** 이미 탈퇴했으면 false 입니다. 같은 주소로 다시 가입할 수 있게 이 트랜잭션에서 이메일을 자리표시 주소로 바꿉니다. */
    fun markDeleted(id: String, now: java.time.Instant): Boolean
}
