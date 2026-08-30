package com.heymoa.workspace.application.dto

import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/**
 * 워크스페이스의 임시 참여자 한 명.
 *
 * [noteCount]는 **지우기 전에 영향 범위를 보여주기 위한 값**입니다. 임시 참여자를 지우면 그
 * 참여 기록과 거기 붙은 화자 연결이 `ON DELETE CASCADE` 로 함께 사라지므로, 이 숫자를 안
 * 보여주면 사람이 무엇을 잃는지 모르고 누릅니다.
 */
data class WorkspaceGuestProjection @QueryProjection constructor(
    val guestId: String,
    val displayName: String,
    val noteCount: Long,
    val createdAt: Instant,
)
