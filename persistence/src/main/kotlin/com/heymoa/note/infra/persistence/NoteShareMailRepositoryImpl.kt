package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteShareMailRepository
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class NoteShareMailRepositoryImpl(
    private val mails: NoteShareMailJpaRepository,
    private val recipients: NoteShareMailRecipientJpaRepository,
) : NoteShareMailRepository {
    override fun save(mail: NoteShareMail): NoteShareMail = mails.save(NoteShareMailEntity.from(mail)).toDomain()

    /** id 가 있는 수신자는 저장된 행을 한 번에 읽어 바뀐 값을 반영하고, 없는 수신자는 새 행으로 넣습니다. */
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

    override fun findLatestByNoteAndRequester(noteId: String, requestedBy: String, limit: Int): List<NoteShareMail> =
        mails.findAllByNoteIdAndRequestedByOrderByIdDesc(noteId, requestedBy, PageRequest.of(0, limit)).map {
            it.toDomain()
        }

    override fun findRecipients(mailIds: Collection<String>): List<NoteShareMailRecipient> =
        if (mailIds.isEmpty()) emptyList() else recipients.findAllByMailIdInOrderByIdAsc(mailIds).map { it.toDomain() }

    override fun findRecipientForUpdate(recipientId: String): NoteShareMailRecipient? =
        recipients.findByIdForUpdate(recipientId)?.toDomain()

    override fun findRecipientForUpdateByMessageId(messageId: String): NoteShareMailRecipient? =
        recipients.findBySesMessageIdForUpdate(messageId)?.toDomain()

    override fun findRecipients(mailId: String): List<NoteShareMailRecipient> =
        recipients.findAllByMailIdOrderByIdAsc(mailId).map { it.toDomain() }
}
