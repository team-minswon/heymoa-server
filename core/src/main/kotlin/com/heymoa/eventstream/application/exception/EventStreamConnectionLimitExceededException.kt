package com.heymoa.eventstream.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 이 사용자의 이벤트 스트림 연결 수가 상한에 닿았다 (APP-1331). **새 연결만 거절하고 기존 연결은 밀어내지 않는다** — 그 탭은
 * 지금 간격의 폴링으로 돈다. 인스턴스 상한과 달리 기다려도 풀리지 않으므로 `Retry-After` 를 싣지 않는다.
 */
class EventStreamConnectionLimitExceededException : BaseException("이벤트 스트림 연결이 너무 많습니다.")
