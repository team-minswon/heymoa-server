package com.heymoa.support

import com.heymoa.shared.infra.OperatorProperties
import com.heymoa.user.application.UserRepository
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.ConcurrentHashMap

/** 시험이 운영자(`operator.emails`)를 더한다. 사용자의 이메일을 목록에 넣는다 — 판정은 운영과 같은 이메일 기준이다. 비어 시작한다. */
class Operators(private val users: UserRepository) {
    val emails: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun allow(userId: String) {
        emails += requireNotNull(users.findById(userId)) { "없는 사용자: $userId" }.email
    }

    fun clear() = emails.clear()
}

@TestConfiguration
class OperatorTestConfig {
    @Bean
    fun operators(users: UserRepository): Operators = Operators(users)

    /** 운영자 목록만 시험이 바꿀 수 있는 집합으로 갈아 끼운다(`@DynamicPropertySource` 없이). */
    @Bean
    @Primary
    fun testOperatorProperties(operators: Operators): OperatorProperties = OperatorProperties(operators.emails)
}
