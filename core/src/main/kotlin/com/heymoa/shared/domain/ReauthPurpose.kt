package com.heymoa.shared.domain

/**
 * 재로그인 증명이 묶이는 작업(PRO-69, APP-1378). 증명은 발급받은 사용자와 이 작업에만 쓰인다 — 탈퇴용 증명으로 워크스페이스를
 * 지우지 못한다. 요청 파라미터 `reauth` 의 값은 이 이름이다.
 */
enum class ReauthPurpose {
    ACCOUNT_DELETION,
    WORKSPACE_DELETION,
}
