package com.heymoa.note.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class PausedMeetingFollowupTest :
    DescribeSpec({
        val t0 = Instant.parse("2026-10-20T07:20:00Z")
        val base = Instant.parse("2026-10-23T07:20:00Z")
        val row = PausedMeetingFollowup(
            id = "F", noteId = "N", pauseSessionId = "S", pausedAt = t0, recipientUserId = "U",
            reminderDueAt = t0.plusSeconds(86_400), reminder = FollowupMailState.pending(t0.plusSeconds(86_400)),
            baseAutoEndDueAt = base, autoEndDueAt = base, autoEndAnnounced = null,
            autoEndStatus = AutoEndStatus.PENDING, autoEndReason = null, autoEndGraceAt = null, autoEndedAt = null,
            notice = null, closedAt = null, closedReason = null, createdAt = t0,
        )

        describe("리마인더 마감") {
            it("예고하면 자동 종료를 열어 두고 기한을 마감 + 1영업일 쪽으로만 올린다") {
                val later = base.plusSeconds(3_600)
                val settled = row.settleReminder(FollowupMailStatus.SENT, null, t0, announced = true, graceDue = later)

                settled.autoEndStatus shouldBe AutoEndStatus.PENDING
                settled.autoEndDueAt shouldBe later
                settled.reminder.settledAt shouldBe t0
            }
            it("기한은 줄지 않는다") {
                row.settleReminder(
                    FollowupMailStatus.SENT,
                    null,
                    t0,
                    true,
                    base.minusSeconds(3_600),
                ).autoEndDueAt shouldBe
                    base
            }
            it("예고하지 않으면 같은 자리에서 자동 종료를 not_announced 로 닫는다") {
                val settled = row.settleReminder(
                    FollowupMailStatus.SKIPPED,
                    "muted",
                    t0,
                    announced = false,
                    graceDue = base,
                )

                settled.autoEndStatus shouldBe AutoEndStatus.SKIPPED
                settled.autoEndReason shouldBe PausedMeetingFollowup.NOT_ANNOUNCED
            }
        }

        describe("이월") {
            it("마감하지 않고 다음 시도만 옮기며 접수 표식을 지운다") {
                val deferred = row.reminder.queued(t0).deferred(base, "daily_cap")

                deferred.status shouldBe FollowupMailStatus.PENDING
                deferred.settledAt shouldBe null
                deferred.queuedAt shouldBe null
                deferred.nextAttemptAt shouldBe base
            }
        }

        describe("완충") {
            it("행당 한 번이고 기한을 줄이지 않는다") {
                val graced = row.graced(base.minusSeconds(60))

                graced.autoEndDueAt shouldBe base
                shouldThrow<IllegalStateException> { graced.graced(base.plusSeconds(60)) }
            }
        }

        describe("중지 일수") {
            it("KST 날짜 차이이고 같은 날이어도 1일째다") {
                PausedMeetingFollowup.idleDays(t0, t0.plusSeconds(60)) shouldBe 1
                PausedMeetingFollowup.idleDays(t0, base) shouldBe 3
            }
        }
    })
