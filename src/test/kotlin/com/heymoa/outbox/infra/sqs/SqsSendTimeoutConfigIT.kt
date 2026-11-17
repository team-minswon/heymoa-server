package com.heymoa.outbox.infra.sqs

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import software.amazon.awssdk.services.sqs.SqsAsyncClient

class SqsSendTimeoutConfigIT(private val client: SqsAsyncClient) : AbstractIntegrationTest() {
    @Test
    fun `자동 구성된 SQS 클라이언트에 SendMessage 시한 인터셉터가 붙는다`() {
        val interceptors = client.serviceClientConfiguration().overrideConfiguration().executionInterceptors()

        assertThat(interceptors).anyMatch { it is SendMessageTimeoutInterceptor }
    }
}
