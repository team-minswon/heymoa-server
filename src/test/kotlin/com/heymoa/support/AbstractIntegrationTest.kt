package com.heymoa.support

import com.heymoa.support.mockserver.MockServerInitializer
import com.heymoa.support.mockserver.MockServerResetExtension
import com.heymoa.support.postgres.PostgresContainerInitializer
import com.heymoa.support.postgres.PostgresDataCleanupExtension
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.TestConstructor

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = [PostgresContainerInitializer::class, MockServerInitializer::class])
@ExtendWith(PostgresDataCleanupExtension::class, MockServerResetExtension::class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
abstract class AbstractIntegrationTest
