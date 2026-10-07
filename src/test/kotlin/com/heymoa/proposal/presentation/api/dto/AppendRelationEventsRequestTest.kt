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

/** [com.heymoa.project.presentation.api.dto.ProjectSummaryResultRequestTest] 와 같은 두 짝입니다. 운영에서 `events` 로 HV000271 이 났습니다. */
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
