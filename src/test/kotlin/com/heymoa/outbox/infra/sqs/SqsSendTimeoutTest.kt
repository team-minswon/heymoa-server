package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.application.exception.OutboxSendTimeoutException
import com.sun.net.httpserver.HttpServer
import io.awspring.cloud.sqs.operations.SqsTemplate
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * SQS 가 `SendMessage` 에 늦게 답할 때 시한에서 끊기는지 실제 소켓으로 본다. `GetQueueUrl` 은 바로 답한다 --
 * 리스너가 같은 클라이언트를 쓰므로 `SendMessage` 가 아닌 호출에는 시한이 안 걸려야 한다.
 */
class SqsSendTimeoutTest :
    DescribeSpec({
        val sendCalls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { exchange ->
                val target = exchange.requestHeaders.getFirst("X-Amz-Target").orEmpty()
                val body = if (target.endsWith("GetQueueUrl")) {
                    """{"QueueUrl":"http://127.0.0.1:${address.port}/000000000000/outbound"}"""
                } else {
                    sendCalls.incrementAndGet()
                    Thread.sleep(SERVER_DELAY.toMillis())
                    """{"MessageId":"m-1","MD5OfMessageBody":"x"}"""
                }
                val bytes = body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/x-amz-json-1.0")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
        afterSpec { server.stop(0) }

        val send = SqsProperties.Send(callTimeout = Duration.ofMillis(800), attemptTimeout = Duration.ofMillis(300))
        val client = SqsAsyncClient.builder()
            .region(Region.AP_NORTHEAST_2)
            .endpointOverride(URI.create("http://127.0.0.1:${server.address.port}"))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
            .overrideConfiguration { it.addExecutionInterceptor(SendMessageTimeoutInterceptor(send, PUBLISH_INTERVAL)) }
            .build()
        afterSpec { client.close() }

        val producer = SqsMessageProducer(
            SqsTemplate.newTemplate(client),
            SqsProperties(queues = mapOf("outbound" to "outbound"), send = send),
        )

        it("SendMessage 가 시한을 넘기면 시한 무렵 OutboxSendTimeoutException 으로 끊긴다") {
            val startedAt = System.nanoTime()

            shouldThrow<OutboxSendTimeoutException> {
                producer.send(
                    ProduceMessageCommand(
                        destination = "outbound",
                        message = OutboxMessage(1L, "NOTE_DELETED", "N-1", emptyMap()),
                        groupKey = null,
                    ),
                )
            }

            val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)
            // 서버는 5초 뒤에 답한다. 전체 시한(0.8초)에 끊겨야 하고 기동·첫 연결 몫만 더 쓴다
            elapsed.toMillis() shouldBeLessThan SERVER_DELAY.toMillis() / 2
            // 시도 시한(0.3초)에서 SDK 가 다시 시도했다 -- 시도 시한이 걸렸다는 뜻이다
            (sendCalls.get() > 1) shouldBe true
        }

        describe("기동 검증") {
            it("전체 시한이 poller 주기보다 짧지 않으면 뜨지 않는다") {
                shouldThrow<IllegalArgumentException> {
                    SendMessageTimeoutInterceptor(
                        SqsProperties.Send(Duration.ofSeconds(10), Duration.ofSeconds(1)),
                        PUBLISH_INTERVAL,
                    )
                }
            }

            it("시한이 0 이면 뜨지 않는다 -- SDK 는 0 을 시한 없음으로 읽는다") {
                shouldThrow<IllegalArgumentException> {
                    SendMessageTimeoutInterceptor(SqsProperties.Send(Duration.ZERO, Duration.ZERO), PUBLISH_INTERVAL)
                }
            }

            it("시도 시한이 전체 시한보다 길면 뜨지 않는다") {
                shouldThrow<IllegalArgumentException> {
                    SendMessageTimeoutInterceptor(
                        SqsProperties.Send(Duration.ofSeconds(2), Duration.ofSeconds(3)),
                        PUBLISH_INTERVAL,
                    )
                }
            }
        }
    }) {
    private companion object {
        val SERVER_DELAY: Duration = Duration.ofSeconds(5)
        val PUBLISH_INTERVAL: Duration = Duration.ofSeconds(10)
    }
}
