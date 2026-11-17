package com.heymoa.shared.infra.email

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailSendPort
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty("email.enabled", havingValue = "false", matchIfMissing = true)
class LoggingEmailSender : EmailSendPort {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(email: EmailMessage) {
        log.info(
            "이메일 발송 건너뜀: kind={}, referenceId={}, attachmentCount={}, reason=sender_disabled",
            email.kind,
            email.referenceId,
            email.attachments.size,
        )
    }
}
