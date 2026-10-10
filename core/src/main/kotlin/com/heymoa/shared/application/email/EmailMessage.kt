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
}
