package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteResultMailResult

/** 접수한 결과 메일. 아직 보낸 것이 아니라 발송을 요청한 상태(`QUEUED`)다. 수신자는 userId 만 낸다. */
data class NoteResultMailResponse(val mailId: String, val status: Status, val recipientUserIds: List<String>) {
    enum class Status { QUEUED }

    companion object {
        fun from(result: NoteResultMailResult) =
            NoteResultMailResponse(result.mailId, Status.QUEUED, result.recipientUserIds)
    }
}
