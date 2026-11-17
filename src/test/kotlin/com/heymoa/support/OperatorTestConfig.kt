package com.heymoa.support

import com.heymoa.shared.infra.OperatorProperties
import com.heymoa.user.application.UserRepository
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.ConcurrentHashMap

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

    @Bean
    @Primary
    fun testOperatorProperties(operators: Operators): OperatorProperties = OperatorProperties(operators.emails)
}
