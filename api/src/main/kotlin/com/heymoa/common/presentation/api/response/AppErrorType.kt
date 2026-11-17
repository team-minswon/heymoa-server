package com.heymoa.common.presentation.api.response

import com.heymoa.common.presentation.api.ApiLocaleResolver
import com.heymoa.note.domain.NoteShareMail
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import java.util.Locale

enum class AppErrorType(val status: HttpStatus, val message: String, val messageEn: String) {
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "잘못된 요청입니다.", "This request isn't valid."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 내용을 찾을 수 없습니다.", "We couldn't find what you're looking for."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다.", "Please sign in to continue."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다.", "You don't have permission to do this."),
    INTERNAL_SERVER_ERROR(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "서버 내 오류가 발생했습니다.",
        "Something went wrong on our end. Please try again.",
    ),

    CONFLICT(
        HttpStatus.CONFLICT,
        "지금 상태에서는 처리할 수 없습니다. 새로 고친 뒤 다시 시도해 주세요.",
        "This can't be done right now. Refresh and try again.",
    ),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요.", "Please try again in a moment."),
    RATE_LIMITED(
        HttpStatus.TOO_MANY_REQUESTS,
        "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.",
        "Too many requests. Please try again in a moment.",
    ),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "허용되지 않는 메서드입니다.", "This method isn't allowed."),
    UNSUPPORTED_MEDIA_TYPE(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        "지원하지 않는 요청 형식입니다.",
        "This request format isn't supported.",
    ),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "요청이 너무 큽니다.", "This request is too large."),

    INVALID_REFRESH_TOKEN(
        HttpStatus.UNAUTHORIZED,
        "세션이 만료되었습니다. 다시 로그인해 주세요.",
        "Your session has expired. Please sign in again.",
    ),

    WORKSPACE_NAME_MISMATCH(
        HttpStatus.BAD_REQUEST,
        "워크스페이스 이름이 맞지 않습니다. 다시 입력해 주세요.",
        "The workspace name doesn't match. Please type it again.",
    ),

    RECORDING_IN_PROGRESS(
        HttpStatus.CONFLICT,
        "녹음 중인 회의가 있습니다. 녹음을 끝낸 뒤 다시 시도해 주세요.",
        "A meeting is still recording. Stop the recording and try again.",
    ),

    WITHDRAWAL_CONFIRMATION_MISMATCH(
        HttpStatus.BAD_REQUEST,
        "확인 문구가 맞지 않습니다. 회원 탈퇴라고 정확히 입력해 주세요.",
        "The confirmation text doesn't match. Please type it exactly.",
    ),

    DELETION_PLAN_CHANGED(
        HttpStatus.CONFLICT,
        "그사이 워크스페이스 상황이 바뀌었습니다. 목록을 다시 확인해 주세요.",
        "Your workspaces changed in the meantime. Please review them again.",
    ),

    CONSENT_VERSION_OUTDATED(
        HttpStatus.CONFLICT,
        "약관이 새로 바뀌었습니다. 다시 확인한 뒤 동의해 주세요.",
        "Our terms have been updated. Please review them and agree again.",
    ),

    WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스를 찾을 수 없습니다.", "We couldn't find this workspace."),
    WORKSPACE_ACCESS_DENIED(
        HttpStatus.FORBIDDEN,
        "워크스페이스를 변경할 권한이 없습니다.",
        "You don't have permission to change this workspace.",
    ),
    LAST_WORKSPACE_ADMIN(HttpStatus.CONFLICT, "워크스페이스에는 관리자가 최소 한 명 있어야 합니다.", "A workspace needs at least one admin."),
    ALREADY_WORKSPACE_MEMBER(HttpStatus.CONFLICT, "이미 워크스페이스 멤버입니다.", "Already a member of this workspace."),
    DUPLICATE_PENDING_INVITATION(HttpStatus.CONFLICT, "이미 대기 중인 초대가 있습니다.", "An invitation is already pending."),
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다.", "We couldn't find this invitation."),
    INVITATION_NOT_PENDING(HttpStatus.CONFLICT, "이미 처리된 초대입니다.", "This invitation has already been handled."),
    INVITATION_EXPIRED(HttpStatus.CONFLICT, "만료된 초대입니다.", "This invitation has expired."),
    INVITATION_EMAIL_MISMATCH(
        HttpStatus.FORBIDDEN,
        "초대 대상 이메일이 아닙니다.",
        "This invitation was sent to a different email address.",
    ),

    PROJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다.", "We couldn't find this project."),
    PROJECT_HAS_NOTES(HttpStatus.CONFLICT, "노트가 있는 프로젝트는 삭제할 수 없습니다.", "You can't delete a project that has notes."),
    PROJECT_KNOWLEDGE_CONFLICT(
        HttpStatus.CONFLICT,
        "프로젝트 승인 기준이 변경되었습니다. 다시 조회해 주세요.",
        "The project's approved content has changed. Please reload it.",
    ),

    TERM_LIMIT_EXCEEDED(
        HttpStatus.CONFLICT,
        "용어를 더 추가할 수 없습니다. 쓰지 않는 용어를 지운 뒤 다시 시도해 주세요.",
        "You can't add more terms. Delete ones you no longer use and try again.",
    ),

    DEMO_MEETING_DATE_CONFLICT(
        HttpStatus.CONFLICT,
        "녹음을 시작했거나 분석을 요청한 회의의 업무 날짜는 바꿀 수 없습니다.",
        "The business date cannot change after recording or analysis starts.",
    ),
    NOTE_NOT_FOUND(HttpStatus.NOT_FOUND, "노트를 찾을 수 없습니다.", "We couldn't find this note."),
    NOT_WORKSPACE_MEMBER(
        HttpStatus.BAD_REQUEST,
        "워크스페이스 멤버만 참여자로 등록할 수 있습니다.",
        "Only workspace members can be added as participants.",
    ),

    NOTE_PARTICIPANTS_CONFLICT(
        HttpStatus.CONFLICT,
        "참여자 목록이 그 사이 바뀌었습니다. 다시 읽은 뒤 저장해 주세요.",
        "The participant list changed in the meantime. Reload it and save again.",
    ),

    PARTICIPANT_NOT_IN_NOTE(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "이 회의의 화자로 지정할 수 없는 대상입니다.",
        "This person can't be set as a speaker in this meeting.",
    ),
    DIARIZATION_NOT_MAPPED(HttpStatus.CONFLICT, "화자 분리가 아직 끝나지 않았습니다.", "Speaker separation isn't finished yet."),

    TRANSCRIPTION_SESSION_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "녹음을 찾을 수 없습니다.",
        "We couldn't find this recording.",
    ),
    ACTIVE_TRANSCRIPTION_SESSION(
        HttpStatus.CONFLICT,
        "이미 진행 중인 녹음이 있습니다.",
        "A recording is already in progress.",
    ),

    RECORDER_DISCONNECTED(
        HttpStatus.CONFLICT,
        "녹음하던 기기와 연결이 끊겨 있습니다. 잠시 뒤 다시 시작해 주세요.",
        "The recording device is disconnected. Please try again in a moment.",
    ),

    MEETING_ALREADY_ENDED(HttpStatus.CONFLICT, "이미 종료된 회의입니다.", "This meeting has already ended."),

    MEETING_AUTO_ENDED(
        HttpStatus.CONFLICT,
        "회의가 자동으로 종료되어 이어서 녹음할 수 없습니다.",
        "This meeting was ended automatically, so recording can't be resumed.",
    ),
    MEETING_RECORDING(
        HttpStatus.CONFLICT,
        "기록 중인 회의는 일시정지한 뒤 종료할 수 있습니다.",
        "Pause recording before you end the meeting.",
    ),
    MEETING_REVIEW_CONFLICT(
        HttpStatus.CONFLICT,
        "검토본이 변경되었습니다. 다시 읽은 뒤 저장해 주세요.",
        "The review changed in the meantime. Reload it and save again.",
    ),
    MEETING_REVIEW_CONFIRMED(HttpStatus.CONFLICT, "확정된 검토본은 고칠 수 없습니다.", "A confirmed review can't be edited."),
    MEETING_NOT_ENDED(HttpStatus.CONFLICT, "회의가 아직 종료되지 않았습니다.", "This meeting hasn't ended yet."),
    ANALYSIS_JOB_NOT_FOUND(HttpStatus.NOT_FOUND, "분석을 찾을 수 없습니다.", "We couldn't find this analysis."),
    MEETING_ANALYSIS_REQUEST_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "보관한 분석 요청을 찾을 수 없습니다.",
        "We couldn't find the saved analysis request.",
    ),
    MEETING_ANALYSIS_CONFLICT(
        HttpStatus.CONFLICT,
        "저장된 분석 요청 또는 결과와 일치하지 않습니다.",
        "This doesn't match the saved analysis request or result.",
    ),

    OAUTH_REAUTH_REQUIRED(HttpStatus.CONFLICT, "연동 재인증이 필요합니다.", "Please reconnect this integration."),

    NOTE_RESULT_MAIL_RATE_LIMITED(
        HttpStatus.TOO_MANY_REQUESTS,
        "오늘 보낼 수 있는 회의 결과 메일 한도에 도달했습니다. 내일 다시 시도해 주세요.",
        "You've reached today's limit for meeting result emails. Please try again tomorrow.",
    ),

    SHARE_MAIL_NOT_PDF(HttpStatus.BAD_REQUEST, "PDF 파일만 보낼 수 있습니다.", "Only PDF files can be sent."),
    SHARE_MAIL_FILE_TOO_LARGE(
        HttpStatus.BAD_REQUEST,
        "첨부 파일은 ${NoteShareMail.MAX_FILE_BYTES / (1024 * 1024)}MB 이하여야 합니다.",
        "Attachments must be ${NoteShareMail.MAX_FILE_BYTES / (1024 * 1024)}MB or smaller.",
    ),
    SHARE_MAIL_INVALID_RECIPIENT(
        HttpStatus.BAD_REQUEST,
        "받는 사람을 확인해 주세요. 올바른 이메일 주소로 한 번에 ${NoteShareMail.MAX_RECIPIENTS}명까지 보낼 수 있습니다.",
        "Check the recipients. You can send to up to ${NoteShareMail.MAX_RECIPIENTS} valid email addresses at a time.",
    ),
    SHARE_MAIL_MESSAGE_TOO_LONG(
        HttpStatus.BAD_REQUEST,
        "메시지는 ${NoteShareMail.MAX_MESSAGE_LENGTH}자까지 쓸 수 있습니다.",
        "Messages can be up to ${NoteShareMail.MAX_MESSAGE_LENGTH} characters.",
    ),

    AGENT_OAUTH_REQUEST_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "연결 요청을 찾을 수 없습니다. 에이전트에서 다시 연결해 주세요.",
        "We couldn't find this connection request. Please connect again from your agent.",
    ),

    AGENT_ACCESS_DISABLED(
        HttpStatus.FORBIDDEN,
        "이 워크스페이스는 외부 에이전트 연결이 꺼져 있습니다.",
        "External agent connections are turned off for this workspace.",
    ),

    REQUEST_KEY_CONFLICT(
        HttpStatus.CONFLICT,
        "같은 요청 키로 다른 내용의 요청을 보냈습니다. 새 요청으로 다시 시도해 주세요.",
        "This request key was already used for a different request. Please start a new request.",
    ),
    BILLING_STATE_CHANGED(
        HttpStatus.CONFLICT,
        "결제 정보가 바뀌었습니다. 새로 고친 뒤 다시 시도해 주세요.",
        "Billing details have changed. Refresh and try again.",
    ),
    BILLING_IN_PROGRESS(
        HttpStatus.CONFLICT,
        "팀의 구독 처리가 진행 중입니다. 끝난 뒤 다시 시도해 주세요.",
        "Your team's subscription is being processed. Please try again once it finishes.",
    ),
    BILLING_NOT_AVAILABLE(
        HttpStatus.FORBIDDEN,
        "이 워크스페이스에서는 결제를 이용할 수 없습니다.",
        "Billing isn't available for this workspace.",
    ),

    BILLING_PAYMENT_METHOD_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "결제 수단을 찾을 수 없습니다.",
        "We couldn't find this payment method.",
    ),

    BILLING_METHOD_IN_USE(
        HttpStatus.CONFLICT,
        "구독에 쓰고 있는 카드라 삭제할 수 없습니다. 해지를 예약하거나 카드를 바꿔 주세요.",
        "This card is used by your subscription. Cancel the subscription or change the card first.",
    ),

    RECORDING_QUOTA_EXCEEDED(
        HttpStatus.CONFLICT,
        "이번 달 녹음 시간을 모두 사용했습니다. 요금제를 확인해 주세요.",
        "You've used all your recording time for this period. Please check your plan.",
    ),

    UNSUBSCRIBE_LINK_INVALID(
        HttpStatus.BAD_REQUEST,
        "유효하지 않은 수신거부 링크입니다. 알림 설정에서 메일을 끌 수 있습니다.",
        "This unsubscribe link isn't valid. You can turn off emails in notification settings.",
    ),

    AGENT_CHAT_NOT_FOUND(HttpStatus.NOT_FOUND, "채팅 세션을 찾을 수 없습니다.", "We couldn't find this chat."),

    SCOPE_OUT_OF_WORKSPACE(
        HttpStatus.BAD_REQUEST,
        "이 워크스페이스에서 찾을 수 없는 범위가 있습니다.",
        "Some of the selected items aren't in this workspace.",
    ),
    AGENT_CHAT_TURN_IN_PROGRESS(HttpStatus.CONFLICT, "이미 답변을 만들고 있습니다.", "A reply is already being written."),
    AGENT_CHAT_TURN_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 답변을 찾을 수 없습니다.", "We couldn't find that reply."),

    AGENT_CHAT_AI_BUSY(
        HttpStatus.SERVICE_UNAVAILABLE,
        "지금 요청이 많아 답을 시작하지 못했습니다. 잠시 뒤 다시 보내 주세요.",
        "We're getting a lot of requests and couldn't start a reply. Please send it again in a moment.",
    ),

    AGENT_CHAT_STREAM_GONE(
        HttpStatus.GONE,
        "답변을 이어 받을 수 없습니다. 대화를 다시 불러와 주세요.",
        "We couldn't resume this reply. Reload the chat.",
    ),
    APPROVAL_NOT_FOUND(HttpStatus.NOT_FOUND, "승인 요청을 찾을 수 없습니다.", "We couldn't find this approval request."),
    NOT_APPROVAL_OWNER(HttpStatus.FORBIDDEN, "승인 권한이 없습니다.", "You don't have permission to approve this."),

    AGENT_APPROVAL_INVALID(HttpStatus.FORBIDDEN, "승인되지 않은 쓰기입니다.", "This change wasn't approved."),

    AGENT_SCOPE_DENIED(
        HttpStatus.FORBIDDEN,
        "대화에 붙인 카드 범위 밖의 대상입니다.",
        "This is outside the cards attached to the conversation.",
    ),

    CONTEXT_SNAPSHOT_RANGE_INVALID(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "문맥 구간이 올바르지 않습니다.",
        "The context range isn't valid.",
    ),
    CONTEXT_APPLY_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "적용할 수 없는 요청입니다.", "This request can't be applied."),
    CONTEXT_RUN_KEY_NOTE_MISMATCH(
        HttpStatus.CONFLICT,
        "다른 회의의 실행 키입니다.",
        "This run key belongs to a different meeting.",
    ),
    CONTEXT_RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "분석 실행을 찾을 수 없습니다.", "We couldn't find this analysis run."),
    ;

    fun messageFor(locale: Locale): String = if (locale.language == Locale.ENGLISH.language) messageEn else message

    companion object {
        fun fromStatus(status: HttpStatusCode): AppErrorType = when (status.value()) {
            HttpStatus.NOT_FOUND.value() -> NOT_FOUND
            HttpStatus.UNAUTHORIZED.value() -> UNAUTHORIZED
            HttpStatus.FORBIDDEN.value() -> FORBIDDEN
            HttpStatus.CONFLICT.value() -> CONFLICT
            HttpStatus.METHOD_NOT_ALLOWED.value() -> METHOD_NOT_ALLOWED
            HttpStatus.UNSUPPORTED_MEDIA_TYPE.value() -> UNSUPPORTED_MEDIA_TYPE
            HttpStatus.PAYLOAD_TOO_LARGE.value() -> PAYLOAD_TOO_LARGE
            HttpStatus.SERVICE_UNAVAILABLE.value() -> SERVICE_UNAVAILABLE
            HttpStatus.TOO_MANY_REQUESTS.value() -> RATE_LIMITED
            else -> if (status.is5xxServerError) INTERNAL_SERVER_ERROR else BAD_REQUEST
        }
    }
}
