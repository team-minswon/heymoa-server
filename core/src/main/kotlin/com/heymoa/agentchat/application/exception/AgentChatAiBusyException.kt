package com.heymoa.agentchat.application.exception

/**
 * heymoa-ai 태스크 하나가 턴을 시작하기 전에 거절했다 — 동시 턴 자리가 다 찼거나(429 `CAPACITY`)
 * 내려가는 중이다(503 `DRAINING`).
 *
 * [AgentChatDispatchException] 과 가른다. 그쪽은 차단기가 실패로 세는데, 이것은 상대가 아픈 것이
 * 아니라 바쁘거나 비키는 중이다 — 세면 몰릴 때 · 배포할 때마다 회로가 열려 30초 동안 전원이 실패한다.
 */
class AgentChatAiBusyException(val retryAfterSeconds: Int) :
    RuntimeException("heymoa-ai 가 턴을 받지 않았습니다(자리 없음 · 내려가는 중).")
