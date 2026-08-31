package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.GuestLinkPlanProjection

interface WorkspaceGuestLinkQueryDao {
    /** 그 임시 참여자가 나온 모든 회의에서, 연동이 만나게 될 것을 한 번에 읽는다. */
    fun findLinkPlan(guestId: String, targetUserId: String): List<GuestLinkPlanProjection>
}
