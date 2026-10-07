package com.heymoa.agentdelegation.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 워크스페이스 ADMIN 이 외부 에이전트 연결을 꺼 둔 워크스페이스로 위임을 만들려 했다(APP-939). 멤버 확인 뒤에만 던진다 —
 * 멤버가 아닌 사람에게는 워크스페이스가 없는 것과 같고, 그 설정도 드러나지 않는다.
 */
class AgentAccessDisabledException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
