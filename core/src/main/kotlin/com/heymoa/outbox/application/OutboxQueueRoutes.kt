package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent

/**
 * 도메인 하나가 **큐로 그대로 넘기는** 아웃박스 이벤트의 표다 (APP-1539). 한 줄이 이벤트 종류(도메인 enum 의 `name`)와
 * 목적지([Destination])이고, 도메인마다 이것을 상속한 빈 하나를 두면 [PublishOutboxHandler] 가 줄마다 위임기를 얻는다.
 *
 * 표를 한 파일에 모으지 않는다. 아웃박스는 층 순서에서 이 도메인들 아래라 그 enum 을 여기서 import 하면 후방 의존이다
 * (`BoundaryRuleTest`). 보내는 것 말고 할 일이 있는 이벤트(S3 정리, 삭제 걸음)는 [OutboxDispatcher] 를 직접 구현한다.
 */
open class OutboxQueueRoutes(private val producer: MessageProducer, private vararg val routes: Pair<String, String>) {
    /** 줄마다 하나다. 같은 종류를 두 번 적어도 여기서 합치지 않는다 -- 겹침은 [PublishOutboxHandler] 가 기동에서 터뜨린다. */
    val dispatchers: List<OutboxDispatcher>
        get() = routes.map { (eventType, destination) -> QueueDispatcher(eventType, destination) }

    private inner class QueueDispatcher(override val eventType: String, private val destination: String) :
        OutboxDispatcher {
        override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(destination, event))
    }
}
