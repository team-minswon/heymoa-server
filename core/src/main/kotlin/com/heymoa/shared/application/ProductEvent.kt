package com.heymoa.shared.application

/**
 * 제품 분석(PostHog)으로 보내는 서버 사건 (APP-1071). 브라우저가 볼 수 없는 순간만 둔다 — web 이 이미 보내는 사건
 * (`summary_confirmed`·`invite_accepted` 등)을 여기서 또 보내면 같은 사건을 두 번 세어 숫자가 갈라진다.
 *
 * 이름은 web `lib/analytics/track.ts` 와 같은 규칙(과거형 snake_case)이다. 무엇을 언제 보내는지는 docs
 * `projects/PRO-58-서비스-온보딩과-사용자-문서/spec/APP-1071/spec.md` 가 정한다.
 *
 * [rules] 가 있는 사건은 속성 키가 정확히 그 집합이고 값이 규칙에 맞아야 만들어진다([ProductEvent] init).
 * 없는 사건(APP-1071 의 아홉 개)은 금지 키 검사만 받는다. `workspace_id` 는 속성이 아니라 [ProductEvent.workspaceId] 로 싣는다.
 */
enum class ProductEventName(val rules: Map<String, PropertyRule>? = null) {
    USER_SIGNED_UP,
    MEETING_ANALYSIS_COMPLETED,
    MEETING_ANALYSIS_FAILED,
    DIARIZATION_COMPLETED,
    DIARIZATION_FAILED,
    RECORDING_INTERRUPTED,
    DESKTOP_LOGIN_COMPLETED,
    AGENT_FIRST_USED,

    /** 초대 메일을 SES 가 접수했다(도착이 아니다, APP-1305). `_sent` 사건은 모두 이 뜻이다 */
    INVITATION_EMAIL_SENT,

    /** 중지 회의 리마인더를 SES 가 접수했다(도착이 아니다). 사람은 수신자 (PRO-67) */
    MEETING_PAUSED_REMINDER_SENT(mapOf("idle_days" to PropertyRule.Count, "late" to PropertyRule.Flag)),

    /** 시스템이 중지된 회의를 종료했다. 사람은 분석 요청자(실제로 누르지 않은 멤버일 수 있다) (PRO-67 I18) */
    MEETING_AUTO_ENDED(mapOf("idle_days" to PropertyRule.Count, "reminded" to PropertyRule.Flag)),

    /** 자동 종료 안내 메일을 SES 가 접수했다. 사람은 수신자 (PRO-67 I30) */
    MEETING_AUTO_END_NOTICE_SENT(mapOf("idle_days" to PropertyRule.Count)),

    /** 웹 알림 행을 만들었다. 사람은 수신자. `type` 은 알림 종류의 소문자 이름 (PRO-67 I07) */
    NOTIFICATION_CREATED(mapOf("type" to PropertyRule.EnumName)),

    /** 알림 메일을 건너뛰었다. 사람은 수신자. `kind` 는 메일 종류 enum 의 소문자 이름 (PRO-67) */
    NOTIFICATION_MAIL_SKIPPED(
        mapOf(
            "kind" to PropertyRule.EnumName,
            "reason" to PropertyRule.OneOf(
                "no_recipient",
                "no_email",
                "not_member",
                "muted",
                "opted_out",
                "recipient_invalid",
                "delivery_failed",
            ),
        ),
    ),

    /** 수신거부 토큰으로 설정이 바뀌었다. 사람은 토큰의 사용자 (PRO-67) */
    EMAIL_UNSUBSCRIBED(mapOf("kind" to PropertyRule.EnumName, "via" to PropertyRule.OneOf("link", "one_click"))),

    /**
     * 계정을 탈퇴했다(PRO-69). 사람은 탈퇴한 사용자. `days_since_signup`(가입 뒤 지난 날 수)과, 사유를 골랐으면 `reason`(사유 코드의
     * 소문자)이다. 고르지 않으면 `reason` 이 없어 키 집합 규칙을 두지 않고 값만 아래 규칙에 맞게 싣는다. 자유 입력은 싣지 않는다
     */
    ACCOUNT_DELETED,

    /**
     * 에이전트 대화의 AI 제목 요청을 처리했다(APP-1431). 사람은 대화 주인. `applied` 적용, `discarded` 그 사이 사용자가 이름을
     * 바꿔 버림, `failed` ai 가 짓지 못함(422·빈 값). 큐 재배달로 다시 시도하는 실패와 이미 지워진 대화는 세지 않는다
     */
    CHAT_TITLE_GENERATED(mapOf("outcome" to PropertyRule.OneOf("applied", "discarded", "failed"))),

    /** 광고성 정보 수신 동의를 실제로 바꿨다(같은 값 재요청은 세지 않는다). 사람은 그 사용자 (APP-1392) */
    MARKETING_CONSENT_CHANGED(mapOf("agreed" to PropertyRule.Flag)),

    /*
     * 결제(PRO-75). 결제 화면은 분석 스크립트를 싣지 않아 깔때기의 뒤쪽을 서버가 낸다. 사람은 카드를 낸 사람·결제자다. 카드 값·빌링키·
     * 주문번호·PG 거래 id 는 싣지 않는다. web 의 `billing_*` 화면 사건(`billing_card_setup_resulted` 등)과 이름이 겹치지 않는다.
     */

