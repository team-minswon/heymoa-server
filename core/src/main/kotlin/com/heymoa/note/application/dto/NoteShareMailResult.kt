package com.heymoa.note.application.dto

import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailFailure
import com.heymoa.note.domain.NoteShareMailOutcome
import com.heymoa.note.domain.NoteShareMailRecipient
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import java.time.Instant

/** 보낸 공유 메일 하나와 받는 사람별 결과입니다. 받는 사람은 입력 순서(같은 주소를 합친 뒤)입니다. */
data class NoteShareMailResult(val mailId: String, val requestedAt: Instant, val recipients: List<Recipient>) {
    /** 모든 받는 사람의 결과가 정해져 더 바뀔 것이 없습니다. 화면은 이것을 보고 다시 묻기를 멈춥니다. */
    val completed: Boolean get() = recipients.none { it.outcome == NoteShareMailOutcome.IN_PROGRESS }

    data class Recipient(
        val email: String,
        val status: NoteShareMailRecipientStatus,
        val failure: NoteShareMailFailure?,
        val statusChangedAt: Instant?,
    ) {
        val outcome: NoteShareMailOutcome get() = NoteShareMailOutcome.of(status)
    }

    companion object {
        fun of(mail: NoteShareMail, recipients: List<NoteShareMailRecipient>) = NoteShareMailResult(
            mailId = requireNotNull(mail.id) { "저장되지 않은 공유 메일입니다." },
            requestedAt = requireNotNull(mail.createdAt) { "저장된 공유 메일에 접수 시각이 없습니다." },
            recipients = recipients.map {
                Recipient(it.email, it.status, NoteShareMailFailure.of(it.status, it.statusReason), it.statusChangedAt)
            },
        )
    }
}
