package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteResultMailRepository
import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class NoteResultMailRepositoryImpl(
    private val mails: NoteResultMailJpaRepository,
    private val recipients: NoteResultMailRecipientJpaRepository,
) : NoteResultMailRepository {
    override fun save(mail: NoteResultMail): NoteResultMail = mails.save(mail)

    override fun saveRecipients(recipients: List<NoteResultMailRecipient>): List<NoteResultMailRecipient> =
        this.recipients.saveAll(recipients)

    override fun findById(mailId: String): NoteResultMail? = mails.findById(mailId).orElse(null)

    override fun findRecipients(mailId: String): List<NoteResultMailRecipient> =
        recipients.findAllByMailIdOrderByIdAsc(mailId)

    override fun countByRequestedBySince(requestedBy: String, since: Instant): Long =
        mails.countByRequestedByAndCreatedAtGreaterThanEqual(requestedBy, since)
}
