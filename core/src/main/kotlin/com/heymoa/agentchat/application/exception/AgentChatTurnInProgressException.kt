package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class AgentChatTurnInProgressException(val activeTurnId: String?) : BaseException("이미 답변을 만들고 있습니다.")
