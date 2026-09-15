package com.heymoa.support.sqs

import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import java.net.URI

/**
 * SQS 왕복을 실제 소켓으로 보는 컨테이너. 고른 근거는 docs 의 「통합 테스트」에 있다.
 *
 * **태그를 정확히 박는다.** 신생 프로젝트라 움직이는 `latest` 를 쓰지 않는다.
 */
object MiniStackContainer {
    private const val PORT = 4566

    private val CONTAINER = GenericContainer("ministackorg/ministack:1.5.11")
        .withExposedPorts(PORT)
        // 기본 대기 로그(`.*Ready\.`)와 문구가 다르다 -- 포트 대신 자기 health 를 본다
        .waitingFor(Wait.forHttp("/_localstack/health").forPort(PORT).forStatusCode(200))

    init {
        CONTAINER.start()
    }

    val endpoint: URI get() = URI.create("http://${CONTAINER.host}:${CONTAINER.getMappedPort(PORT)}")

    fun client(): SqsAsyncClient = SqsAsyncClient.builder()
        .region(Region.AP_NORTHEAST_2)
        .endpointOverride(endpoint)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        .build()

    /**
     * 본 큐와 그 DLQ 를 만든다. **DLQ 를 먼저** 만들어야 `RedrivePolicy` 에 ARN 을 넣을 수 있다.
     *
     * @param visibility 짧게 준다 -- 재배달을 검사에서 기다려야 한다
     */
    fun createQueue(client: SqsAsyncClient, name: String, visibility: Int = 1, maxReceiveCount: Int = 2): String {
        val dlqUrl = client.createQueue { it.queueName("$name-dlq") }.get().queueUrl()
        val dlqArn = client.getQueueAttributes {
            it.queueUrl(dlqUrl).attributeNames(QueueAttributeName.QUEUE_ARN)
        }.get().attributes()[QueueAttributeName.QUEUE_ARN]

        return client.createQueue { request ->
            request.queueName(name).attributes(
                mapOf(
                    QueueAttributeName.VISIBILITY_TIMEOUT to visibility.toString(),
                    QueueAttributeName.REDRIVE_POLICY to
                        """{"deadLetterTargetArn":"$dlqArn","maxReceiveCount":"$maxReceiveCount"}""",
                ),
            )
        }.get().queueUrl()
    }
}
