package com.heymoa.note.application

import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import java.time.Instant

interface NoteResultMailRepository {
    fun save(mail: NoteResultMail): NoteResultMail

    fun saveRecipients(recipients: List<NoteResultMailRecipient>): List<NoteResultMailRecipient>

    fun findById(mailId: String): NoteResultMail?

    /** 수신자 id 오름차순 — 소비자가 같은 순서로 보낸다. */
    fun findRecipients(mailId: String): List<NoteResultMailRecipient>

    /** 요청자가 [since] 이후에 만든 발송 수. 한 번 발송이 1회다. */
    fun countByRequestedBySince(requestedBy: String, since: Instant): Long
}
