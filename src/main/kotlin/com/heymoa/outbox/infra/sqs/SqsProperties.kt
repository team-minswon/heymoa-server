package com.heymoa.outbox.infra.sqs

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * @property region 큐가 사는 리전
 * @property queues **논리 이름 → 실제 큐 이름.** 코드는 논리 이름만 알고, 큐를 옮기면 여기만
 *   바뀐다. 비어 있으면 발행도 수신도 안 한다 -- 큐 없이 뜨는 경로가 그것이다
 * @property endpoint **검사용 seam.** 비면 실제 AWS 로 간다. 값이 있으면 그 주소로 보내고
 *   자격 증명도 가짜를 쓴다 -- SQS 호환 컨테이너를 띄워 실제 소켓으로 검사하려는 자리다
 * @property listener 수신 쪽 노브
 */
@ConfigurationProperties("aws.sqs")
data class SqsProperties(
    val region: String,
    val queues: Map<String, String> = emptyMap(),
    val endpoint: String? = null,
    val listener: ListenerProperties,
) {
    /**
     * @property enabled 끄면 폴링을 아예 안 건다. 검사와 로컬에서 큐 없이 도는 길이다
     * @property waitTime long polling 대기. SQS 최댓값이 20초이고, 짧게 잡으면 빈 수신에 과금된다
     * @property batch 한 번에 받는 최대 건수. **하나가 일 하나**라 여럿을 받아 놓고 하나에서
     *   죽으면 나머지가 visibility 만료를 기다린다
     * @property errorBackoff 폴링 자체가 실패했을 때(권한·네트워크) 다음 시도까지. 없으면
     *   권한이 없는 동안 로그가 초당 수십 줄이 된다
     */
    data class ListenerProperties(
        val enabled: Boolean,
        val waitTime: Duration,
        val batch: Int,
        val errorBackoff: Duration,
    )
}
