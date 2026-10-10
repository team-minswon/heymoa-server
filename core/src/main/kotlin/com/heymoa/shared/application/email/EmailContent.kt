package com.heymoa.shared.application.email

import com.heymoa.shared.domain.MailKind

/** [kind] 한 종류의 [EmailMessage] 를 제목과 본문으로 그립니다. */
interface EmailContent {
    val kind: MailKind

    fun render(email: EmailMessage): RenderedEmail
}
