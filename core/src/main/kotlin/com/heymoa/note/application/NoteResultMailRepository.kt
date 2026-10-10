package com.heymoa.note.application

import com.heymoa.note.domain.NoteResultMail
import com.heymoa.note.domain.NoteResultMailRecipient
import java.time.Instant

interface NoteResultMailRepository {
    /** 추가만 합니다. 반환값은 id 가 채워진 모델입니다. */
    fun save(mail: NoteResultMail): NoteResultMail

    /** id 가 없으면 새 행이고, 있으면 저장된 행에 [NoteResultMailRecipient.sentAt] 을 반영합니다. 수신자별 커밋은 `NoteResultMailRecipientHandler` 의 새 트랜잭션이 맡습니다. */
    fun saveRecipients(recipients: List<NoteResultMailRecipient>): List<NoteResultMailRecipient>

    fun findById(mailId: String): NoteResultMail?

    /** 수신자 행을 비관적 쓰기 잠금으로 읽습니다. 같은 수신자를 두 소비자가 함께 보내지 않게 트랜잭션 안에서 부릅니다. */
    fun findRecipientForUpdate(recipientId: String): NoteResultMailRecipient?

    /** 수신자 id 오름차순 — 소비자가 같은 순서로 보냅니다. */
    fun findRecipients(mailId: String): List<NoteResultMailRecipient>

    /** 요청자가 [since] 이후에 만든 발송 수. 한 번 발송이 1회입니다. */
    fun countByRequestedBySince(requestedBy: String, since: Instant): Long
}
