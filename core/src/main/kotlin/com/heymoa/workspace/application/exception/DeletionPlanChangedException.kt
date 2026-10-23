package com.heymoa.workspace.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 탈퇴 화면이 보낸 워크스페이스별 선택이 지금 상태와 맞지 않는다(PRO-69) — 공동 관리자가 먼저 나가 내가 유일한 관리자가 됐거나,
 * 넘겨받을 사람이 그사이 나갔거나, 처리 목록에 없는 워크스페이스다. 화면은 처리 목록을 다시 읽어 다시 고르게 한다.
 */
class DeletionPlanChangedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
