package com.heymoa.common.presentation.api.response

import com.heymoa.note.domain.NoteShareMail
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode

enum class AppErrorType(val status: HttpStatus, val message: String) {
    // common
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 리소스입니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내 오류가 발생했습니다."),

    // 범용. 우리 코드가 아니라 Spring 이나 DB 계층이 상태를 정한 경우에 쓴다. 화면이 갈라
    // 처리해야 하는 실패는 아래 도메인별 코드로 나눈다 — 여기 것은 「다시 시도」나 「요청을
    // 고쳐라」 이상을 말하지 않는다
    CONFLICT(HttpStatus.CONFLICT, "요청이 현재 상태와 충돌합니다. 다시 읽은 뒤 시도해 주세요."),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "허용되지 않는 메서드입니다."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다."),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "요청이 너무 큽니다."),

    // auth
    // 401 + 전용 코드여야 web이 "죽은 토큰"과 "잘못된 요청"을 가릅니다. BAD_REQUEST로
    // 낙하하던 동안에는 회전 경쟁에서 진 재발급까지 쿠키 삭제를 유발했습니다 (APP-347).
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "세션이 만료되었습니다. 다시 로그인해 주세요."),
    DESKTOP_LOGIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "로그인 요청이 많습니다. 잠시 후 다시 시도해 주세요."),

    // user
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),

    // workspace
    WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스를 찾을 수 없습니다."),
    WORKSPACE_ACCESS_DENIED(HttpStatus.FORBIDDEN, "워크스페이스를 변경할 권한이 없습니다."),
    WORKSPACE_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스 멤버를 찾을 수 없습니다."),
    LAST_WORKSPACE_ADMIN(HttpStatus.CONFLICT, "워크스페이스에는 관리자가 최소 한 명 있어야 합니다."),
    ALREADY_WORKSPACE_MEMBER(HttpStatus.CONFLICT, "이미 워크스페이스 멤버입니다."),
    DUPLICATE_PENDING_INVITATION(HttpStatus.CONFLICT, "이미 대기 중인 초대가 있습니다."),
    INVITATION_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "지금은 초대를 보낼 수 없습니다. 잠시 후 다시 시도해 주세요."),
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."),
    INVITATION_NOT_PENDING(HttpStatus.CONFLICT, "이미 처리된 초대입니다."),
    INVITATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, "초대를 처리할 권한이 없습니다."),
    INVITATION_EXPIRED(HttpStatus.CONFLICT, "만료된 초대입니다."),
    INVITATION_EMAIL_MISMATCH(HttpStatus.FORBIDDEN, "초대 대상 이메일이 아닙니다."),
    WORKSPACE_GUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "임시 참여자를 찾을 수 없습니다."),

    // 연동이 회의를 잠그는 사이 그 사람이 다른 회의에 추가됐다. 다시 부르면 그 회의까지 잠근다
    CONCURRENT_GUEST_LINK(HttpStatus.CONFLICT, "연동 중에 회의가 바뀌었습니다. 다시 시도해 주세요."),

    // project
    PROJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다."),
    PROJECT_HAS_NOTES(HttpStatus.CONFLICT, "노트가 있는 프로젝트는 삭제할 수 없습니다."),
    PROJECT_KNOWLEDGE_CONFLICT(HttpStatus.CONFLICT, "프로젝트 승인 기준이 변경되었습니다. 다시 조회해 주세요."),
    PROJECT_KNOWLEDGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "승인 원본을 일관되게 읽을 수 없습니다."),

    // 전사 용어 사전(PRO-61). 둘 다 409 지만 화면이 하는 일이 다르다 — 한도는 「지우고 다시」, 중복은 「이미 워크스페이스에 있다」고 알린다
    TERM_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "용어를 더 추가할 수 없습니다. 쓰지 않는 용어를 지운 뒤 다시 시도해 주세요."),
    TERM_IN_WORKSPACE(HttpStatus.CONFLICT, "워크스페이스 용어 사전에 이미 있는 용어입니다."),

    // note
    NOTE_NOT_FOUND(HttpStatus.NOT_FOUND, "노트를 찾을 수 없습니다."),
    MEETING_IN_PROGRESS(HttpStatus.CONFLICT, "기록 중인 회의는 삭제할 수 없습니다."),
    NOTE_APPROVED(HttpStatus.CONFLICT, "승인이 끝난 회의는 삭제할 수 없습니다."),
    NOTE_ANALYZED(HttpStatus.CONFLICT, "분석이 끝난 회의는 삭제할 수 없습니다."),
    NOT_WORKSPACE_MEMBER(HttpStatus.BAD_REQUEST, "워크스페이스 멤버만 참여자로 등록할 수 있습니다."),

    // 전체 교체의 기준 목록이 지금과 다르다. 화면은 다시 읽어 내 변경만 얹고 한 번 더 보낸다 (APP-777)
    NOTE_PARTICIPANTS_CONFLICT(HttpStatus.CONFLICT, "참여자 목록이 그 사이 바뀌었습니다. 다시 읽은 뒤 저장해 주세요."),

    // diarization
    // 그 라벨이 이 회의의 화자 분리 결과에 없다. 부르는 사람의 참석 여부와는 무관하다
    SPEAKER_LABEL_NOT_FOUND(HttpStatus.NOT_FOUND, "그 화자를 찾을 수 없습니다."),

    // 연결 대상이 참여자가 아니다. 위와 가르는 이유는 **사용자가 할 일이 다르기 때문**이다
    // 「참여 기록이 이 회의 것이 아니다」와 「계정이 워크스페이스 멤버도 참여자도 아니다」를
    // 한 오류로 쓴다. 화면이 할 일이 같다 — 그 사람은 못 고르니 후보를 다시 읽는다
    PARTICIPANT_NOT_IN_NOTE(HttpStatus.UNPROCESSABLE_ENTITY, "이 회의의 화자로 지정할 수 없는 대상입니다."),
    DIARIZATION_NOT_MAPPED(HttpStatus.CONFLICT, "화자 분리가 아직 끝나지 않았습니다."),

    // 발화 단위 화자 지정(V41). **`SPEAKER_LABEL_NOT_FOUND` 와 가른다** — 저쪽은 「그 화자가
    // 없다」이고 이쪽은 「그 발화가 이 회의의 것이 아니다」라, 화면이 할 수 있는 일이 다르다
    TRANSCRIPT_SEGMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "그 발화를 찾을 수 없습니다."),
    SEGMENT_NOT_DIARIZED(HttpStatus.CONFLICT, "화자가 나뉘지 않은 발화입니다."),

    // transcription
    TRANSCRIPTION_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "전사 세션을 찾을 수 없습니다."),
    NOT_SESSION_OWNER(HttpStatus.FORBIDDEN, "이 녹음을 시작한 기기에서만 조작할 수 있습니다."),
    ACTIVE_TRANSCRIPTION_SESSION(HttpStatus.CONFLICT, "이미 진행 가능한 전사 세션이 있습니다."),

    // 위와 가른다. 녹음하던 기기가 끊겨 있을 뿐이고 곧 닫힌다 — 화면이 「잠시 뒤 다시」를 말한다
    RECORDER_DISCONNECTED(HttpStatus.CONFLICT, "녹음하던 기기와 연결이 끊겨 있습니다. 잠시 뒤 다시 시작해 주세요."),

    // analysis
    MEETING_ALREADY_ENDED(HttpStatus.CONFLICT, "이미 종료된 회의입니다."),
    MEETING_NOT_STARTED(HttpStatus.CONFLICT, "아직 시작하지 않은 회의입니다."),
    MEETING_RECORDING(HttpStatus.CONFLICT, "기록 중인 회의는 중지한 뒤 종료할 수 있습니다."),
    MEETING_REVIEW_CONFLICT(HttpStatus.CONFLICT, "검토본이 변경되었습니다. 다시 읽은 뒤 저장해 주세요."),
    MEETING_REVIEW_CONFIRMED(HttpStatus.CONFLICT, "확정된 검토본은 고칠 수 없습니다."),
    MEETING_REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, "검토본 또는 항목을 찾을 수 없습니다."),
    MEETING_NOT_ENDED(HttpStatus.CONFLICT, "회의가 아직 종료되지 않았습니다."),
    ANALYSIS_JOB_NOT_FOUND(HttpStatus.NOT_FOUND, "분석 잡을 찾을 수 없습니다."),
    MEETING_ANALYSIS_REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "보관한 분석 요청을 찾을 수 없습니다."),
    PROJECT_ANALYSIS_REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "보관한 프로젝트 분석 요청을 찾을 수 없습니다."),
    MEETING_ANALYSIS_CONFLICT(HttpStatus.CONFLICT, "저장된 분석 요청 또는 결과와 일치하지 않습니다."),

    // integration
    INTEGRATION_NOT_FOUND(HttpStatus.NOT_FOUND, "연동을 찾을 수 없습니다."),
    OAUTH_REAUTH_REQUIRED(HttpStatus.CONFLICT, "연동 재인증이 필요합니다."),

    // agent delegation (APP-801). 없는 위임과 남의 위임을 가르지 않는다
    AGENT_DELEGATION_NOT_FOUND(HttpStatus.NOT_FOUND, "연결을 찾을 수 없습니다."),

    // 회의 결과 메일의 하루 발송 한도(Retry-After 없음). 기다려도 오늘은 안 풀립니다 — 에이전트는 재시도하지 않고 사용자에게 내일 보내라고 알립니다
    NOTE_RESULT_MAIL_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "오늘 보낼 수 있는 회의 결과 메일 한도에 도달했습니다. 내일 다시 시도해 주세요."),

    // 회의록 공유 메일. 화면이 어느 칸을 고치라고 할지 갈라야 해서 입력 오류를 코드별로 나눕니다. 상한 숫자는 도메인 상수가 원본입니다
    SHARE_MAIL_NOT_PDF(HttpStatus.BAD_REQUEST, "PDF 파일만 보낼 수 있습니다."),
    SHARE_MAIL_FILE_TOO_LARGE(
        HttpStatus.BAD_REQUEST,
        "첨부 파일은 ${NoteShareMail.MAX_FILE_BYTES / (1024 * 1024)}MB 이하여야 합니다.",
    ),
    SHARE_MAIL_TOO_MANY_RECIPIENTS(
        HttpStatus.BAD_REQUEST,
        "받는 사람은 한 번에 ${NoteShareMail.MAX_RECIPIENTS}명까지 지정할 수 있습니다.",
    ),
    SHARE_MAIL_INVALID_RECIPIENT(HttpStatus.BAD_REQUEST, "받는 사람 이메일 주소를 확인해 주세요."),
    SHARE_MAIL_MESSAGE_TOO_LONG(
        HttpStatus.BAD_REQUEST,
        "메시지는 ${NoteShareMail.MAX_MESSAGE_LENGTH}자까지 쓸 수 있습니다.",
    ),
    SHARE_MAIL_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "메일을 너무 자주 보냈습니다. 잠시 후 다시 시도해 주세요."),
    FEEDBACK_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "문의를 너무 자주 보냈습니다. 잠시 후 다시 시도해 주세요."),
    SHARE_MAIL_NOT_FOUND(HttpStatus.NOT_FOUND, "공유 메일을 찾을 수 없습니다."),

    // 외부 에이전트 요청 상한(APP-803). Retry-After 와 함께 나간다 — 에이전트는 그만큼 기다리면 된다
    AGENT_REQUEST_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."),

    // 외부 에이전트 OAuth 동의(APP-886). 없는·끝난·남의 인가 요청을 가르지 않는다. web 은 에이전트에서 다시 연결하라고 안내한다
    AGENT_OAUTH_REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "연결 요청을 찾을 수 없습니다. 에이전트에서 다시 연결해 주세요."),

    // ADMIN 이 외부 에이전트 연결을 끈 워크스페이스(APP-939). 개인 토큰 발급과 OAuth 허락이 같이 쓴다. 허락은 요청이 남아 다른 워크스페이스로 다시 고를 수 있다
    AGENT_ACCESS_DISABLED(HttpStatus.FORBIDDEN, "이 워크스페이스는 외부 에이전트 연결이 꺼져 있습니다."),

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
    AGENT_CHAT_AI_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "지금 요청이 많아 답을 시작하지 못했습니다. 잠시 뒤 다시 보내 주세요."),

    // 턴은 끝났고 스트림은 TTL 로 사라졌다. 답은 히스토리에 있으니 그것을 다시 읽으면 된다
    AGENT_CHAT_STREAM_GONE(HttpStatus.GONE, "스트림이 사라졌습니다. 히스토리를 다시 읽어 주세요."),
    APPROVAL_NOT_FOUND(HttpStatus.NOT_FOUND, "승인 요청을 찾을 수 없습니다."),
    NOT_APPROVAL_OWNER(HttpStatus.FORBIDDEN, "승인 권한이 없습니다."),

    // 에이전트 내부 쓰기의 승인이 없거나 맞지 않습니다. ai 는 다시 시도하지 않고 승인을 다시 받습니다
    AGENT_APPROVAL_INVALID(HttpStatus.FORBIDDEN, "승인되지 않은 쓰기입니다."),

    // 에이전트 내부 경로의 대상이 대화 워크스페이스 밖이거나 카드 범위 밖이거나 없는 대상입니다. 카드 범위 밖일 때만 ai 가 그 카드를 붙여 달라고 안내합니다
    AGENT_SCOPE_DENIED(HttpStatus.FORBIDDEN, "대화에 붙인 카드 범위 밖의 대상입니다."),

    // 실시간 맥락 분류 (PRO-33)
    CONTEXT_SNAPSHOT_RANGE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "문맥 구간이 올바르지 않습니다."),
    CONTEXT_APPLY_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "적용할 수 없는 요청입니다."),
    CONTEXT_RUN_KEY_NOTE_MISMATCH(HttpStatus.CONFLICT, "다른 회의의 실행 키입니다."),
    CONTEXT_RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "분석 실행을 찾을 수 없습니다."),
    ;

    companion object {
        /**
         * Spring 이 상태를 정한 예외(`ErrorResponse`)를 봉투로 옮길 때 쓴다. 같은 상태의 범용 코드가
         * 있으면 그것, 없으면 4xx 는 `BAD_REQUEST`, 5xx 는 `INTERNAL_SERVER_ERROR` 다.
         */
        fun fromStatus(status: HttpStatusCode): AppErrorType = when (status.value()) {
            HttpStatus.NOT_FOUND.value() -> NOT_FOUND
            HttpStatus.UNAUTHORIZED.value() -> UNAUTHORIZED
            HttpStatus.FORBIDDEN.value() -> FORBIDDEN
            HttpStatus.CONFLICT.value() -> CONFLICT
            HttpStatus.METHOD_NOT_ALLOWED.value() -> METHOD_NOT_ALLOWED
            HttpStatus.UNSUPPORTED_MEDIA_TYPE.value() -> UNSUPPORTED_MEDIA_TYPE
            HttpStatus.PAYLOAD_TOO_LARGE.value() -> PAYLOAD_TOO_LARGE
            HttpStatus.SERVICE_UNAVAILABLE.value() -> SERVICE_UNAVAILABLE
            else -> if (status.is5xxServerError) INTERNAL_SERVER_ERROR else BAD_REQUEST
        }
    }
}
