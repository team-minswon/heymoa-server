package com.heymoa.outbox.infra.sqs

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.slf4j.LoggerFactory
import org.springframework.context.SmartLifecycle
import org.springframework.context.annotation.Lazy
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.Message
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 큐마다 long polling 하나. **소비자가 있는 큐만** 돈다 -- 하나도 없으면 스레드도 안 뜬다.
 *
 * 큐 하나에 이벤트 종류가 섞이므로 **리스너는 큐마다 하나**이고 여기서 `eventType` 으로
 * 가른다. 종류별로 리스너를 두면 SQS 가 종류로 배정해 주지 않아 **어느 리스너가 어느 메시지를
 * 받을지 보장되지 않는다.**
 *
 * **받자마자 처리하고 성공했을 때만 지운다.** 소비자가 오래 걸리면 그 안에서 전용 executor 로
 * 넘기는 것이 소비자의 몫이고, 그때 배압이 큐에서 그 executor 로 숨는다는 것을 같이 봐야 한다 --
 * SQS 는 비어 있는데 일은 밀리는 모양이 된다.
 */
@Component
class SqsMessageListener(
    @param:Lazy private val client: SqsClient,
    private val queueUrls: SqsQueueUrls,
    private val properties: SqsProperties,
    private val objectMapper: ObjectMapper,
    consumers: List<MessageConsumer>,
) : SmartLifecycle {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 큐 → (이벤트 종류 → 소비자). 같은 큐·같은 종류에 둘이면 조용히 하나가 버려지므로 기동에서 터뜨린다. */
    private val byDestination: Map<String, Map<String, MessageConsumer>> = consumers
        .groupBy { it.destination }
        .mapValues { (destination, list) ->
            val duplicated = list.groupBy { it.eventType }.filterValues { it.size > 1 }
            require(duplicated.isEmpty()) { "큐 $destination 의 소비자 eventType 이 겹칩니다: ${duplicated.keys}" }
            list.associateBy { it.eventType }
        }

    // 꺼져 있으면 끝까지 안 만든다. 검사는 컨텍스트를 여러 벌 캐시하고 그것들은 JVM 이 끝날
    // 때까지 안 닫히므로, 즉시 만들면 안 쓰는 것이 컨텍스트 수만큼 남는다
    private val executor by lazy { Executors.newVirtualThreadPerTaskExecutor() }

    /** long polling 대기에 왕복 여유를 더한 값. 대기보다 짧으면 정상 수신이 실패로 잡힌다. */
    private val receiveTimeout: Duration = properties.listener.waitTime.plus(RECEIVE_MARGIN)

    @Volatile
    private var running = false

    override fun isRunning() = running

    override fun start() {
        if (!properties.listener.enabled) {
            log.info("SQS 수신 꺼짐 — aws.sqs.listener.enabled=false")
            return
        }
        val targets = byDestination.keys.filter { it in queueUrls.configured() }
        val unconfigured = byDestination.keys - queueUrls.configured()
        if (unconfigured.isNotEmpty()) {
            // 소비자는 있는데 큐 이름이 설정에 없다. 조용히 안 받는 것보다 드러내는 편이 낫다
            log.error("소비자가 있는데 큐 설정이 없습니다: {}", unconfigured)
        }
        running = true
        targets.forEach { destination -> executor.execute { pollForever(destination) } }
        log.info("SQS 수신 시작: {}", targets)
    }

    override fun stop() {
        if (!running) return
        running = false
        executor.shutdownNow()
        // 처리 중이던 메시지는 지워지지 않으므로 visibility 가 지나면 다시 배달된다
        executor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    private fun pollForever(destination: String) {
        while (running) {
            runCatching { poll(destination) }
                .onFailure { e ->
                    // 권한·네트워크로 폴링 자체가 안 되는 구간이다. 쉬지 않으면 로그가 초당 수십 줄이다
                    log.warn("SQS 수신 실패: destination={}, exception={}", destination, e.javaClass.simpleName)
                    if (running) Thread.sleep(properties.listener.errorBackoff)
                }
        }
    }

    private fun poll(destination: String) {
        val url = queueUrls.urlOf(destination)
        val received = client.receiveMessage { request ->
            request.queueUrl(url)
                .maxNumberOfMessages(properties.listener.batch)
                .waitTimeSeconds(properties.listener.waitTime.toSeconds().toInt())
                // **클라이언트 기본 상한을 여기서만 늘린다.** 기본값은 발행(트랜잭션 안에서
                // 도는 왕복) 기준이라 long polling 대기보다 짧다. 그대로 두면 **빈 큐의
                // 정상 long poll 이 타임아웃으로 잡혀** 폴링 실패로 세고 백오프까지 탄다 --
                // 오류처럼 안 보이고 리스너만 느려진다
                .overrideConfiguration { override ->
                    override.apiCallAttemptTimeout(receiveTimeout).apiCallTimeout(receiveTimeout)
                }
        }.messages()

        received.forEach { message -> handle(destination, url, message) }
    }

    private fun handle(destination: String, url: String, message: Message) {
        val parsed = runCatching { objectMapper.readValue(message.body(), OutboxMessage::class.java) }.getOrNull()
        if (parsed == null) {
            // **안 지운다.** 재배달 상한을 넘겨 DLQ 로 가야 사람이 본다. 여기서 지우면 조용히 사라진다
            log.error("SQS 메시지를 못 읽었습니다: destination={}", destination)
            return
        }

        val consumer = byDestination[destination]?.get(parsed.eventType)
        if (consumer == null) {
            // 배포 중에 옛 인스턴스가 모르는 종류를 만날 수 있다. 삼키지 않고 두면
            // 새 인스턴스가 집거나, 아무도 못 집으면 DLQ 로 간다
            log.error(
                "모르는 이벤트 종류입니다: destination={}, eventType={}, eventId={}",
                destination,
                parsed.eventType,
                parsed.eventId,
            )
            return
        }

        runCatching { consumer.consume(parsed) }
            .onSuccess { client.deleteMessage { it.queueUrl(url).receiptHandle(message.receiptHandle()) } }
            .onFailure { e ->
                // **예외를 통째로 안 남긴다.** 모든 도메인의 실패가 지나는 자리라 그 예외가
                // 무엇을 안고 오는지 모른다. 무엇이 터졌는지는 소비자가 자기 어휘로 남긴다
                log.warn(
                    "SQS 메시지 처리 실패, 재배달을 기다립니다: destination={}, eventType={}, eventId={}, exception={}",
                    destination,
                    parsed.eventType,
                    parsed.eventId,
                    e.javaClass.simpleName,
                )
            }
    }

    companion object {
        private const val SHUTDOWN_WAIT_SECONDS = 5L
        private val RECEIVE_MARGIN: Duration = Duration.ofSeconds(10)
    }
}
