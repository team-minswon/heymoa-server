package com.heymoa.shared.domain

/**
 * 사용자가 고른 화면 언어(PRO-65). 계정(`users.language`)과 데스크톱 로그인 흐름(`desktop_auth_flows.language`)이 쓴다.
 * 계약·DB 값은 [code] 다. 값이 없으면(null) 고르지 않은 것이고, 서버가 그릴 때는 한국어다.
 */
enum class Language(val code: String) {
    KO("ko"),
    EN("en"),
    ;

    companion object {
        /** 저장된 값이나 검증을 지난 요청 값을 옮긴다. 모르는 값은 프로그래밍 오류다. */
        fun of(code: String): Language = requireNotNull(entries.firstOrNull { it.code == code }) { "모르는 언어: $code" }

        /** 요청 DTO 의 `@Pattern` 이 쓰는 정규식. 값 집합이 한 곳에서 나온다. */
        const val PATTERN = "ko|en"
    }
}
