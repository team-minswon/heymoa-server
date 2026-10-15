package com.heymoa.note.application

import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient

interface NoteShareMailRepository {
    /** 추가만 합니다. 반환값은 id 가 채워진 모델입니다. */
    fun save(mail: NoteShareMail): NoteShareMail

    /** id 가 없으면 새 행이고, 있으면 저장된 행에 발송 상태([NoteShareMailRecipient.status] 와 그 근거)를 반영합니다. 수신자별 커밋은 `NoteShareMailRecipientHandler` 의 새 트랜잭션이 맡습니다. */
    fun saveRecipients(recipients: List<NoteShareMailRecipient>): List<NoteShareMailRecipient>

    fun findById(mailId: String): NoteShareMail?

    /** 한 노트에서 [requestedBy] 가 보낸 메일을 최근 것부터 [limit] 통까지 읽습니다. */
    fun findLatestByNoteAndRequester(noteId: String, requestedBy: String, limit: Int): List<NoteShareMail>

    /** 수신자 행을 비관적 쓰기 잠금으로 읽습니다. 같은 수신자를 두 소비자가 함께 보내지 않게 트랜잭션 안에서 부릅니다. */
    fun findRecipientForUpdate(recipientId: String): NoteShareMailRecipient?

    /** SES 가 준 메시지 id 로 수신자 행을 잠가 읽습니다. 이벤트에 수신자 태그가 없을 때 씁니다. */
    fun findRecipientForUpdateByMessageId(messageId: String): NoteShareMailRecipient?

    /** 수신자 id 오름차순 — 소비자가 같은 순서로 보냅니다. */
    fun findRecipients(mailId: String): List<NoteShareMailRecipient>

    /** 여러 메일의 수신자를 한 번에 읽습니다. 메일마다 수신자 id 오름차순입니다. */
    fun findRecipients(mailIds: Collection<String>): List<NoteShareMailRecipient>
}
