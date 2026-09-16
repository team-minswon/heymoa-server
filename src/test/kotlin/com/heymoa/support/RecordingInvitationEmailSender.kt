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

    @Volatile
    private var failNext: RuntimeException? = null

    /**
     * 다음 한 통만 실패시킨다. 한 통으로 끊는 이유는 실패 **뒤** 재배달까지 한 검사에서 보기
     * 때문이다 — 계속 실패시키면 되돌리는 줄이 또 필요하다.
     *
     * 이 자리가 `@SpykBean` 이었다. 목 하나가 컨텍스트 캐시 키를 갈라 스프링을 한 벌 더 띄웠다.
     */
    fun failNextSend(exception: RuntimeException) {
        failNext = exception
    }

    override fun send(email: InvitationEmail) {
        failNext?.let {
            failNext = null
            throw it
        }
        lastEmail = email
    }

    fun reset() {
        lastEmail = null
        failNext = null
    }
}

@TestConfiguration
class RecordingInvitationEmailSenderConfig {
    @Bean
    @Primary
    fun recordingInvitationEmailSender(): RecordingInvitationEmailSender = RecordingInvitationEmailSender()
}
