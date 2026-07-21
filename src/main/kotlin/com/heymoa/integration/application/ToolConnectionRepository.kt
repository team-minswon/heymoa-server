package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider

interface ToolConnectionRepository {
    fun save(connection: ToolConnection): ToolConnection

    fun findByUserIdAndProvider(userId: String, provider: ToolProvider): ToolConnection?

    fun findByUserIdAndProviderForUpdate(userId: String, provider: ToolProvider): ToolConnection?

    fun deleteByUserIdAndProvider(userId: String, provider: ToolProvider): Boolean
}
