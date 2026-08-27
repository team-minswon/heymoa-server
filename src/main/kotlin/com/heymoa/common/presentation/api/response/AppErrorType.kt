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
    // 401 + 전용 코드여야 web이 "죽은 토큰"과 "잘못된 요청"을 가릅니다. BAD_REQUEST로
    // 낙하하던 동안에는 회전 경쟁에서 진 재발급까지 쿠키 삭제를 유발했습니다 (APP-347).
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "세션이 만료되었습니다. 다시 로그인해 주세요."),

    // user
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),

    // workspace
    WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스를 찾을 수 없습니다."),
    WORKSPACE_ACCESS_DENIED(HttpStatus.FORBIDDEN, "워크스페이스를 변경할 권한이 없습니다."),
    WORKSPACE_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스 멤버를 찾을 수 없습니다."),
    LAST_WORKSPACE_ADMIN(HttpStatus.CONFLICT, "워크스페이스에는 관리자가 최소 한 명 있어야 합니다."),
    ALREADY_WORKSPACE_MEMBER(HttpStatus.CONFLICT, "이미 워크스페이스 멤버입니다."),
    DUPLICATE_PENDING_INVITATION(HttpStatus.CONFLICT, "이미 대기 중인 초대가 있습니다."),
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."),
    INVITATION_NOT_PENDING(HttpStatus.CONFLICT, "이미 처리된 초대입니다."),
    INVITATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, "초대를 처리할 권한이 없습니다."),
    INVITATION_EXPIRED(HttpStatus.CONFLICT, "만료된 초대입니다."),
    INVITATION_EMAIL_MISMATCH(HttpStatus.FORBIDDEN, "초대 대상 이메일이 아닙니다."),

    // project
    PROJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다."),
    PROJECT_HAS_NOTES(HttpStatus.CONFLICT, "노트가 있는 프로젝트는 삭제할 수 없습니다."),

    // note
    NOTE_NOT_FOUND(HttpStatus.NOT_FOUND, "노트를 찾을 수 없습니다."),
    NOT_MEETING_STARTER(HttpStatus.FORBIDDEN, "회의 시작자만 조작할 수 있습니다."),
    MEETING_IN_PROGRESS(HttpStatus.CONFLICT, "기록 중인 회의는 삭제할 수 없습니다."),
    NOT_WORKSPACE_MEMBER(HttpStatus.BAD_REQUEST, "워크스페이스 멤버만 참여자로 등록할 수 있습니다."),

    // diarization
    // 부른 사람이 참석자가 아니다. 회의에 없던 사람은 대표 발화를 봐도 짐작할 근거가 없다
    NOT_NOTE_PARTICIPANT(HttpStatus.FORBIDDEN, "회의 참석자만 화자를 확인할 수 있습니다."),
    SPEAKER_LABEL_NOT_FOUND(HttpStatus.NOT_FOUND, "그 화자를 찾을 수 없습니다."),

    // 연결 대상이 참여자가 아니다. 위와 가르는 이유는 **사용자가 할 일이 다르기 때문**이다
    PARTICIPANT_NOT_IN_NOTE(HttpStatus.UNPROCESSABLE_ENTITY, "이 회의의 참석자가 아닙니다."),
    DIARIZATION_NOT_MAPPED(HttpStatus.CONFLICT, "화자 분리가 아직 끝나지 않았습니다."),

    // transcription
    TRANSCRIPTION_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "전사 세션을 찾을 수 없습니다."),
    ACTIVE_TRANSCRIPTION_SESSION(HttpStatus.CONFLICT, "이미 진행 가능한 전사 세션이 있습니다."),

    // analysis
    MEETING_ALREADY_ENDED(HttpStatus.CONFLICT, "이미 종료된 회의입니다."),
    MEETING_NOT_STARTED(HttpStatus.CONFLICT, "아직 시작하지 않은 회의입니다."),
    MEETING_NOT_ENDED(HttpStatus.CONFLICT, "회의가 아직 종료되지 않았습니다."),
    ANALYSIS_IN_PROGRESS(HttpStatus.CONFLICT, "이미 진행 중인 분석이 있습니다."),
    ANALYSIS_JOB_NOT_FOUND(HttpStatus.NOT_FOUND, "분석 잡을 찾을 수 없습니다."),

    // integration
    INTEGRATION_NOT_FOUND(HttpStatus.NOT_FOUND, "연동을 찾을 수 없습니다."),
    OAUTH_REAUTH_REQUIRED(HttpStatus.CONFLICT, "연동 재인증이 필요합니다."),

    // notification
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "알림을 찾을 수 없습니다."),

    // agent chat
    AGENT_CHAT_NOT_FOUND(HttpStatus.NOT_FOUND, "채팅 세션을 찾을 수 없습니다."),

    // 없는 id 와 남의 워크스페이스 id 를 **같은 값으로 접는다.** 갈라 답하면 존재가 샌다 —
    // 어느 id 가 빠졌는지는 이 문구에도 로그에도 안 싣는다.
    SCOPE_OUT_OF_WORKSPACE(HttpStatus.BAD_REQUEST, "이 워크스페이스에서 찾을 수 없는 범위가 있습니다."),
    AGENT_CHAT_TURN_IN_PROGRESS(HttpStatus.CONFLICT, "이미 답변을 만들고 있습니다."),
    AGENT_CHAT_TURN_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 턴을 찾을 수 없습니다."),
    AGENT_CHAT_CAPACITY_EXCEEDED(HttpStatus.SERVICE_UNAVAILABLE, "지금은 연결이 많아 스트림을 열 수 없습니다."),
    APPROVAL_NOT_FOUND(HttpStatus.NOT_FOUND, "승인 요청을 찾을 수 없습니다."),
    NOT_APPROVAL_OWNER(HttpStatus.FORBIDDEN, "승인 권한이 없습니다."),

    // 실시간 맥락 분류 (PRO-33)
    CONTEXT_SNAPSHOT_RANGE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "문맥 구간이 올바르지 않습니다."),
    CONTEXT_SNAPSHOT_STALE(HttpStatus.CONFLICT, "분석 입력이 최신이 아닙니다."),
    CONTEXT_APPLY_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "적용할 수 없는 요청입니다."),
    CONTEXT_RUN_KEY_PAYLOAD_MISMATCH(HttpStatus.CONFLICT, "같은 실행 키에 다른 요청이 왔습니다."),
    CONTEXT_RUN_KEY_NOTE_MISMATCH(HttpStatus.CONFLICT, "다른 회의의 실행 키입니다."),
    CONTEXT_RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "분석 실행을 찾을 수 없습니다."),
}
