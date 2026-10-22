package com.heymoa.shared.application.event

/**
 * 알림 하나를 만들어 달라는 요청(PRO-67 I07). 원인을 아는 도메인(워크스페이스·분석)이 표시용 값을 채워 발행하고, 알림 도메인의
 * 디스패처가 **동기**로 받는다 — 발행한 트랜잭션 안에서 행이 생기고 디스패처가 던지면 그 트랜잭션도 롤백된다(초대가 그 의미를 쓴다).
 * 원인 트랜잭션과 떼어야 하는 쪽(분석 결과 준비)은 커밋 뒤 새 트랜잭션에서 발행한다.
 *
 * 알림 도메인은 노트·분석보다 아래 층이라 제목 같은 표시용 값을 직접 읽지 못한다. 그래서 [payload] 는 발행하는 쪽이 채운다.
 * 사람 이름과 문장은 담지 않는다. [kind] 는 알림 정책 표(`NotificationKind`)의 이름이다 — `shared` 는 알림 도메인을 import 하지 않는다.
 */
data class NotificationRequested(
    val kind: String,
    val recipientUserId: String,
    val resourceId: String,
    val payload: Map<String, Any?>,
    /** 제품 사건의 `workspace_id` 와 시험 워크스페이스 판정에 쓴다. */
    val workspaceId: String?,
    /**
     * 같은 사건의 알림이 사용자당 한 행이게 하는 키. `(user_id, dedupe_key)` 유일 제약이 지킨다. 같은 원본에 사건이 여러 번 날 수 있는
     * 종류(문의 답변 재알림)는 사건을 가르는 값을 붙여 넘긴다. DB 상한 100자.
     */
    val dedupeKey: String = "$kind:$resourceId",
)
