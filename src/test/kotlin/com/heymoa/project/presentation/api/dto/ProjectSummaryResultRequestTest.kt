package com.heymoa.project.presentation.api.dto

import com.heymoa.project.domain.ProjectSummarySection
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContain
import jakarta.validation.Validation

/**
 * **`@field:Valid` 를 타입 인자(`List<@Valid Statement>`)로 옮기지 마세요. 검증이 조용히 꺼집니다.**
 *
 * Hibernate Validator 가 컨테이너에 붙은 `@Valid` 를 두고 `HV000271` 로 「타입 인자에 달라」고
 * 권합니다. Kotlin 에서 그대로 옮기면 애노테이션이 필드의 제네릭 서명에 안 실려 **안쪽이 전혀
 * 검증되지 않습니다** — 2026-09-22 실측으로 위반이 1건에서 0건이 됐습니다 (APP-677).
 *
 * 경고는 남기고 검증을 지킵니다. 이 검사가 그 선택을 잡아 둡니다 — 옮기는 순간 빨개집니다.
 */
class ProjectSummaryResultRequestTest :
    DescribeSpec({
        it("리스트 안쪽 중첩 필드 위반을 경로째로 잡는다") {
            val request = ProjectSummaryResultRequest(
                statements = listOf(
                    ProjectSummaryResultRequest.Statement(
                        section = ProjectSummarySection.DIRECTION,
                        title = "   ",
                        explanation = "설명",
                        sources = listOf(ProjectSummaryResultRequest.Source.Description(revision = 0)),
                    ),
                ),
                criteria = "원본",
                unavailableReason = null,
            )

            Validation.buildDefaultValidatorFactory().use { factory ->
                val violations = factory.validator.validate(request)

                violations.map { it.propertyPath.toString() } shouldContain "statements[0].title"
            }
        }
    })
