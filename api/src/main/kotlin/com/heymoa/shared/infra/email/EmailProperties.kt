package com.heymoa.shared.infra.email

import org.springframework.boot.context.properties.ConfigurationProperties

/** 모든 메일의 발송 설정입니다. 배포 환경변수 이름(`INVITATION_EMAIL_ENABLED`)은 `application.yml` 이 그대로 잇습니다. */
@ConfigurationProperties(prefix = "email")
data class EmailProperties(
    val enabled: Boolean = false,
    val from: String = "no-reply@heymoa.app",
    val region: String = "ap-northeast-2",
    /** 태그가 있는 메일에 붙이는 SES 구성 세트입니다. 이 세트의 이벤트 대상이 SNS → SQS 로 전달·반송을 보냅니다. 비우면 붙이지 않습니다. */
    val configurationSet: String? = null,
)
