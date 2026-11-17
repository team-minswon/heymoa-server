package com.heymoa.note.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.note.application.dto.NoteResultMailAudience
import com.heymoa.note.domain.NoteResultMail
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

/** 받는 사람은 [audience] 의 userId 로만 지정합니다. [subject]·[body] 는 평문이고 서버가 고정 틀에 넣습니다. */
data class SendNoteResultMailRequest(
    @field:Valid val audience: Audience,
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = NoteResultMail.MAX_SUBJECT_LENGTH)
    val subject: String,
    @field:NormalizedNotBlank
    @field:Size(max = NoteResultMail.MAX_BODY_LENGTH)
    val body: String,
) {
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes(
        JsonSubTypes.Type(value = Audience.NoteParticipants::class, name = "NOTE_PARTICIPANTS"),
        JsonSubTypes.Type(value = Audience.Users::class, name = "USERS"),
    )
    sealed interface Audience {
        fun toAudience(): NoteResultMailAudience

        /** [expectedUserIds] 는 승인 카드에 보인 명단이고, 실행 때 구한 명단과 다르면 거절합니다. */
        data class NoteParticipants(
            @field:NotEmpty @field:Size(max = NoteResultMail.MAX_RECIPIENTS) val expectedUserIds: List<String>,
        ) : Audience {
            override fun toAudience() = NoteResultMailAudience.NoteParticipants(expectedUserIds)
        }

        data class Users(@field:NotEmpty @field:Size(max = NoteResultMail.MAX_RECIPIENTS) val userIds: List<String>) :
            Audience {
            override fun toAudience() = NoteResultMailAudience.Users(userIds)
        }
    }
}
