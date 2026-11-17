package com.heymoa.shared.application.email

import com.heymoa.shared.domain.MailKind

interface EmailContent {
    val kind: MailKind

    fun render(email: EmailMessage): RenderedEmail
}
