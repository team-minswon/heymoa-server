package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 문의 답변을 등록할 수 있는 운영자 계정(APP-1398). 로그인 세션 사용자의 이메일이 [emails] 에 있어야 하고(대소문자 무시), 아니면
 * 답변 등록 API 는 404 로 존재를 숨긴다. 운영자 역할 체계가 없어 목록 하나로 둔다.
 */
@ConfigurationProperties("feedback.admin")
data class FeedbackAdminProperties(val emails: List<String> = listOf("team.minswon@gmail.com")) {
    fun allows(email: String): Boolean = emails.any { it.trim().equals(email, ignoreCase = true) }
}
