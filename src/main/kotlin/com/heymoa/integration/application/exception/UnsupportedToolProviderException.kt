package com.heymoa.integration.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 경로에 우리가 모르는 provider 이름이 왔습니다. **사용자가 보낸 값이라 `require` 가 아닙니다** —
 * `require` 는 프로그래밍 오류 전용이고 그것이 터지면 500 입니다(rule `exception-handling`).
 *
 * 어느 값이 틀렸는지는 응답에 안 싣습니다. 아는 provider 목록을 되비추는 셈이 됩니다.
 */
class UnsupportedToolProviderException : BaseException("지원하지 않는 연동 provider입니다.")
