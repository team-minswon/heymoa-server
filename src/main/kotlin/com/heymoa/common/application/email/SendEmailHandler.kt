package com.heymoa.common.application.email

/** 나가는 메일의 종류. 발송 로그와 지표의 `kind` 이고, 종류마다 본문을 그리는 [EmailContent] 가 하나 있다. */
enum class MailKind {
    INVITATION,
    NOTE_RESULT,
}

/** 한 통의 메일이 가진 공통 값. 종류별 입력은 구현이 더한다. 로그에는 [referenceId] 만 찍고 [to] 는 안 찍는다. */
interface EmailMessage {
    val kind: MailKind

    /** 로그에서 이 메일을 가리키는 id(초대 id, 결과 메일 id). */
    val referenceId: String

    val to: String

    /** 비우면 발신 주소로만 간다. */
    val replyTo: String? get() = null
}

class RenderedEmail(val subject: String, val html: String?, val text: String)

/** [kind] 한 종류의 [EmailMessage] 를 제목과 본문으로 그린다. */
interface EmailContent {
    val kind: MailKind

    fun render(email: EmailMessage): RenderedEmail
}

interface SendEmailHandler {
    fun send(email: EmailMessage)
}
