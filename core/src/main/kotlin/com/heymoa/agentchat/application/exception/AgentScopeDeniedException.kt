package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

class AgentScopeDeniedException : BaseException("대화에 붙인 카드 범위 밖의 대상입니다.")
