package com.heymoa.user.application

import com.heymoa.shared.domain.Language
import com.heymoa.user.domain.User

interface UserRepository {
    fun save(user: User): User
    fun findById(id: String): User?
    fun findByEmail(email: String): User?
    fun count(): Long

    /**
     * 사용자의 첫 녹음 시각을 처음으로 기록하면 true. 이미 기록돼 있으면 false — 두 기기가 동시에 시작해도 한쪽만 true 다.
     * 조건부 UPDATE 한 문장이라 호출자의 트랜잭션에 묶이고, 그 트랜잭션이 롤백되면 표식도 사라진다(APP-1249).
     */
    fun markFirstRecording(userId: String, at: java.time.Instant): Boolean

    /** 화면 언어를 바꾼다. 사용자가 없으면 false. 같은 값을 다시 써도 true 다. */
    fun changeLanguage(userId: String, language: Language): Boolean
    fun findAllByIdIn(ids: Collection<String>): List<User>

    /** 있고 탈퇴하지 않은 사용자인가(PRO-69). 토큰 검증 캐시가 비었을 때와 세션 발급이 묻는다. */
    fun isActive(id: String): Boolean

    /**
     * 탈퇴 표시(PRO-69). 이메일을 자리표시 주소로 바꾸고 사진을 지우고 탈퇴 시각을 적는다. 이름은 남긴다(지난 팀 기록의 이름). 이미
     * 탈퇴했으면 false. 같은 주소로 새로 가입할 수 있게 이 트랜잭션에서 바로 바꾼다(`uk_users_email_lower`).
     */
    fun markDeleted(id: String, now: java.time.Instant): Boolean
}