    /** 카드 등록 요청을 받아 PG 발급을 시작했다(시도 상한·진행 중으로 막힌 제출은 [BILLING_CARD_REJECTED]). 사람은 카드를 낸 ADMIN */
    BILLING_CARD_SUBMITTED(mapOf("purpose" to PropertyRule.OneOf("purchase", "replace"))),

    /**
     * 카드 제출을 PG 에 보내기 전에 우리 쪽에서 거절했다 — `rate_limited` 제출 시도 상한, `in_progress` 미정산 승인·환불이 있음, `state_changed`
     * 열린 구매 회차의 조건이 바뀜. 거절은 선점 TX 를 되돌리므로 롤백돼도 남긴다([ProductEvents.recordEvenIfRolledBack]). 사람은 카드를 낸 ADMIN
     */
    BILLING_CARD_REJECTED(
        mapOf(
            "purpose" to PropertyRule.OneOf("purchase", "replace"),
            "reason" to PropertyRule.OneOf("rate_limited", "in_progress", "state_changed"),
        ),
    ),

    /** 결제 승인을 처음 반영했다 — 결제 하나에 한 번(`결제 승인 반영 완료` 줄과 같은 자리). 사람은 결제자 */
    BILLING_PAYMENT_APPROVED(
        mapOf("kind" to PropertyRule.OneOf("purchase", "renewal"), "amount_krw" to PropertyRule.Count),
    ),

    /**
     * 승인 확정 거절을 처음 반영했다 — 시도 하나에 한 번(`결제 거절 반영 완료` 줄과 같은 자리). `reason` 은 우리 분류다: `card` PG 의 확정
     * 거절(빌링키 없음 밖), `key_missing` PG 가 빌링키가 없거나 지워졌다고 답함, `no_method` 묶을 결제 수단이 없어 보내지 않고 닫음,
     * `operator` 운영자가 미승인으로 확정, `not_found` 첫 구매의 망취소가 승인된 것이 없다고 답함(APP-1600). PG 코드·메시지는 싣지 않는다. 결과 불명·미전송·청구 중단은 세지 않는다. 사람은 결제자
     */
    BILLING_PAYMENT_DECLINED(
        mapOf(
            "kind" to PropertyRule.OneOf("purchase", "renewal"),
            "reason" to PropertyRule.OneOf("card", "key_missing", "no_method", "operator", "not_found"),
        ),
    ),

    /** 환불(전액 취소) 완료를 반영했다 — 환불 하나에 한 번(`결제 환불 반영 완료` 줄과 같은 자리). 사람은 원 결제의 결제자 */
    BILLING_PAYMENT_REFUNDED(
        mapOf(
            "origin" to PropertyRule.OneOf("operator", "reconciliation", "compensation"),
            "amount_krw" to PropertyRule.Count,
        ),
    ),

    /**
     * 유료 구독이 끝났다(ENDED). `reason` 은 기간 만료 사유(`canceled`·`policy_changed`·`no_method`·`renewal_overdue`)·갱신 확정 거절(`unpaid`)·환불(`refunded`).
     * 사람은 끝난 기간의 결제자
     */
    BILLING_SUBSCRIPTION_ENDED(
        mapOf(
            "reason" to
                PropertyRule.OneOf("canceled", "policy_changed", "no_method", "renewal_overdue", "unpaid", "refunded"),
        ),
    ),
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
) {
    init {
        // 사람을 가리키는 글이 분석 도구로 새지 않게 한다 — 키 이름에 이것이 들어가면 거절한다
        properties.keys.forEach { key ->
            val normalized = key.lowercase().replace("_", "")
            require(FORBIDDEN_KEY_PARTS.none { it in normalized }) { "제품 사건에 실을 수 없는 속성: event=${name.wire}, key=$key" }
        }
        name.rules?.let { rules ->
            require(properties.keys == rules.keys) { "제품 사건 속성 키가 다르다: event=${name.wire}, keys=${properties.keys}" }
            properties.forEach { (key, value) ->
                require(rules.getValue(key).accepts(value)) { "제품 사건 속성 값이 규칙과 다르다: event=${name.wire}, key=$key" }
            }
        }
    }

    private companion object {
        val FORBIDDEN_KEY_PARTS = listOf("noteid", "email", "name", "title")
    }
}

/** 제품 사건 속성 값의 종류. enum·개수·참거짓만 있다 — 자유문을 받는 종류는 두지 않는다. */
sealed interface PropertyRule {
    fun accepts(value: Any): Boolean

    /** 0 이상의 정수 */
    data object Count : PropertyRule {
        override fun accepts(value: Any) = (value is Int || value is Long) && (value as Number).toLong() >= 0
    }

    data object Flag : PropertyRule {
        override fun accepts(value: Any) = value is Boolean
    }

    /** 코드 enum 의 소문자 이름(`invitation`, `meeting_paused_reminder` 등). 값 목록이 아직 정본에 없을 때 쓴다 */
    data object EnumName : PropertyRule {
        private val pattern = Regex("[a-z][a-z0-9_]*")

        override fun accepts(value: Any) = value is String && pattern.matches(value)
    }

    class OneOf(vararg values: String) : PropertyRule {
        private val allowed = values.toSet()

        override fun accepts(value: Any) = value in allowed
    }
}

/** 제품 사건을 바깥 분석 도구로 보내는 포트. 구현은 `infra` 모듈의 PostHog 어댑터이고, 본 요청을 붙잡지 않게 자기 실행기에서 보낸다. */
interface ProductEventPort {
    fun capture(event: ProductEvent)
}
