package com.heymoa.project.application.exception

import com.heymoa.shared.domain.BaseException

/** 프로젝트 사전에 더하려는 용어가 이미 워크스페이스 사전에 있다. 워크스페이스 용어는 모든 프로젝트에 이미 실린다. */
class TermInWorkspaceException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
