package com.heymoa.shared.application.email

/** 메일 한 통을 바깥(SES)으로 내보내는 포트입니다. 구현은 api 의 `SesEmailSender`·`LoggingEmailSender` 입니다. */
interface EmailSendPort {
    /**
     * 받는 사람 탓으로 SES 가 거절하면(형식이 틀린 주소 등) [EmailRejectedException] 을 던집니다 — 다시 보내도 같은 결과입니다.
     * 그 밖의 실패(스로틀링·5xx·네트워크)는 SDK 예외를 그대로 던지고, 부르는 쪽이 다시 시도합니다.
     */
    fun send(email: EmailMessage)
}

/**
 * SES 가 이 메일을 거절했습니다 — 다시 보내도 같은 결과입니다. [reason] 은 SES 오류 코드입니다. 원문 메시지는 주소를 담을 수 있어
 * 싣지 않습니다. [byRecipient] 는 받는 주소 탓(형식이 틀린 주소 — `BadRequest`)이면 참이고, 요청·내용 탓(`MessageRejected`:
 * 내용 거부·발신 정보 등 우리 쪽 결함)이면 거짓입니다. 중지 회의 메일은 둘을 다르게 마감합니다(PRO-67 I17).
 */
class EmailRejectedException(val reason: String, val byRecipient: Boolean = true, cause: Throwable? = null) :
    RuntimeException(reason, cause)
