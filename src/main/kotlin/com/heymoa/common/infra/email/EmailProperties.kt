package com.heymoa.common.infra.email

import org.springframework.boot.context.properties.ConfigurationProperties

/** 접두어 `invitation.email` 은 초대 메일 하나뿐이던 때의 이름이고, 배포 환경변수(`INVITATION_EMAIL_ENABLED`)가 걸려 있어 그대로 둔다. */
@ConfigurationProperties(prefix = "invitation.email")
data class EmailProperties(
    val enabled: Boolean = false,
    val from: String = "no-reply@heymoa.app",
    val region: String = "ap-northeast-2",
)
