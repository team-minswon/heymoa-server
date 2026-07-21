package com.heymoa.integration.application

import com.heymoa.integration.application.dto.ToolConnectionStatusResult
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetToolConnectionsService(private val queryDao: ToolConnectionQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<ToolConnectionStatusResult> {
        val connectedByProvider = queryDao.findStatusesByUserId(userId).associateBy { it.provider }
        return ToolProvider.entries.map { provider ->
            val status = connectedByProvider[provider]
            ToolConnectionStatusResult(
                provider = provider,
                connected = status != null,
                scope = status?.scope,
                connectedAt = status?.connectedAt,
            )
        }
    }
}
