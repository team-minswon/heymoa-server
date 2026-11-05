package com.heymoa.shared.application.email

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

/** 한 통의 메일이 가진 공통 값입니다. 종류별 입력은 구현이 더합니다. 로그에는 [referenceId] 만 찍고 [to] 는 찍지 않습니다. */
interface EmailMessage {
    val kind: MailKind

    /** 로그에서 이 메일을 가리키는 id(초대 id, 결과 메일 id)입니다. */
    val referenceId: String

    /**
     * 한 [referenceId] 가 여러 사람에게 나가는 메일(결과·공유)의 수신자 행 id 입니다. 로그가 `sesMessageId` 를 수신자와 잇습니다.
     * 주소가 아니라 행 id 라 로그에 남겨도 됩니다. 한 통짜리 메일은 비웁니다.
     */
    val recipientId: String? get() = null

    val to: String

    /** 제목·본문·푸터를 그리는 언어(APP-1509). 메일을 만드는 쪽이 [mailLanguage] 로 정한다. */
    val language: Language get() = Language.KO

    /** 비우면 발신 주소로만 갑니다. */
    val replyTo: String? get() = null

    /** 보낸 사람 표시 이름입니다. 비우면 발신 주소만 나갑니다. 주소는 늘 설정의 발신 주소이고 이름만 바뀝니다. */
    val fromName: String? get() = null

    /** 비우면 첨부 없이 지금까지와 같은 형식으로 나갑니다. */
    val attachments: List<EmailAttachment> get() = emptyList()

    /**
     * 메시지 헤더(이름 → 값). 선택 메일의 수신거부 원클릭 헤더(`UnsubscribeLinks.headers`, APP-1311)를 싣는다.
     * 비우면 헤더 없이 지금까지와 같은 요청이 나간다. SES 가 정하는 헤더(From·To·Subject 등)는 넣지 않는다.
     */
    val headers: Map<String, String> get() = emptyMap()
}

/**
 * 메일 한 통의 언어(APP-1509). 받는 사람의 계정 언어이고, 받는 사람이 계정이 없거나 고르지 않았으면 보낸 사람의 언어, 그것도 없으면
 * 한국어다. 시스템이 보내는 메일은 보낸 사람이 없다.
 */
fun mailLanguage(recipient: Language?, sender: Language? = null): Language = recipient ?: sender ?: Language.KO

/** 메일에 붙는 파일 하나입니다. 파일 이름과 형식은 서버가 정한 값만 싣습니다 — 클라이언트가 보낸 이름을 쓰지 않습니다. */
class EmailAttachment(val fileName: String, val contentType: String, val content: ByteArray)
