package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingReview
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface MeetingReviewJpaRepository : JpaRepository<MeetingReview, String> {
    fun findByNoteId(noteId: String): MeetingReview?

    fun existsByNoteId(noteId: String): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MeetingReview r where r.noteId = :noteId")
    fun findByNoteIdForUpdate(noteId: String): MeetingReview?
}
