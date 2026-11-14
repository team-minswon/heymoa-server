package com.heymoa.support

import com.heymoa.support.billing.BillingCollectionTestConfig
import com.heymoa.support.billing.BillingTestConfig
import com.heymoa.support.mockserver.MockServerInitializer
import com.heymoa.support.mockserver.MockServerResetExtension
import com.heymoa.support.postgres.PostgresContainerInitializer
import com.heymoa.support.postgres.PostgresDataCleanupExtension
import com.heymoa.support.postgres.TranscriptAnalysisPublishDrainExtension
import com.heymoa.support.soniox.MockSonioxInitializer
import com.heymoa.support.soniox.MockSonioxResetExtension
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
 * 여기로 올려도 안전한 이유 둘. 테스트 기본 구현이 `LoggingEmailSender` 라 가리는
 * 것이 없고, 쓰는 쪽이 전부 `@BeforeEach` 에서 `reset()` 을 부른다 — 컨텍스트를 공유해도
 * 앞 검사의 메일이 넘어오지 않는다.
 *
 * **[AbstractApiTest] 와 컨텍스트 한 벌을 나눈다.** 그래서 서비스만 부르는 통합 검사도 포트를 열고
 * Soniox 목을 띄운다. 따로 두면 캐시 키가 갈라져 JPA·Flyway·Security 전체 기동이 한 번 더 든다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ContextConfiguration(
    initializers = [
        PostgresContainerInitializer::class,
        MockSonioxInitializer::class,
        MockServerInitializer::class,
        ValkeyContainerInitializer::class,
    ],
)
@ExtendWith(
    AnalysisDispatchDrainExtension::class,
    TranscriptAnalysisPublishDrainExtension::class,
    PostgresDataCleanupExtension::class,
    ValkeyDataCleanupExtension::class,
    MockSonioxResetExtension::class,
    MockServerResetExtension::class,
)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(
    RecordingInvitationEmailSenderConfig::class,
    InMemoryNoteShareMailPdfStoreConfig::class,
    RecordingBrokerChannelConfig::class,
    DirectMessageProducerConfig::class,
    BillingTestConfig::class,
    OperatorTestConfig::class,
    BillingCollectionTestConfig::class,
)
abstract class AbstractIntegrationTest
