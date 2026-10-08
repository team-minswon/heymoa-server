package com.heymoa.agentchat.domain

/**
 * 턴이 왜 실패했나. server가 닫힌 집합으로 정한다.
 *
 * ai의 `error.code` 문자열은 입력이지 답이 아니다. 그쪽 코드 공간은 프롬프트·모델·도구가 늘 때마다
 * 같이 늘어서 화면 분기의 근거로 못 쓴다 — 그대로 로그와 `error` 이벤트 payload로 통과시키되,
 * 턴의 실패 코드는 이 표만 정한다.
 *
 * [retryable]을 컬럼으로 저장하지 않는 이유: 저장하면 정책이 바뀔 때 옛 행이 옛 정책으로 굳는다.
 * 「다시 시도」 배너가 알고 싶은 것은 언제나 "지금 다시 눌러도 되나"다. DB에는 코드 이름만
 * 남고 재시도 가능 여부는 응답에서 파생한다.
 */
enum class TurnFailureCode(val retryable: Boolean) {
    /** 워치독이 진전 없는 `IN_PROGRESS`를 걷었다. */
    TURN_TIMEOUT(true),

    /** ai의 `error` 이벤트 · 5xx · 연결 실패. */
    UPSTREAM_ERROR(true),

    /**
     * 스트림을 열기 전에 ai가 4xx로 거절했다. 같은 요청은 또 거절된다 —
     * 가르는 근거가 「스트림이 열리기 전에 상태 코드를 받았는가」 하나인 이유가 이것이다.
     */
    UPSTREAM_REJECTED(false),

    /**
     * legacy — 승인 만료로 끝난 턴. 새로 만들어지는 경로가 없다.
     *
     * 값을 지우지 않는다. 지우면 이 코드로 굳어 있는 옛 행의 마이그레이션이 딸려오고
     * 그 배너 문구를 잃는다.
     */
    APPROVAL_EXPIRED(true),

    /** terminal 이벤트 없이 끊겼다. */
    STREAM_INTERRUPTED(true),

    /** 턴 실행이 거부됐다. 자리가 나면 된다. */
    CAPACITY_EXCEEDED(true),

    /**
     * 배포·재시작으로 ai 가 도는 턴을 멈췄다. 같은 요청을 다시 보내도 된다.
     *
     * ai 의 `error.code == "SERVICE_RESTARTING"` 일 때만 이 코드로 굳힌다. 사용자가 다시 보내야 하므로
     * 자동 재전송은 하지 않는다 — 승인된 외부 쓰기가 두 번 나가면 안 된다.
     */
    SERVICE_RESTARTING(true),

    /** 나머지 전부. 정체를 모르는 실패를 재시도로 안내하면 같은 실패를 반복하게 만든다. */
    INTERNAL_ERROR(false),
}
