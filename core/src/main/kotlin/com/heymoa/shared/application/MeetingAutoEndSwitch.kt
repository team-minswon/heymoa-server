package com.heymoa.shared.application

/**
 * 중지 회의 자동 종료가 지금 실제로 돌고 있는가(PRO-67, APP-1328). 수신거부 확인 화면(`notification`)이 노트 도메인을 거꾸로
 * import 하지 않고 읽는 자리다. 구현은 `note` 의 운영 플래그 판독기 하나다.
 */
interface MeetingAutoEndSwitch {
    /** 실행 DB 플래그가 켜져 있고 시험 모드(dry-run)가 아니면 참. 워크스페이스 허용 목록은 보지 않는다 — 토큰엔 사용자만 있다. */
    fun isActive(): Boolean
}
