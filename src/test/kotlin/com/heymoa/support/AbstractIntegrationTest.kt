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

/** 테스트 더블은 여기 한 벌만 둡니다. 검사마다 `@Import` 하면 Spring 컨텍스트 캐시 키가 갈라져 컨텍스트가 한 벌씩 더 뜹니다. */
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
