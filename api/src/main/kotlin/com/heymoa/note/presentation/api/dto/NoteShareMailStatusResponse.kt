package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteShareMailResult
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import java.time.Instant

/**
 * 보낸 공유 메일 하나의 받는 사람별 발송 상태입니다. [completed] 가 true 면 더 바뀔 것이 없어 다시 묻지 않아도 됩니다. 받는
 * 사람은 입력 순서입니다.
 */
data class NoteShareMailStatusResponse(
    val mailId: String,
    val requestedAt: Instant,
    val completed: Boolean,
    val recipients: List<Recipient>,
) {
    data class Recipient(val email: String, val status: NoteShareMailRecipientStatus)

    companion object {
        fun from(result: NoteShareMailResult) = NoteShareMailStatusResponse(
            mailId = result.mailId,
            requestedAt = result.requestedAt,
            completed = result.completed,
            recipients = result.recipients.map { Recipient(it.email, it.status) },
        )
    }
}
