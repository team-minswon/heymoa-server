package com.heymoa.support.sqs

import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

/**
 * 봉투를 그 자리에서 소비자에게 넘긴다. 큐도 스레드도 안 쓴다 -- 리스너를 켜면 모든 통합
 * 검사가 컨테이너를 물고 컨텍스트 캐시 키가 갈린다. 실제 왕복은 `SqsRoundTripIT` 가 본다.
 *
 * **아웃박스 재시도 횟수를 이걸로 단언하지 마라.** 운영에서 발행은 `SendMessage` 까지이고
 * 그 뒤 실패는 큐가 재배달로 든다. 여기는 둘을 한 호출로 잇는다.
 */
class DirectMessageProducer(
    private val consumers: List<MessageConsumer>,
    transactionManager: PlatformTransactionManager,
) : MessageProducer {
    // 운영에서 소비자는 리스너 스레드라 발행자와 트랜잭션을 안 나눈다. 합류시키면 소비자가
    // 던질 때 발행자 트랜잭션이 rollback-only 가 돼, 운영에 없는 실패가 검사에만 생긴다
    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    override fun send(command: ProduceMessageCommand) {
        val consumer = consumers.singleOrNull {
            it.destination == command.destination && it.eventType == command.message.eventType
        } ?: throw IllegalStateException(
            "소비자가 없습니다: destination=${command.destination}, eventType=${command.message.eventType}",
        )
        newTransaction.executeWithoutResult { consumer.consume(command.message) }
    }
}

@TestConfiguration
class DirectMessageProducerConfig {
    @Bean
    @Primary
    fun directMessageProducer(consumers: List<MessageConsumer>, transactionManager: PlatformTransactionManager) =
        DirectMessageProducer(consumers, transactionManager)
}
