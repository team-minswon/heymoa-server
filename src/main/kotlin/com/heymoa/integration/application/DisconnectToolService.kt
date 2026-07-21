package com.heymoa.integration.application

import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DisconnectToolService(private val repository: ToolConnectionRepository) {
    @Transactional
    operator fun invoke(userId: String, provider: ToolProvider) {
        if (!repository.deleteByUserIdAndProvider(userId, provider)) {
            throw IntegrationNotFoundException("$provider 연동이 존재하지 않습니다.")
        }
    }
}
