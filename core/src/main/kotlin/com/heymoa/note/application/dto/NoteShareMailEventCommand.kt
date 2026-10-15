package com.heymoa.note.application.dto

import com.heymoa.note.domain.NoteShareMailRecipientStatus
import java.time.Instant

/**
 * SES 이벤트 하나를 우리 말로 옮긴 것입니다. [recipientId] 는 발송 때 붙인 태그이고, 없으면 [messageId] 로 수신자를 찾습니다.
 * [reason] 은 반송 종류·거절 사유처럼 운영자가 볼 값이고 주소를 담지 않습니다.
 */
data class NoteShareMailEventCommand(
    val recipientId: String?,
    val messageId: String?,
    val status: NoteShareMailRecipientStatus,
    val reason: String?,
    val occurredAt: Instant,
)
