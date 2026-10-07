package com.heymoa.project.application

import com.heymoa.project.domain.MeetingApproval

interface MeetingApprovalRepository {
    fun findById(id: String): MeetingApproval?
    fun findByNoteId(noteId: String): MeetingApproval?
    fun existsByNoteId(noteId: String): Boolean
    fun save(approval: MeetingApproval): MeetingApproval
}
