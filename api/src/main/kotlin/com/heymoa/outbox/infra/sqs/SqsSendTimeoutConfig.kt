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

/** `SendMessage` 에만 시한을 겁니다. 같은 클라이언트를 쓰는 `@SqsListener` 롱폴링 `ReceiveMessage` 가 잘리지 않게 합니다. */
@Configuration
class SqsSendTimeoutConfig {
    @Bean
    fun sqsSendTimeoutCustomizer(
        properties: SqsProperties,
        @Value("\${outbox.publish.interval:PT10S}") publishInterval: Duration,
    ): SqsAsyncClientCustomizer {
        val interceptor = SendMessageTimeoutInterceptor(properties.send, publishInterval)
        // 람다형 `overrideConfiguration { }` 은 자동 구성이 넣은 설정을 버리므로 있는 것에 더합니다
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
        require(send.callTimeout < publishInterval) {
            "aws.sqs.send.call-timeout(${send.callTimeout})은 outbox.publish.interval($publishInterval)보다 짧아야 합니다."
        }
        // SDK 는 밀리초가 0 이하인 시한을 시한 없음으로 읽습니다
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
