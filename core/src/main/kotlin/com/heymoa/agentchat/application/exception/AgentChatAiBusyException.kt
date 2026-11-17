package com.heymoa.agentchat.application.exception

class AgentChatAiBusyException(val retryAfterSeconds: Int) :
    RuntimeException("heymoa-ai 가 턴을 받지 않았습니다(자리 없음 · 내려가는 중).")
