package com.heymoa.proposal.presentation.api.dto

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventType
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import jakarta.validation.Validation
import org.slf4j.LoggerFactory

/**
 * `List<@Valid T>` 는 **`-Xemit-jvm-type-annotations` 가 있어야 검증됩니다.** Kotlin 은 기본으로 타입
 * 인자 위 애노테이션을 바이트코드에 안 써서, 플래그를 빼면 Hibernate Validator 가 안쪽을 조용히
 * 건너뜁니다 (APP-677 이 그 상태를 봤고, APP-681 이 플래그를 켰습니다).
 *
 * 두 짝입니다. 앞은 플래그가 빠지면 빨개지고, 뒤는 누가 `@field:Valid` 를 컨테이너에 되돌리면 빨개집니다.
 * 운영에서 `events` 로 HV000271 이 났습니다.
 */
class AppendRelationEventsRequestTest :
    DescribeSpec({
        val request = AppendRelationEventsRequest(
            cycleKey = "0HZXA1B2C3D4E",
            events = listOf(
                RelationEventRequest(
                    type = RelationEventType.ASSERTED,
                    actor = RelationEventActor.AI,
                    source = RelationEndpointRequest(proposalId = "0HZXA1B2C3D4F", revision = 0),
                    target = RelationEndpointRequest(proposalId = "0HZXA1B2C3D4G", revision = 1),
                    kind = "DEPENDS_ON",
                    definitionVersion = 1,
                    label = "의존",
                ),
            ),
        )

        it("리스트 안쪽 중첩 필드 위반을 경로째로 잡는다") {
            Validation.buildDefaultValidatorFactory().use { factory ->
                val violations = factory.validator.validate(request)

                violations.map { it.propertyPath.toString() } shouldContain "events[0].source.revision"
            }
        }

        it("컨테이너 위 @Valid 경고(HV000271)를 남기지 않는다") {
            val logger = LoggerFactory.getLogger("org.hibernate.validator") as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            try {
                Validation.buildDefaultValidatorFactory().use { it.validator.validate(request) }
            } finally {
                logger.detachAppender(appender)
            }

            appender.list.count { "HV000271" in it.formattedMessage } shouldBe 0
        }
    })
