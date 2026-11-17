package com.heymoa.shared.application.email

interface EmailSendPort {
    /** 받는 사람·내용 탓으로 SES 가 거절하면 [EmailRejectedException] 이고(다시 보내도 같음), 그 밖은 SDK 예외 그대로 던져 부르는 쪽이 다시 시도합니다. */
    fun send(email: EmailMessage)
}

/**
 * [byRecipient] 는 받는 주소 탓(`BadRequest`)이면 참, 요청·내용 탓(`MessageRejected`)이면 거짓입니다. SES 원문에 수신 주소가 들어갈 수 있어 원본 예외를 cause 로
 * 안지 않습니다.
 */
class EmailRejectedException(
    val errorCode: String,
    val byRecipient: Boolean = true,
    val statusCode: Int? = null,
    val awsRequestId: String? = null,
) : RuntimeException(errorCode)
