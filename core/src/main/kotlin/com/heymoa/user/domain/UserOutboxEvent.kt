package com.heymoa.user.domain

/** user 가 아웃박스로 내보내는 이벤트(PRO-69). */
enum class UserOutboxEvent {
    /**
     * 탈퇴했다. 큐로 안 나간다 — 디스패처가 그 자리에서 남은 개인 데이터(세션·알림·설정·채팅 등)를 지우고 지운 채팅마다 ai 에
     * `CHAT_DELETED` 를 남긴다(APP-1382). 탈퇴 요청 트랜잭션이 이미 로그인 수단·이메일·사진을 지웠다.
     */
    USER_DELETED,
}
