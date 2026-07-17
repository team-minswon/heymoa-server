package com.heymoa.common.presentation.api.response

import org.springframework.http.HttpStatus

enum class AppErrorType(val status: HttpStatus, val message: String) {
    // common
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 리소스입니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내 오류가 발생했습니다."),

    // auth
    GOOGLE_EMAIL_NOT_VERIFIED(HttpStatus.UNAUTHORIZED, "Google 이메일 확인이 필요합니다."),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 가입된 이메일입니다."),
    SIGNUP_TICKET_REQUIRED(HttpStatus.UNAUTHORIZED, "가입 티켓이 필요합니다."),
    INVALID_SIGNUP_TICKET(HttpStatus.UNAUTHORIZED, "가입 티켓이 유효하지 않습니다."),
    SIGNUP_TICKET_EXPIRED(HttpStatus.GONE, "가입 티켓이 만료되었습니다."),
    SIGNUP_TICKET_ALREADY_CONSUMED(HttpStatus.CONFLICT, "이미 사용된 가입 티켓입니다."),
    SIGNUP_CONFLICT(HttpStatus.CONFLICT, "가입 요청이 충돌했습니다."),

    // user
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),

    // workspace
    WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스를 찾을 수 없습니다."),
    WORKSPACE_ACCESS_DENIED(HttpStatus.FORBIDDEN, "워크스페이스를 변경할 권한이 없습니다."),

    // project
    PROJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다."),
    PROJECT_HAS_NOTES(HttpStatus.CONFLICT, "노트가 있는 프로젝트는 삭제할 수 없습니다."),

    // note
    NOTE_NOT_FOUND(HttpStatus.NOT_FOUND, "노트를 찾을 수 없습니다."),

    // transcription
    TRANSCRIPTION_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "전사 세션을 찾을 수 없습니다."),
    ACTIVE_TRANSCRIPTION_SESSION(HttpStatus.CONFLICT, "이미 진행 가능한 전사 세션이 있습니다."),
}
