package com.heymoa.shared.application

import org.springframework.stereotype.Component

/**
 * 제품 사건을 남기는 자리. 훅마다 같은 두 가지를 지키게 한 곳에 둔다.
 *
 * - **시험 워크스페이스의 사건은 버린다.** 운영검증 스크립트·수동 시험이 사용자 깔때기에 섞이지 않게 지표와 같은
 *   목록([TestTraffic])을 쓴다.
 * - **커밋 뒤에만 넘긴다.** 롤백된 가입·분석을 세지 않는다. 트랜잭션 밖이면 바로 넘긴다([afterCommit]).
 *
 * 개인정보 처리방침 5조대로 web 의 「이용 통계 보내기」 거부와는 별개다 — 거부는 브라우저에만 있고 서버는 모른다(APP-1071).
 */
@Component
class ProductEvents(private val port: ProductEventPort, private val testTraffic: TestTraffic) {
    fun record(event: ProductEvent) {
        if (testTraffic.of { event.workspaceId } == Traffic.TEST) return
        afterCommit { port.capture(event) }
    }

    /** 예외를 던져 트랜잭션을 되돌리는 거절을 센다 — 롤백돼도 트랜잭션이 끝난 뒤 넘긴다([afterCompletion]). 시험 공간 거름은 같다. */
    fun recordEvenIfRolledBack(event: ProductEvent) {
        if (testTraffic.of { event.workspaceId } == Traffic.TEST) return
        afterCompletion { port.capture(event) }
    }
}
