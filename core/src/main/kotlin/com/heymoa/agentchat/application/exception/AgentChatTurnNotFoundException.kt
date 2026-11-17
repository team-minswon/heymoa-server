package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class AgentChatTurnNotFoundException : BaseException("요청한 턴을 찾을 수 없습니다.")
