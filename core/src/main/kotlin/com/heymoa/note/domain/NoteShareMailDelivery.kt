package com.heymoa.note.domain

/**
 * 화면이 받는 사람 한 명의 결과를 묶어 그리는 세 값입니다. 세부 상태([NoteShareMailRecipientStatus])보다 거칩니다.
 *
 * 스팸 신고(`COMPLAINED`)는 메일이 실제로 도착했으므로 [DELIVERED] 입니다 — 실패로 두면 화면이 다시 보내기를 권해 신고한
 * 사람에게 또 보냅니다. 다음 발송은 SES 계정 차단 목록이 막습니다(`SUPPRESSED`).
 */
enum class NoteShareMailOutcome {
    IN_PROGRESS,
    DELIVERED,
    FAILED,
    ;

    companion object {
        fun of(status: NoteShareMailRecipientStatus): NoteShareMailOutcome = when (status) {
            NoteShareMailRecipientStatus.PENDING,
            NoteShareMailRecipientStatus.ACCEPTED,
            NoteShareMailRecipientStatus.DELAYED,
            -> IN_PROGRESS

            NoteShareMailRecipientStatus.DELIVERED,
            NoteShareMailRecipientStatus.COMPLAINED,
            -> DELIVERED

            NoteShareMailRecipientStatus.SOFT_BOUNCED,
            NoteShareMailRecipientStatus.BOUNCED,
            NoteShareMailRecipientStatus.FAILED,
            -> FAILED
        }
    }
}

/**
 * 실패한 받는 사람에게 화면이 보여 줄 이유입니다. 문구는 화면이 [code] 로 정합니다.
 *
 * [retryable] 은 **같은 주소에 같은 파일로 다시 보내면 갈 수 있는가**입니다. 받은편지함이 가득 찼거나 일시 장애면 true 이고,
 * 주소·차단·파일 크기·내용 문제는 같은 것을 다시 보내도 같아 false 입니다(파일 문제는 화면이 붙임을 줄여 보내라고 따로 안내합니다).
 */
data class NoteShareMailFailure(val code: NoteShareMailFailureCode, val retryable: Boolean) {
    companion object {
        /**
         * 실패 상태와 그 근거([NoteShareMailRecipient.statusReason]: SES 오류 코드나 `반송종류/세부종류`)로 이유를 정합니다. 실패가
         * 아니면 null 입니다.
         */
        fun of(status: NoteShareMailRecipientStatus, reason: String?): NoteShareMailFailure? {
            if (NoteShareMailOutcome.of(status) != NoteShareMailOutcome.FAILED) return null
            val code = when (status) {
                NoteShareMailRecipientStatus.BOUNCED -> when (subType(reason)) {
                    in SUPPRESSED_SUBTYPES -> NoteShareMailFailureCode.SUPPRESSED
                    else -> NoteShareMailFailureCode.ADDRESS_NOT_FOUND
                }

                NoteShareMailRecipientStatus.SOFT_BOUNCED -> when {
                    reason?.startsWith("Undetermined") == true -> NoteShareMailFailureCode.UNKNOWN
                    subType(reason) == "MailboxFull" -> NoteShareMailFailureCode.MAILBOX_FULL
                    subType(reason) == "MessageTooLarge" -> NoteShareMailFailureCode.MESSAGE_TOO_LARGE
                    subType(reason) in CONTENT_SUBTYPES -> NoteShareMailFailureCode.CONTENT_REJECTED
                    else -> NoteShareMailFailureCode.TEMPORARY
                }

                else -> when {
                    reason == null -> NoteShareMailFailureCode.UNKNOWN

                    reason.startsWith("BadRequest") -> NoteShareMailFailureCode.INVALID_ADDRESS

                    reason.startsWith(
                        "MessageRejected",
                    ) || reason.startsWith("Reject/") -> NoteShareMailFailureCode.CONTENT_REJECTED

                    else -> NoteShareMailFailureCode.UNKNOWN
                }
            }
            return NoteShareMailFailure(code, code in RETRYABLE)
        }

        private val SUPPRESSED_SUBTYPES = setOf("Suppressed", "OnAccountSuppressionList", "UnsubscribedRecipient")

        private val CONTENT_SUBTYPES = setOf("ContentRejected", "AttachmentRejected")

        private val RETRYABLE = setOf(NoteShareMailFailureCode.MAILBOX_FULL, NoteShareMailFailureCode.TEMPORARY)

        private fun subType(reason: String?): String? = reason?.substringAfter('/', missingDelimiterValue = "")
    }
}

enum class NoteShareMailFailureCode {
    /** 주소 형식이 틀려 SES 가 받지 않았습니다. */
    INVALID_ADDRESS,

    /** 받는 서버가 그런 주소가 없다며 영구히 거절했습니다. */
    ADDRESS_NOT_FOUND,

    /** 전에 반송·신고된 주소라 SES 계정 차단 목록이 막았습니다. */
    SUPPRESSED,

    /** 받은편지함이 가득 차 SES 가 다시 보내다 포기했습니다. */
    MAILBOX_FULL,

    /** 받는 서버가 메일 크기를 받지 않았습니다. */
    MESSAGE_TOO_LARGE,

    /** SES 나 받는 서버가 내용·첨부를 거부했습니다. */
    CONTENT_REJECTED,

    /** 일시 장애로 SES 가 다시 보내다 포기했습니다. */
    TEMPORARY,

    UNKNOWN,
}
