package com.heymoa.shared.infra.email

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailSendPort
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * 로컬·테스트 기본값입니다 — 발송 대신 로그만 남깁니다. 원문(수신자·이름·본문)과 토큰 링크는 찍지 않습니다. 첨부는 이름도
 * 회의명을 담고 있어 개수만 남깁니다.
 */
@Component
@ConditionalOnProperty("email.enabled", havingValue = "false", matchIfMissing = true)
class LoggingEmailSender : EmailSendPort {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(email: EmailMessage): String? {
        log.info(
            "이메일 발송 건너뜀: kind={}, referenceId={}, attachmentCount={}, reason=sender_disabled",
            email.kind,
            email.referenceId,
            email.attachments.size,
        )
        return null
    }
}
