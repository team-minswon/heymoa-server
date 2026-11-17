package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteShareMailRepository
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class NoteShareMailRepositoryImpl(
    private val mails: NoteShareMailJpaRepository,
    private val recipients: NoteShareMailRecipientJpaRepository,
) : NoteShareMailRepository {
    override fun save(mail: NoteShareMail): NoteShareMail = mails.save(NoteShareMailEntity.from(mail)).toDomain()

    @Transactional
    override fun saveRecipients(recipients: List<NoteShareMailRecipient>): List<NoteShareMailRecipient> {
        val stored = this.recipients.findAllById(recipients.mapNotNull { it.id }).associateBy { it.id }
        val entities = recipients.map { recipient ->
            val id = recipient.id
            if (id == null) {
                NoteShareMailRecipientEntity.from(recipient)
            } else {
                requireNotNull(stored[id]) { "수신자가 없습니다: id=$id" }.also { it.reflect(recipient) }
            }
        }
        return this.recipients.saveAll(entities).map { it.toDomain() }
    }

    override fun findById(mailId: String): NoteShareMail? = mails.findByIdOrNull(mailId)?.toDomain()

    override fun findRecipientForUpdate(recipientId: String): NoteShareMailRecipient? =
        recipients.findByIdForUpdate(recipientId)?.toDomain()

    override fun findRecipients(mailId: String): List<NoteShareMailRecipient> =
        recipients.findAllByMailIdOrderByIdAsc(mailId).map { it.toDomain() }
}
