package com.heymoa.shared.infra

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class BillingPropertiesTest :
    DescribeSpec({
        describe("집행 목록은") {
            it("비면 어느 공간도, id 목록이면 그 공간만, * 면 모든 공간을 대상으로 본다") {
                BillingProperties().enforces("0WORKSPACE001") shouldBe false
                BillingProperties(enforcedWorkspaceIds = setOf("0WORKSPACE001")).run {
                    enforces("0WORKSPACE001") shouldBe true
                    enforces("0WORKSPACE002") shouldBe false
                }
                BillingProperties(enforcedWorkspaceIds = setOf(BillingProperties.ALL_WORKSPACES))
                    .enforces("0WORKSPACE002") shouldBe true
            }

            it("* 와 공간 id 를 섞으면 거절한다") {
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(enforcedWorkspaceIds = setOf(BillingProperties.ALL_WORKSPACES, "0WORKSPACE001"))
                }
            }
        }

        describe("결과를 모르는 승인의 다음 조회 시각은") {
            val sent = Instant.parse("2026-11-13T00:00:00Z")
            fun BillingProperties.offsetsFrom(vararg minutesAfter: Long) = minutesAfter.map {
                Duration.between(sent, nextChargeLookupAt(sent, sent + Duration.ofMinutes(it))).toMinutes()
            }

            fun BillingProperties.secondsFrom(vararg secondsAfter: Long) = secondsAfter.map {
                Duration.between(sent, nextChargeLookupAt(sent, sent + Duration.ofSeconds(it))).seconds
            }

            it("첫 전송 뒤 45·75·105초, 3·6·10분이고 그 뒤는 10분 간격이며 집은 횟수와 무관하다") {
                BillingProperties().secondsFrom(0, 45, 75, 104, 105, 180, 360, 600, 900, 1200, 3540) shouldBe
                    listOf(45L, 75L, 105L, 105L, 180L, 360L, 600L, 1200L, 1200L, 1800L, 3600L)
            }

            it("수동 확인 경계를 건너뛰지 않는다") {
                BillingProperties(unknownAlertAfter = Duration.ofMinutes(7)).offsetsFrom(2, 3, 6, 7) shouldBe
                    listOf(3L, 6L, 7L, 10L)
                // 이른 조회도 경계를 넘지 않는다
                BillingProperties(unknownRecheck = Duration.ofMinutes(1), unknownAlertAfter = Duration.ofMinutes(1))
                    .secondsFrom(45) shouldBe listOf(60L)
            }

            it("간격 단위를 줄이면 같은 비율로 줄어든다") {
                val fast =
                    BillingProperties(
                        unknownRecheck = Duration.ofSeconds(2),
                        unknownAlertAfter = Duration.ofSeconds(20),
                        earlyChargeLookups = listOf(Duration.ofSeconds(1), Duration.ofSeconds(3)),
                    )
                fast.secondsFrom(0, 1, 3, 7) shouldBe listOf(1L, 3L, 6L, 12L)
            }

            it("이른 조회가 오름차순이 아니거나 분 단위 조회와 겹치면 기동을 거절한다") {
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(earlyChargeLookups = listOf(Duration.ofSeconds(75), Duration.ofSeconds(45)))
                }
                shouldThrow<IllegalArgumentException> { BillingProperties(earlyChargeLookups = listOf(Duration.ZERO)) }
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(earlyChargeLookups = listOf(Duration.ofMinutes(3)))
                }
                shouldThrow<IllegalArgumentException> { BillingProperties(unknownRecheck = Duration.ofSeconds(2)) }
            }
        }

        describe("망취소 시각은") {
            it("망취소 시작이 0·음수이거나 유효 시간보다 길거나 같으면 기동을 거절한다") {
                shouldThrow<IllegalArgumentException> { BillingProperties(netCancelAfter = Duration.ZERO) }
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(netCancelAfter = Duration.ofHours(1), netCancelWindow = Duration.ofHours(1))
                }
                BillingProperties().run {
                    netCancelAfter shouldBe Duration.ofSeconds(90)
                    netCancelWindow shouldBe Duration.ofHours(1)
                }
            }
        }

        describe("갱신 기한은") {
            it("갱신 틈보다 짧으면 기동을 거절하고 같거나 길면 뜬다") {
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(renewalGap = Duration.ofMinutes(5), renewalOverdueAfter = Duration.ofMinutes(4))
                }
                BillingProperties(renewalGap = Duration.ofMinutes(5), renewalOverdueAfter = Duration.ofMinutes(5))
                    .renewalOverdueAfter shouldBe Duration.ofMinutes(5)
            }
        }

        describe("결과 불명 설정은") {
            it("다시 조회하는 간격이 0 이거나 음수면 기동을 거절한다") {
                shouldThrow<IllegalArgumentException> { BillingProperties(unknownRecheck = Duration.ZERO) }
                shouldThrow<IllegalArgumentException> { BillingProperties(unknownRecheck = Duration.ofSeconds(-1)) }
            }

            it("수동 확인 시한이 다시 조회하는 간격보다 짧으면 기동을 거절하고 같거나 길면 뜬다") {
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(unknownRecheck = Duration.ofMinutes(2), unknownAlertAfter = Duration.ofMinutes(1))
                }
                BillingProperties(unknownRecheck = Duration.ofMinutes(2), unknownAlertAfter = Duration.ofMinutes(2))
                    .unknownAlertAfter shouldBe Duration.ofMinutes(2)
            }
        }
    })
