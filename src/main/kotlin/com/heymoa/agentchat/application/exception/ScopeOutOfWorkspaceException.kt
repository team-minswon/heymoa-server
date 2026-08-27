package com.heymoa.agentchat.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 스코프에 이 워크스페이스 밖의 회의록·프로젝트가 섞였다.
 *
 * **없는 id와 남의 id를 가르지 않는다** — 갈라 답하면 남의 워크스페이스를 훑을 수 있다.
 * 그래서 메시지에도 어느 id가 문제인지 싣지 않는다.
 */
class ScopeOutOfWorkspaceException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
