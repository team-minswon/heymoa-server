package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteResultMailResult

data class NoteResultMailResponse(val mailId: String, val status: Status, val recipientUserIds: List<String>) {
    enum class Status { QUEUED }

    companion object {
        fun from(result: NoteResultMailResult) =
            NoteResultMailResponse(result.mailId, Status.QUEUED, result.recipientUserIds)
    }
}
