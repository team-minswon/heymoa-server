package com.heymoa.user.application

import com.heymoa.user.application.dto.AdminUserProjection
import java.time.Instant

/** 운영자 사용자 목록 조회(APP-1615). 탈퇴하지 않은 사용자를 `(createdAt, userId)` 내림차순으로 읽는다. */
interface AdminUserDao {
    /** 커서는 둘을 함께 받는다. 둘 중 하나라도 없으면 처음부터다. */
    fun findPage(
        testWorkspaceIds: Set<String>,
        afterCreatedAt: Instant?,
        afterUserId: String?,
        limit: Int,
    ): List<AdminUserProjection>
}
