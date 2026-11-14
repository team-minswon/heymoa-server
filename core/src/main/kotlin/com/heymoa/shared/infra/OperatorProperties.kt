package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 서비스 운영자 계정(APP-1615). 로그인 세션 사용자의 `users.email` 이 [emails] 에 있으면 운영자다(대소문자·앞뒤 공백 무시). 비면 아무도
 * 운영자가 아니다. 판정은 `OperatorAccessHandler` 한 곳이 한다. 역할 체계가 없어 목록 하나로 둔다.
 */
@ConfigurationProperties("operator")
data class OperatorProperties(val emails: Collection<String> = listOf("team.minswon@gmail.com"))
