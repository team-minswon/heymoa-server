package com.heymoa.outbox.infra.sqs

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import software.amazon.awssdk.services.sqs.SqsAsyncClient

/**
 * 시한 인터셉터가 자동 구성된 SQS 클라이언트에 실제로 붙는지 본다. 시한이 끊는 동작은 [SqsSendTimeoutTest] 가 소켓으로 본다 --
 * 여기가 빠지면 그 시험은 초록인데 운영 클라이언트에는 시한이 없다.
 */
class SqsSendTimeoutConfigIT(private val client: SqsAsyncClient) : AbstractIntegrationTest() {
    @Test
    fun `자동 구성된 SQS 클라이언트에 SendMessage 시한 인터셉터가 붙는다`() {
        val interceptors = client.serviceClientConfiguration().overrideConfiguration().executionInterceptors()

        assertThat(interceptors).anyMatch { it is SendMessageTimeoutInterceptor }
    }
}
