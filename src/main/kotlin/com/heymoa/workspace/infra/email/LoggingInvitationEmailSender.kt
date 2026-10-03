package com.heymoa.workspace.infra.email

import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.application.SendInvitationEmailHandler
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/** 로컬·테스트 기본값 — 발송 대신 로그만 남긴다. 원문(수신자·이름)과 토큰 링크는 찍지 않는다. */
@Component
@ConditionalOnProperty("invitation.email.enabled", havingValue = "false", matchIfMissing = true)
class LoggingInvitationEmailSender : SendInvitationEmailHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(email: InvitationEmail) {
        log.info("초대 이메일 발송 건너뜀: invitationId={}, reason=SENDER_DISABLED", email.invitationId)
    }
}
