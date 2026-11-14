package com.heymoa.support.billing

import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventPort
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 서버 전체 컨텍스트의 제품 사건 포트 대역. 시험 컨텍스트의 PostHog 어댑터는 키가 비어 아무것도 보내지 않으므로, 커밋 뒤 넘어온 사건을 여기
 * 모아 시험이 읽는다([com.heymoa.shared.application.ProductEvents] 의 시험 공간 거름·커밋 뒤 발행은 그대로 지난다). 시험이 [clear] 로 비운다.
 */
class RecordedProductEvents : ProductEventPort {
    val events = ConcurrentLinkedQueue<ProductEvent>()

    override fun capture(event: ProductEvent) {
        events += event
    }

    fun clear() = events.clear()
}
