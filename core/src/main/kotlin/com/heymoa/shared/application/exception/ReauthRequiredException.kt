package com.heymoa.shared.application.exception

import com.heymoa.shared.domain.BaseException

/** 되돌릴 수 없는 삭제에 최근 재로그인 증명이 없다 — 없거나, 만료됐거나, 다른 사람·작업의 것이거나, 이미 썼다(APP-1378). */
class ReauthRequiredException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
