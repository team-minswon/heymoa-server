package com.heymoa.agentchat.application.exception

/**
 * 재개에 ai 가 `404` 를 줬다 — 멈춰 선 자리가 이 승인이 아니다. 호출부가 claim 을 되돌리고
 * `APPROVAL_NOT_FOUND` 로 접는다. 내부 신호라 [com.heymoa.common.domain.BaseException] 이 아니다.
 */
class AgentChatUpstreamRejectedException : RuntimeException("heymoa-ai 가 멈춰 선 자리가 이 승인이 아닙니다.")
