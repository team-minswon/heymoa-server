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

class DirectMessageProducer(
    private val consumers: List<MessageConsumer>,
    transactionManager: PlatformTransactionManager,
) : MessageProducer {
    // 운영에서 소비자는 발행자와 트랜잭션을 나누지 않습니다. 합류시키면 소비자가 던질 때 발행자 트랜잭션이 rollback-only 가 됩니다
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
