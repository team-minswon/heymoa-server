package com.heymoa.workspace.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 삭제·나가기 확인으로 받은 워크스페이스 이름이 지금 이름과 다르다(PRO-69). 앞뒤 공백만 걷고 정확히 비교한다 — 그사이 이름이 바뀌어도
 * 거절한다. 화면을 거치지 않은 요청도 막는다.
 */
class WorkspaceNameMismatchException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
