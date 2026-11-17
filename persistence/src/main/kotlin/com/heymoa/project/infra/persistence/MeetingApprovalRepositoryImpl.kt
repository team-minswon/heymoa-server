package com.heymoa.project.infra.persistence

import com.heymoa.project.application.MeetingApprovalRepository
import com.heymoa.project.domain.MeetingApproval
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

interface MeetingApprovalJpaRepository : JpaRepository<MeetingApprovalEntity, String> {
    fun findByNoteId(noteId: String): MeetingApprovalEntity?
    fun existsByNoteId(noteId: String): Boolean
}

@Repository
class MeetingApprovalRepositoryImpl(private val approvals: MeetingApprovalJpaRepository) : MeetingApprovalRepository {
    override fun findById(id: String): MeetingApproval? = approvals.findByIdOrNull(id)?.toDomain()
    override fun findByNoteId(noteId: String): MeetingApproval? = approvals.findByNoteId(noteId)?.toDomain()
    override fun existsByNoteId(noteId: String): Boolean = approvals.existsByNoteId(noteId)

    override fun save(approval: MeetingApproval): MeetingApproval =
        approvals.save(MeetingApprovalEntity.from(approval)).toDomain()
}
