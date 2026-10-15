package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteShareMailResult
import com.heymoa.note.domain.NoteShareMailFailureCode
import com.heymoa.note.domain.NoteShareMailOutcome
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import java.time.Instant

/**
 * 보낸 공유 메일 하나의 받는 사람별 발송 결과입니다. 화면은 [Recipient.outcome] 으로 묶어 그리고, 실패면 [Recipient.failure] 의
 * 코드로 문구를 정합니다. [completed] 가 true 면 더 바뀔 것이 없어 다시 묻지 않아도 됩니다. 받는 사람은 입력 순서입니다.
 */
data class NoteShareMailStatusResponse(
    val mailId: String,
    val requestedAt: Instant,
    val completed: Boolean,
    val recipients: List<Recipient>,
) {
    data class Recipient(
        val email: String,
        val outcome: NoteShareMailOutcome,
        val status: NoteShareMailRecipientStatus,
        val failure: Failure?,
        val statusChangedAt: Instant?,
    )

    data class Failure(val code: NoteShareMailFailureCode, val retryable: Boolean)

    companion object {
        fun from(result: NoteShareMailResult) = NoteShareMailStatusResponse(
            mailId = result.mailId,
            requestedAt = result.requestedAt,
            completed = result.completed,
            recipients = result.recipients.map {
                Recipient(
                    email = it.email,
                    outcome = it.outcome,
                    status = it.status,
                    failure = it.failure?.let { failure -> Failure(failure.code, failure.retryable) },
                    statusChangedAt = it.statusChangedAt,
                )
            },
        )
    }
}

/** 한 노트에서 내가 보낸 공유 메일을 최근 것부터 담습니다. */
data class NoteShareMailListResponse(val mails: List<NoteShareMailStatusResponse>)
