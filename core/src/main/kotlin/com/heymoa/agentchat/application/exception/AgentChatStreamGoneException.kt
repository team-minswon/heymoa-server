package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class AgentChatStreamGoneException : BaseException("스트림이 사라졌습니다. 히스토리를 다시 읽어 주세요.")
