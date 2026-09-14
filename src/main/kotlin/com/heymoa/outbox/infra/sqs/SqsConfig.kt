package com.heymoa.outbox.infra.sqs

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Lazy
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsClient
import java.net.URI
import java.time.Duration

/**
 * SQS 클라이언트 하나.
 *
 * 자격 증명은 SDK 기본 체인에 맡긴다 -- 프로덕션은 ECS 태스크 롤이 임시 자격증명을 준다.
 * 액세스 키를 만들지 않는다. S3·SES 어댑터와 같은 관례다.
 *
 * **상한을 박는다.** 발행은 아웃박스 poller 의 **DB 트랜잭션 안에서** 일어나므로, SQS 가 응답을
 * 안 주면 그 시간만큼 DB 커넥션을 붙잡는다. 상한이 없으면 큐 장애가 커넥션 고갈로 번져
 * 「큐와 무관한 기능은 산다」가 깨진다.
 */
@Configuration
@EnableConfigurationProperties(SqsProperties::class)
class SqsConfig {
    /**
     * **`@Lazy` 다.** 실제 클라이언트는 Apache HTTP 클라이언트와 커넥션 풀을 든다. 검사는
     * Spring 컨텍스트를 여러 벌 캐시해 두므로, 즉시 만들면 **안 쓰는 클라이언트가 컨텍스트
     * 수만큼** 뜬다. 큐를 안 쓰는 환경에서는 끝까지 안 만들어진다 -- S3·SES 어댑터가 `by lazy`
     * 로 하는 것과 같다.
     */
    @Bean
    @Lazy
    fun sqsClient(properties: SqsProperties): SqsClient = build(properties)

    companion object {
        /**
         * 검사가 Spring 없이도 같은 클라이언트를 만들 수 있게 companion 으로 연다.
         * 검사가 자기 빌더를 따로 쓰면 타임아웃 같은 실제 설정을 안 지나간다.
         */
        fun build(properties: SqsProperties): SqsClient = SqsClient.builder()
            .region(Region.of(properties.region))
            .apply {
                properties.endpoint?.let { endpointOverride(URI.create(it)) }
                // 컨테이너는 자격 증명을 안 보지만 SDK 는 뭐라도 있어야 서명한다
                if (properties.endpoint != null) {
                    credentialsProvider(
                        StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")),
                    )
                }
            }
            .overrideConfiguration { config ->
                config.apiCallAttemptTimeout(Duration.ofSeconds(3))
                    .apiCallTimeout(Duration.ofSeconds(10))
            }
            .build()
    }
}
