package com.heymoa.support.sqs

import com.heymoa.outbox.infra.sqs.SqsProperties
import org.testcontainers.containers.GenericContainer
import java.time.Duration

/**
 * SQS 를 **목으로 대신하지 않는다.**
 *
 * 목으로는 이 이슈의 핵심인 것들을 존재조차 확인할 수 없다 -- 이름으로 URL 이 풀리는지,
 * 봉투가 그대로 왕복하는지, 처리에 실패한 메시지가 **안 지워지고 다시 배달되는지.**
 *
 * ElasticMQ 를 고른 것은 SQS 하나만 하기 때문이다. LocalStack 은 서비스 전체를 올려 무겁고,
 * 여기서 쓸 것은 큐 넷뿐이다.
 */
object ElasticMqContainer {
    private const val PORT = 9324

    private val CONTAINER = GenericContainer("softwaremill/elasticmq-native:1.6.11")
        .withExposedPorts(PORT)

    init {
        CONTAINER.start()
    }

    fun endpoint(): String = "http://${CONTAINER.host}:${CONTAINER.getMappedPort(PORT)}"

    /**
     * **대기를 줄이지 않는다.** 운영 기본값(20초)과 같게 둬야 「클라이언트 호출 상한이 long
     * polling 대기보다 짧아 정상 수신이 실패로 잡히는」 자리를 검사가 지난다. 메시지가 있으면
     * long poll 은 즉시 돌아오므로 검사가 느려지지도 않는다.
     */
    fun properties(queues: Map<String, String>, waitTime: Duration = Duration.ofSeconds(20)) = SqsProperties(
        region = "ap-northeast-2",
        queues = queues,
        endpoint = endpoint(),
        listener = SqsProperties.ListenerProperties(
            enabled = true,
            waitTime = waitTime,
            batch = 1,
            errorBackoff = Duration.ofMillis(200),
        ),
    )
}
