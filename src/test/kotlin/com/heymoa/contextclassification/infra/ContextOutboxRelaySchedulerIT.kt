package com.heymoa.contextclassification.infra

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext

class ContextOutboxRelaySchedulerIT
@Autowired
constructor(private val context: ApplicationContext) :
    AbstractIntegrationTest() {
    @Test
    fun `소비자가 배포되기 전에는 중계 스케줄러가 뜨지 않는다`() {
        // publishEvent 는 리스너가 0개여도 정상 반환한다. 소비자 없이 이 스케줄러가 돌면
        // published_at 만 찍히고 이벤트는 아무도 못 받은 채 완료 처리되며, 나중에 소비자를
        // 배포해도 그 사이의 것은 영영 오지 않는다. 켜는 시점은 소비자와 같아야 한다.
        assertThat(context.getBeanNamesForType(ContextOutboxRelayScheduler::class.java)).isEmpty()
    }
}
