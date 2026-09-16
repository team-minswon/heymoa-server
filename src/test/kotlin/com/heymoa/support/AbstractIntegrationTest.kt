package com.heymoa.support

import com.heymoa.support.mockserver.MockServerInitializer
import com.heymoa.support.mockserver.MockServerResetExtension
import com.heymoa.support.postgres.PostgresContainerInitializer
import com.heymoa.support.postgres.PostgresDataCleanupExtension
import com.heymoa.support.postgres.TranscriptAnalysisPublishDrainExtension
import com.heymoa.support.sqs.DirectMessageProducerConfig
import com.heymoa.support.valkey.ValkeyContainerInitializer
import com.heymoa.support.valkey.ValkeyDataCleanupExtension
import com.heymoa.support.ws.RecordingBrokerChannelConfig
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.TestConstructor

/**
 * **테스트 더블을 여기 한 벌만 둔다.** 이걸 쓰는 검사가 각자 `@Import` 하면 그때마다 Spring
 * 컨텍스트 캐시 키가 갈라져 **컨텍스트가 한 벌씩 더 뜬다** — 실측으로 이 `@Import` 하나가
 * 세 파일에 흩어져 컨텍스트 셋을 만들고 있었다.
 *
 * 여기로 올려도 안전한 이유 둘. 테스트 기본 구현이 `LoggingInvitationEmailSender` 라 가리는
 * 것이 없고, 쓰는 쪽이 전부 `@BeforeEach` 에서 `reset()` 을 부른다 — 컨텍스트를 공유해도
 * 앞 검사의 메일이 넘어오지 않는다.
 */
@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(
    initializers = [
        PostgresContainerInitializer::class,
        MockServerInitializer::class,
        ValkeyContainerInitializer::class,
    ],
)
@ExtendWith(
    AnalysisDispatchDrainExtension::class,
    TranscriptAnalysisPublishDrainExtension::class,
    PostgresDataCleanupExtension::class,
    ValkeyDataCleanupExtension::class,
    MockServerResetExtension::class,
)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(
    RecordingInvitationEmailSenderConfig::class,
    RecordingBrokerChannelConfig::class,
    DirectMessageProducerConfig::class,
)
abstract class AbstractIntegrationTest
