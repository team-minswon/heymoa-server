package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteResultMailRepository
import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class NoteResultMailRepositoryImpl(
    private val mails: NoteResultMailJpaRepository,
    private val recipients: NoteResultMailRecipientJpaRepository,
) : NoteResultMailRepository {
    override fun save(mail: NoteResultMail): NoteResultMail = mails.save(NoteResultMailEntity.from(mail)).toDomain()

    /** id 가 있는 수신자는 저장된 행을 한 번에 읽어 바뀐 값을 반영하고, 없는 수신자는 새 행으로 넣습니다. */
    @Transactional
    override fun saveRecipients(recipients: List<NoteResultMailRecipient>): List<NoteResultMailRecipient> {
        val stored = this.recipients.findAllById(recipients.mapNotNull { it.id }).associateBy { it.id }
        val entities = recipients.map { recipient ->
            val id = recipient.id
            if (id == null) {
                NoteResultMailRecipientEntity.from(recipient)
            } else {
                requireNotNull(stored[id]) { "수신자가 없습니다: id=$id" }.also { it.reflect(recipient) }
            }
        }
        return this.recipients.saveAll(entities).map { it.toDomain() }
    }

    override fun findById(mailId: String): NoteResultMail? = mails.findByIdOrNull(mailId)?.toDomain()

    override fun findRecipientForUpdate(recipientId: String): NoteResultMailRecipient? =
        recipients.findByIdForUpdate(recipientId)?.toDomain()

    override fun findRecipients(mailId: String): List<NoteResultMailRecipient> =
        recipients.findAllByMailIdOrderByIdAsc(mailId).map { it.toDomain() }

    override fun countByRequestedBySince(requestedBy: String, since: Instant): Long =
        mails.countByRequestedByAndCreatedAtGreaterThanEqual(requestedBy, since)
}
