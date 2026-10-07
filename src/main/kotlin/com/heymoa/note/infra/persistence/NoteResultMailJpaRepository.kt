package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface NoteResultMailJpaRepository : JpaRepository<NoteResultMail, String> {
    fun countByRequestedByAndCreatedAtGreaterThanEqual(requestedBy: String, since: Instant): Long
}

interface NoteResultMailRecipientJpaRepository : JpaRepository<NoteResultMailRecipient, String> {
    fun findAllByMailIdOrderByIdAsc(mailId: String): List<NoteResultMailRecipient>
}
