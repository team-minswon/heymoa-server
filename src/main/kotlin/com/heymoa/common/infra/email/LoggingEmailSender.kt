package com.heymoa.common.infra.email

import com.heymoa.common.application.email.EmailMessage
import com.heymoa.common.application.email.SendEmailHandler
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/** 로컬·테스트 기본값 — 발송 대신 로그만 남긴다. 원문(수신자·이름·본문)과 토큰 링크는 찍지 않는다. */
@Component
@ConditionalOnProperty("invitation.email.enabled", havingValue = "false", matchIfMissing = true)
class LoggingEmailSender : SendEmailHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(email: EmailMessage) {
        log.info("이메일 발송 건너뜀: kind={}, referenceId={}, reason=sender_disabled", email.kind, email.referenceId)
    }
}
