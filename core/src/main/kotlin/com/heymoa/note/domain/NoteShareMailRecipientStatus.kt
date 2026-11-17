package com.heymoa.note.domain

/** SES 발송 응답만으로 정합니다 — `SENT` 는 SES 가 받았다는 뜻이고 받는 서버의 반송 여부는 모릅니다. */
enum class NoteShareMailRecipientStatus {
    PENDING,

    SENT,

    FAILED,
}
