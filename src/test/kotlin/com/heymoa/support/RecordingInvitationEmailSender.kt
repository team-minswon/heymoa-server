package com.heymoa.support

import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.workspace.application.InvitationEmail
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.CopyOnWriteArrayList

class RecordingInvitationEmailSender : EmailSendPort {
    @Volatile
    var lastEmail: InvitationEmail? = null
        private set

    val sent = CopyOnWriteArrayList<EmailMessage>()

    @Volatile
    private var failNext: RuntimeException? = null

    fun failNextSend(exception: RuntimeException) {
        failNext = exception
    }

    @Volatile
    private var beforeNext: (() -> Unit)? = null

    fun beforeNextSend(hook: () -> Unit) {
        beforeNext = hook
    }

    override fun send(email: EmailMessage) {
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
