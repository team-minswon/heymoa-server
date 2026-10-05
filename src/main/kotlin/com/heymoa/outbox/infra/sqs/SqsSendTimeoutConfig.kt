package com.heymoa.outbox.infra.sqs

import io.awspring.cloud.autoconfigure.sqs.SqsAsyncClientCustomizer
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.SdkRequest
import software.amazon.awssdk.core.interceptor.Context
import software.amazon.awssdk.core.interceptor.ExecutionAttributes
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor
import software.amazon.awssdk.services.sqs.model.SendMessageRequest
import java.time.Duration

/**
 * 아웃박스의 SQS 전송에 시한을 건다 (APP-875). 발행은 DB 트랜잭션·행 잠금을 쥔 채 단일 poller 에서 나가므로,
 * 한 건이 매달리면 뒤의 모든 발행이 같이 선다.
 *
 * **클라이언트 전체가 아니라 `SendMessage` 에만 건다.** 같은 클라이언트를 `@SqsListener` 의 롱폴링
 * `ReceiveMessage` 가 쓰고, poller 주기보다 짧은 시한을 걸면 롱폴링이 잘린다. SDK 는 인터셉터가 바꾼
 * 요청의 override 로 시한을 정한다 (sdk-core `BaseAsyncClientHandler.doExecute`).
 */
@Configuration
class SqsSendTimeoutConfig {
    @Bean
    fun sqsSendTimeoutCustomizer(
        properties: SqsProperties,
        @Value("\${outbox.publish.interval:PT10S}") publishInterval: Duration,
    ): SqsAsyncClientCustomizer {
        val interceptor = SendMessageTimeoutInterceptor(properties.send, publishInterval)
        // 람다형 `overrideConfiguration { }` 은 자동 구성이 넣은 설정을 버리고 새로 만든다 -- 있는 것에 더한다
        return SqsAsyncClientCustomizer { builder ->
            builder.overrideConfiguration(
                builder.overrideConfiguration().toBuilder().addExecutionInterceptor(interceptor).build(),
            )
        }
    }
}

class SendMessageTimeoutInterceptor(private val send: SqsProperties.Send, publishInterval: Duration) :
    ExecutionInterceptor {
    init {
        // 시한이 주기보다 길면 매달린 한 건이 다음 주기까지 먹는다 -- 시한을 두는 까닭이 사라진다
        require(send.callTimeout < publishInterval) {
            "aws.sqs.send.call-timeout(${send.callTimeout})은 outbox.publish.interval($publishInterval)보다 짧아야 합니다."
        }
        // SDK 는 밀리초가 0 이하인 시한을 "시한 없음"으로 읽는다 -- 0s 를 주면 조용히 꺼진다
        require(send.attemptTimeout.toMillis() > 0) {
            "aws.sqs.send.attempt-timeout(${send.attemptTimeout})은 1ms 이상이어야 합니다."
        }
        require(send.attemptTimeout <= send.callTimeout) {
            "aws.sqs.send.attempt-timeout(${send.attemptTimeout})은 call-timeout(${send.callTimeout}) 이하여야 합니다."
        }
    }

    override fun modifyRequest(context: Context.ModifyRequest, executionAttributes: ExecutionAttributes): SdkRequest {
        val request = context.request() as? SendMessageRequest ?: return context.request()
        val override = request.overrideConfiguration()
            .map { it.toBuilder() }
            .orElseGet { AwsRequestOverrideConfiguration.builder() }
            .apiCallTimeout(send.callTimeout)
            .apiCallAttemptTimeout(send.attemptTimeout)
            .build()
        return request.toBuilder().overrideConfiguration(override).build()
    }
}
