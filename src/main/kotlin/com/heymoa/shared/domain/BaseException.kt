package com.heymoa.shared.domain

abstract class BaseException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause) {
    /**
     * 이 예외를 로그에 남길 때 스택트레이스가 필요한가.
     *
     * 기본은 `false`입니다. 업무 예외는 대부분 `AppErrorType`으로 매핑되는 **예상된 4xx**라
     * 메시지와 요청 맥락(MDC의 requestId·IP)이면 원인을 좁힐 수 있고, 스택을 남기면 정상
     * 흐름인 403·404·409가 로그를 채웁니다.
     *
     * `cause` 유무로는 가를 수 없습니다 — 동시 초대 충돌처럼 **정상 409인데 DB 제약 위반을
     * cause로 안고 오는** 경우가 있고, 반대로 외부 연동 장애는 그 cause가 유일한 단서입니다.
     * 그래서 예외 자신이 선언합니다. 외부 의존(HTTP·소켓 등)이 실패해 감싸 올린 예외만
     * `true`로 덮어씁니다.
     */
    open val logsStackTrace: Boolean get() = false
}
