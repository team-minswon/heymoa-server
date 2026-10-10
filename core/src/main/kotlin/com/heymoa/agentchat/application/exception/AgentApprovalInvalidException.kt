package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 에이전트 내부 쓰기의 승인이 없거나 쓰기를 허락하지 않습니다 — 없는 승인, 거절된 승인, 다른 사람의 승인,
 * 끝난 턴의 승인, 이 경로와 짝이 아닌 도구의 승인. ai 는 이것을 재시도하지 않고 사용자에게 다시 승인을 받습니다.
 */
class AgentApprovalInvalidException : BaseException("승인되지 않은 쓰기입니다.")
