package com.heymoa.shared.application.email

import com.heymoa.shared.domain.MailKind

/** 한 통의 메일이 가진 공통 값입니다. 종류별 입력은 구현이 더합니다. 로그에는 [referenceId] 만 찍고 [to] 는 찍지 않습니다. */
interface EmailMessage {
    val kind: MailKind

    /** 로그에서 이 메일을 가리키는 id(초대 id, 결과 메일 id)입니다. */
    val referenceId: String

    val to: String

    /** 비우면 발신 주소로만 갑니다. */
    val replyTo: String? get() = null

    /** 보낸 사람 표시 이름입니다. 비우면 발신 주소만 나갑니다. 주소는 늘 설정의 발신 주소이고 이름만 바뀝니다. */
    val fromName: String? get() = null

    /** 비우면 첨부 없이 지금까지와 같은 형식으로 나갑니다. */
    val attachments: List<EmailAttachment> get() = emptyList()

    /**
     * SES 이벤트가 돌려주는 태그입니다. 있으면 구성 세트(`email.configuration-set`)를 붙여 전달·반송 이벤트를 받고, 이벤트를 이
     * 태그로 우리 행에 잇습니다. 값은 SES 규칙대로 영문·숫자·`_`·`-` 만 씁니다. 비우면 이벤트를 받지 않습니다.
     */
    val tags: Map<String, String> get() = emptyMap()
}

/** 메일에 붙는 파일 하나입니다. 파일 이름과 형식은 서버가 정한 값만 싣습니다 — 클라이언트가 보낸 이름을 쓰지 않습니다. */
class EmailAttachment(val fileName: String, val contentType: String, val content: ByteArray)
