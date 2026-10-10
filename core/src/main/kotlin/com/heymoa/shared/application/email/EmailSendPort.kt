package com.heymoa.shared.application.email

/** 메일 한 통을 바깥(SES)으로 내보내는 포트입니다. 구현은 api 의 `SesEmailSender`·`LoggingEmailSender` 입니다. */
interface EmailSendPort {
    fun send(email: EmailMessage)
}
