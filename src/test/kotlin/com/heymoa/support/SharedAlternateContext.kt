package com.heymoa.support

/**
 * 기본 설정과 다른 속성이 꼭 필요한 통합 검사가 같이 쓰는 묶음입니다. `@TestPropertySource(properties = [...])` 에 이 상수들을
 * **같은 순서로 전부** 넘기면 그 검사들이 컨텍스트 한 벌을 나눕니다. 검사마다 다른 묶음을 쓰면 그만큼 컨텍스트가 늘어납니다.
 *
 * 여기 넣는 속성은 이 묶음을 쓰는 모든 검사에 걸리므로, 서로의 검사 대상을 건드리지 않는 것만 넣습니다.
 */
object SharedAlternateContext {
    /** 명제 변경 이벤트 발행을 커밋 계기 없이 검사가 직접 부릅니다. */
    const val NO_PUBLISH_KICK = "transcript-analysis.publish.kick=false"

    /** 두 단계 회의 뒤 분석(요청 A · B)을 켭니다. 자동 요청은 테스트 프로필이 끄므로 계기는 검사가 직접 부릅니다. */
    const val TWO_PHASE = "analysis.two-phase=true"
}
