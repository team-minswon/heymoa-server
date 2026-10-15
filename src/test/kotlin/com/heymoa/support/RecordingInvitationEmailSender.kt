package com.heymoa.support

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.workspace.application.InvitationEmail
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 발송을 가로채 마지막 이메일을 기록한다 — IT가 발송 이벤트를 검증하고,
 * E2E가 acceptUrl에서 토큰 원본을 꺼내는 유일한 통로다(원본은 DB에 없다).
 */
class RecordingInvitationEmailSender : EmailSendPort {
    // 발송 스레드가 쓰고 테스트 스레드가 폴링한다 — 가시성 보장
    @Volatile
    var lastEmail: InvitationEmail? = null
        private set

    /** 받은 메일 전부. 같은 수신자에게 다시 나갔는지 셉니다. */
    val sent = CopyOnWriteArrayList<EmailMessage>()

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

    @Volatile
    private var beforeNext: (() -> Unit)? = null

    /** 다음 한 통을 보내기 직전에 [hook] 을 부릅니다. 동시 소비 검사가 첫 발송을 붙들어 두는 자리입니다. */
    fun beforeNextSend(hook: () -> Unit) {
        beforeNext = hook
    }

    /** SES 가 붙일 메시지 id 대신입니다. 보낸 순서대로 `recorded-1`, `recorded-2` … 입니다. */
    override fun send(email: EmailMessage): String {
        beforeNext?.let {
            beforeNext = null
            it()
        }
        failNext?.let {
            failNext = null
            throw it
        }
        if (email is InvitationEmail) lastEmail = email
        sent += email
        return "recorded-${sent.size}"
    }

    fun reset() {
        lastEmail = null
        sent.clear()
        failNext = null
        beforeNext = null
    }
}

@TestConfiguration
class RecordingInvitationEmailSenderConfig {
    @Bean
    @Primary
    fun recordingInvitationEmailSender(): RecordingInvitationEmailSender = RecordingInvitationEmailSender()
}
