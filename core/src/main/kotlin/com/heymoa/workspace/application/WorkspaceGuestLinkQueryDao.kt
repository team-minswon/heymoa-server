package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.GuestLinkPlanProjection

interface WorkspaceGuestLinkQueryDao {
    fun findLinkPlan(guestId: String, targetUserId: String): List<GuestLinkPlanProjection>
}
