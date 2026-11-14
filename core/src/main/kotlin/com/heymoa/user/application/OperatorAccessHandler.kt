package com.heymoa.user.application

import com.heymoa.shared.infra.OperatorProperties
import com.heymoa.user.application.exception.NotOperatorException
import org.springframework.stereotype.Component

/**
 * 서비스 운영자 판정의 한 곳(APP-1615). 사용자의 `users.email` 이 [OperatorProperties.emails] 에 있으면 운영자다 — 대소문자·앞뒤 공백을
 * 무시하고, 탈퇴한 계정·없는 사용자는 아니며, 목록이 비면 아무도 아니다.
 *
 * 운영자 경로의 입구는 api 의 `OperatorAccessInterceptor` 가 [isOperator] 로 지킨다. 돈을 다루는 결제 운영 명령과 문의 답변은 서비스에서도
 * [require] 를 한 번 더 부른다.
 */
@Component
class OperatorAccessHandler(private val users: UserRepository, private val properties: OperatorProperties) {
    fun isOperator(userId: String): Boolean {
        // 시험이 목록을 바꿀 수 있어 부를 때마다 정규화한다(몇 개뿐이다)
        val allowed = properties.emails.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (allowed.isEmpty()) return false
        val user = users.findById(userId) ?: return false
        return user.deletedAt == null && user.email.trim().lowercase() in allowed
    }

    fun require(userId: String) {
        if (!isOperator(userId)) throw NotOperatorException()
    }
}
