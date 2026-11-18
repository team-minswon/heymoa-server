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
            val schedule = BillingProperties(netCancelAfter = Duration.ofSeconds(60))
            fun BillingProperties.offsetsFrom(vararg minutesAfter: Long, fast: Boolean = false) = minutesAfter.map {
                Duration.between(sent, nextChargeLookupAt(sent, sent + Duration.ofMinutes(it), fast)).toMinutes()
            }

            fun BillingProperties.secondsFrom(vararg secondsAfter: Long, fast: Boolean) = secondsAfter.map {
                Duration.between(sent, nextChargeLookupAt(sent, sent + Duration.ofSeconds(it), fast)).seconds
            }

            it("PG 가 없다고 답하면 첫 전송 뒤 5초 간격으로 보고 망취소 시각을 꼭 지난 뒤 3·6·10분, 그 뒤 10분 간격이다") {
                schedule.secondsFrom(0, 1, 5, 31, 55, 58, 60, 104, 180, 360, 600, 900, 3540, fast = true) shouldBe
                    listOf(5L, 5L, 10L, 35L, 60L, 60L, 180L, 180L, 360L, 600L, 1200L, 1200L, 3600L)
            }

            it("망취소 시각이 간격의 배수가 아니어도 그 시각을 건너뛰지 않는다") {
                BillingProperties(
                    chargeFastLookupInterval = Duration.ofSeconds(7),
                    netCancelAfter = Duration.ofSeconds(60),
                )
                    .secondsFrom(49, 56, 57, fast = true) shouldBe listOf(56L, 60L, 60L)
            }

            it("지난 시각을 몰아서 보지 않고 지금 뒤의 첫 시각으로 넘어간다") {
                schedule.secondsFrom(47, fast = true) shouldBe listOf(50L)
                schedule.secondsFrom(400, fast = false) shouldBe listOf(600L)
            }

            it("PG 에 물어보지 못했으면 빠른 조회 없이 3·6·10분, 그 뒤 10분 간격이다") {
                schedule.secondsFrom(0, 35, 180, 600, fast = false) shouldBe listOf(180L, 180L, 360L, 1200L)
            }

            it("수동 확인 경계와 자동 확인이 끝나는 시각을 건너뛰지 않는다") {
                BillingProperties(unknownAlertAfter = Duration.ofMinutes(7)).offsetsFrom(2, 3, 6, 7) shouldBe
                    listOf(3L, 6L, 7L, 10L)
                BillingProperties(netCancelWindow = Duration.ofMinutes(45)).offsetsFrom(40, 44) shouldBe
                    listOf(45L, 45L)
            }

            it("간격 단위를 줄이면 같은 비율로 줄어든다") {
                val fast =
                    BillingProperties(
                        unknownRecheck = Duration.ofSeconds(2),
                        unknownAlertAfter = Duration.ofSeconds(20),
                        chargeFastLookupInterval = Duration.ofSeconds(1),
                        netCancelAfter = Duration.ofSeconds(3),
                    )
                fast.secondsFrom(0, 1, 2, 3, 7, fast = true) shouldBe listOf(1L, 2L, 3L, 6L, 12L)
            }

            it("빠른 조회 간격이 0 이거나 망취소 시각보다 길거나, 망취소 시각이 분 단위 첫 조회보다 늦으면 기동을 거절한다") {
                shouldThrow<IllegalArgumentException> { BillingProperties(chargeFastLookupInterval = Duration.ZERO) }
                shouldThrow<IllegalArgumentException> {
                    BillingProperties(
                        chargeFastLookupInterval = Duration.ofSeconds(60),
                        netCancelAfter = Duration.ofSeconds(60),
                    )
                }
                shouldThrow<IllegalArgumentException> { BillingProperties(netCancelAfter = Duration.ofMinutes(3)) }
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
                    netCancelAfter shouldBe Duration.ofSeconds(60)
                    chargeFastLookupInterval shouldBe Duration.ofSeconds(5)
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
