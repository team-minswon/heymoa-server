package com.heymoa.user.application

import com.heymoa.shared.infra.OperatorProperties
import com.heymoa.user.application.exception.NotOperatorException
import org.springframework.stereotype.Component

@Component
class OperatorAccessHandler(private val users: UserRepository, private val properties: OperatorProperties) {
    fun isOperator(userId: String): Boolean {
        val allowed = properties.emails.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (allowed.isEmpty()) return false
        val user = users.findById(userId) ?: return false
        return user.deletedAt == null && user.email.trim().lowercase() in allowed
    }

    fun require(userId: String) {
        if (!isOperator(userId)) throw NotOperatorException()
    }
}
