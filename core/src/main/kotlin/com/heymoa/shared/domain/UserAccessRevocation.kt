package com.heymoa.shared.domain

/**
 * 탈퇴한 사용자의 실시간 연결을 모든 인스턴스에서 닫게 하는 Valkey 채널(PRO-69, APP-1378). 본문은 사용자 id 하나다. 발행은 api
 * 모듈의 접근 차단 어댑터, 구독은 api(SSE)와 realtime(WebSocket)이 각자 한다 — 둘이 서로를 모르므로 이름을 여기 둔다.
 */
object UserAccessRevocation {
    const val CHANNEL = "heymoa:auth:revoked"
}
