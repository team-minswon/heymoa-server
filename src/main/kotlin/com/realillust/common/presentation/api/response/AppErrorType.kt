package com.realillust.common.presentation.api.response

import org.springframework.http.HttpStatus

enum class AppErrorType(val status: HttpStatus, val message: String) {
    // common
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 리소스입니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내 오류가 발생했습니다."),

    // user
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 사용자입니다."),

    // auth
    ACCESS_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "액세스 토큰이 만료되었습니다."),
    INVALID_ACCESS_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 액세스 토큰입니다."),
    REFRESH_TOKEN_MISSING(HttpStatus.UNAUTHORIZED, "리프레시 토큰이 없습니다."),
    REFRESH_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "리프레시 토큰이 만료되었습니다."),
    REFRESH_TOKEN_REVOKED(HttpStatus.UNAUTHORIZED, "리프레시 토큰이 폐기되었습니다."),

    // onboarding
    ONBOARDING_ALREADY_COMPLETED(HttpStatus.CONFLICT, "이미 온보딩을 완료했습니다."),
    ONBOARDING_REQUIRED(HttpStatus.FORBIDDEN, "온보딩을 완료한 뒤 사용할 수 있습니다."),

    // api key
    API_KEY_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 API key입니다."),
    API_KEY_INVALID_NAME(HttpStatus.BAD_REQUEST, "API key 이름이 올바르지 않습니다."),
    API_KEY_AUTHENTICATION_FAILED(HttpStatus.UNAUTHORIZED, "유효하지 않은 API key입니다."),

    // analysis
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "요청 한도를 초과했습니다."),
    QUOTA_EXCEEDED(HttpStatus.PAYMENT_REQUIRED, "월간 사용량 한도를 초과했습니다."),
    ANALYSIS_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 analysis입니다."),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "동일한 멱등성 키로 다른 요청이 이미 처리되었습니다."),
    IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT, "동일한 멱등성 키의 요청이 현재 처리 중입니다."),
    IDEMPOTENCY_INVALID_KEY(HttpStatus.BAD_REQUEST, "멱등성 키가 올바르지 않습니다."),

    // webhook
    WEBHOOK_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 webhook입니다."),
}
