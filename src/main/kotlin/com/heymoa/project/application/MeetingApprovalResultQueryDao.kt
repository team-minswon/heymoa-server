package com.heymoa.project.application

import com.heymoa.project.application.dto.MeetingApprovalResult

interface MeetingApprovalResultQueryDao {
    fun find(approvalId: String): MeetingApprovalResult?
}
