package com.heymoa.shared.domain

/** 나가는 메일의 종류입니다. 발송 로그와 지표의 `kind` 이고, 종류마다 본문을 그리는 `EmailContent` 가 하나 있습니다. */
enum class MailKind {
    INVITATION,
    NOTE_RESULT,
}
