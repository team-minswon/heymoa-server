package com.heymoa.shared.application.email

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

interface EmailMessage {
    val kind: MailKind

    val referenceId: String

    val recipientId: String? get() = null

    val to: String

    val language: Language get() = Language.KO

    val replyTo: String? get() = null

    val fromName: String? get() = null

    val attachments: List<EmailAttachment> get() = emptyList()

    /** 메시지 헤더(이름 → 값)입니다. SES 가 정하는 헤더(From·To·Subject 등)는 넣지 않습니다. */
    val headers: Map<String, String> get() = emptyMap()
}

fun mailLanguage(recipient: Language?, sender: Language? = null): Language = recipient ?: sender ?: Language.KO

class EmailAttachment(val fileName: String, val contentType: String, val content: ByteArray)
