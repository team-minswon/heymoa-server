package com.heymoa.support

import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.application.SendInvitationEmailHandler
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/**
 * 발송을 가로채 마지막 이메일을 기록한다 — IT가 발송 이벤트를 검증하고,
 * E2E가 acceptUrl에서 토큰 원본을 꺼내는 유일한 통로다(원본은 DB에 없다).
 */
class RecordingInvitationEmailSender : SendInvitationEmailHandler {
    // 발송 스레드가 쓰고 테스트 스레드가 폴링한다 — 가시성 보장
    @Volatile
    var lastEmail: InvitationEmail? = null
        private set

    override fun send(email: InvitationEmail) {
        lastEmail = email
    }

    fun reset() {
        lastEmail = null
    }
}

@TestConfiguration
class RecordingInvitationEmailSenderConfig {
    @Bean
    @Primary
    fun recordingInvitationEmailSender(): RecordingInvitationEmailSender = RecordingInvitationEmailSender()
}
