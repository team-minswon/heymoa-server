package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 에이전트 내부 경로의 대상이 그 턴에 붙인 카드 범위 밖입니다. ai 는 그 회의나 프로젝트 카드를 대화에 붙여 달라고 안내합니다.
 * 범위 밖 자원의 존재를 드러내지 않으려고 메시지에 id·제목을 싣지 않습니다.
 */
class AgentScopeDeniedException : BaseException("대화에 붙인 카드 범위 밖의 대상입니다.")
