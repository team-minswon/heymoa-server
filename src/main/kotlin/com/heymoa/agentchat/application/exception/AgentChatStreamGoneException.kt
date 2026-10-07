package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 턴은 끝났고 스트림은 TTL 로 사라졌다. 답은 이미 히스토리에 있다 — 화면은 `GET /messages` 를 다시 읽는다.
 * 도는 턴에는 안 난다. 키가 아직 없어도 열어 두고 기다린다.
 */
class AgentChatStreamGoneException : BaseException("스트림이 사라졌습니다. 히스토리를 다시 읽어 주세요.")
