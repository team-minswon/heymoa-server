package com.heymoa.shared.application

/**
 * 제품 분석(PostHog)으로 보내는 서버 사건 (APP-1071). 브라우저가 볼 수 없는 순간만 둔다 — web 이 이미 보내는 사건
 * (`summary_confirmed`·`invite_accepted` 등)을 여기서 또 보내면 같은 사건을 두 번 세어 숫자가 갈라진다.
 *
 * 이름은 web `lib/analytics/track.ts` 와 같은 규칙(과거형 snake_case)이다. 무엇을 언제 보내는지는 docs
 * `projects/PRO-58-서비스-온보딩과-사용자-문서/spec/APP-1071/spec.md` 가 정한다.
 */
enum class ProductEventName {
    USER_SIGNED_UP,
    MEETING_ANALYSIS_COMPLETED,
    MEETING_ANALYSIS_FAILED,
    DIARIZATION_COMPLETED,
    DIARIZATION_FAILED,
    RECORDING_INTERRUPTED,
    DESKTOP_LOGIN_COMPLETED,
    AGENT_FIRST_USED,
    INVITATION_EMAIL_SENT,
    ;

    val wire: String get() = name.lowercase()
}

/**
 * 사람은 web 이 `identify` 에 쓰는 userId 그대로다 — 그래야 web 이벤트와 한 사람으로 묶인다.
 *
 * **[properties] 에는 enum·개수만 싣는다.** 사용자가 쓴 글(전사·채팅·제목)·이메일·이름과, 개인정보 처리방침 7조가
 * 적지 않은 식별자(noteId 등)는 넣지 않는다. 기준은 로그와 같다(rule `logging`).
 */
data class ProductEvent(
    val name: ProductEventName,
    val userId: String,
    val workspaceId: String? = null,
    val properties: Map<String, Any> = emptyMap(),
)

/** 제품 사건을 바깥 분석 도구로 보내는 포트. 구현은 `infra` 모듈의 PostHog 어댑터이고, 본 요청을 붙잡지 않게 자기 실행기에서 보낸다. */
interface ProductEventPort {
    fun capture(event: ProductEvent)
}
