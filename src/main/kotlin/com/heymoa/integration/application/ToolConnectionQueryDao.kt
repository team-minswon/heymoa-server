package com.heymoa.integration.application

import com.heymoa.integration.application.dto.ToolConnectionStatusProjection

interface ToolConnectionQueryDao {
    fun findStatusesByUserId(userId: String): List<ToolConnectionStatusProjection>
}
