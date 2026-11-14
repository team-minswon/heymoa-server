package com.heymoa.notification.domain

import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationChannel.WEB
import com.heymoa.notification.domain.NotificationKind.ANALYSIS_READY
import com.heymoa.notification.domain.NotificationKind.INQUIRY_ANSWERED
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.notification.domain.NotificationKind.SUBSCRIPTION_BILLING_STOPPED
import com.heymoa.notification.domain.NotificationKind.SUBSCRIPTION_ENDED_UNPAID
import com.heymoa.notification.domain.NotificationKind.SUBSCRIPTION_PAYMENT_DECLINED
import com.heymoa.notification.domain.NotificationKind.WORKSPACE_INVITATION
import com.heymoa.notification.domain.NotificationPolicy.Category
import com.heymoa.notification.domain.NotificationPolicy.Nature
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class NotificationSettingsTest :
    DescribeSpec({
        val bools = listOf(false, true)

        /** 이슈의 식을 그대로 옮긴 기대값. 제공하지 않는 채널은 받지 않는다. */
        fun expected(
            policy: NotificationPolicy,
            channel: NotificationChannel,
            choice: Boolean,
            muteAll: Boolean,
            muteEmail: Boolean,
        ) = channel in policy.channels &&
            when (channel) {
                WEB -> policy.required || (choice && !muteAll)
                EMAIL -> policy.required || (choice && !muteEmail)
            }

        describe("유효 설정은") {
            it("정책 표의 모든 종류×채널×전체 끄기×메일 끄기×저장된 선택(없음·켬·끔)에서 식과 같다") {
                for (kind in NotificationKind.entries) {
                    for (channel in NotificationChannel.entries) {
                        for (muteAll in bools) {
                            for (muteEmail in bools) {
                                for (stored in listOf(null, true, false)) {
                                    val owner = kind.policy.settingOwner ?: kind
                                    val choices = stored?.let { mapOf((owner to channel) to it) } ?: emptyMap()
                                    val settings = NotificationSettings(muteAll, muteEmail, choices)
                                    val choice = kind.policy.required || (stored ?: (channel in owner.policy.defaultOn))
                                    withClue("$kind $channel muteAll=$muteAll muteEmail=$muteEmail stored=$stored") {
                                        settings.receives(kind, channel) shouldBe
                                            expected(kind.policy, channel, choice, muteAll, muteEmail)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            it("표에 없는 가짜 필수·선택 종류에서도 식과 같다") {
                val fakes = listOf(
                    NotificationPolicy.required(Category.WORKSPACE, Nature.ACTION_REQUIRED, setOf(WEB, EMAIL)),
                    NotificationPolicy.optional(Category.MEETING, Nature.INFORMATIONAL, setOf(WEB, EMAIL)),
                    NotificationPolicy.optional(Category.MEETING, Nature.INFORMATIONAL, setOf(WEB)),
                )
                for (policy in fakes) {
                    for (channel in NotificationChannel.entries) {
                        for (choice in bools) {
                            for (muteAll in bools) {
                                for (muteEmail in bools) {
                                    withClue("$policy $channel choice=$choice muteAll=$muteAll muteEmail=$muteEmail") {
                                        policy.receives(channel, choice, muteAll, muteEmail) shouldBe
                                            expected(policy, channel, choice, muteAll, muteEmail)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        describe("정책 표의 기본값은") {
            it("중지된 회의 메일(리마인더·자동 종료 안내)과 문의 답변만 메일이 기본 켜짐이다") {
                val defaults = NotificationSettings()
                NotificationKind.entries.filter { !it.policy.required && defaults.choice(it, EMAIL) }
                    .toSet() shouldBe setOf(MEETING_PAUSED_REMINDER, MEETING_AUTO_ENDED, INQUIRY_ANSWERED)
                defaults.choice(INQUIRY_ANSWERED, WEB) shouldBe true
            }

            it("그 밖의 선택 종류는 제공하는 채널에서 웹 켜짐·메일 꺼짐이다") {
                val defaults = NotificationSettings()
                NotificationKind.entries
                    .filter {
                        !it.policy.required &&
                            it !in setOf(MEETING_PAUSED_REMINDER, MEETING_AUTO_ENDED, INQUIRY_ANSWERED)
                    }
                    .forEach { kind ->
                        defaults.choice(kind, WEB) shouldBe (WEB in kind.policy.channels)
                        defaults.choice(kind, EMAIL) shouldBe false
                    }
            }

            it("새로 더하는 가짜 선택 종류는 웹 켜짐·메일 꺼짐이다") {
                NotificationPolicy.optional(Category.MEETING, Nature.INFORMATIONAL, setOf(WEB, EMAIL))
                    .defaultOn shouldBe setOf(WEB)
                NotificationPolicy.optional(Category.WORKSPACE, Nature.ACTION_REQUIRED, setOf(EMAIL))
                    .defaultOn shouldBe emptySet()
            }
        }

        describe("인앱 알림 모두 끄기는") {
            it("켜도 메일은 그대로 나가고 인앱만 꺼진다") {
                val inAppOff = NotificationSettings(muteAll = true)

                inAppOff.receives(MEETING_PAUSED_REMINDER, EMAIL) shouldBe true
                inAppOff.receives(MEETING_AUTO_ENDED, EMAIL) shouldBe true
                inAppOff.receives(ANALYSIS_READY, WEB) shouldBe false
            }

            it("메일 모두 끄기는 인앱을 가리지 않는다") {
                val mailOff = NotificationSettings(muteEmail = true)

                mailOff.receives(ANALYSIS_READY, WEB) shouldBe true
                mailOff.receives(MEETING_PAUSED_REMINDER, EMAIL) shouldBe false
            }
        }

        describe("두 전체 끄기를") {
            it("켰다 풀면 종류별 선택이 그대로 돌아온다") {
                val chosen = NotificationSettings(choices = mapOf((MEETING_PAUSED_REMINDER to EMAIL) to false))
                val muted = chosen.copy(muteAll = true, muteEmail = true)

                muted.receives(MEETING_PAUSED_REMINDER, EMAIL) shouldBe false
                muted.choice(MEETING_PAUSED_REMINDER, EMAIL) shouldBe false
                muted.receives(WORKSPACE_INVITATION, EMAIL) shouldBe true

                val unmuted = muted.copy(muteAll = false, muteEmail = false)
                unmuted shouldBe chosen
                NotificationSettings().copy(muteAll = true).copy(muteAll = false)
                    .receives(MEETING_PAUSED_REMINDER, EMAIL) shouldBe true
            }
        }

        describe("중지된 회의 메일은") {
            it("리마인더의 메일을 끄면 자동 종료 안내도 꺼진다") {
                val off = NotificationSettings(choices = mapOf((MEETING_PAUSED_REMINDER to EMAIL) to false))

                off.receives(MEETING_AUTO_ENDED, EMAIL) shouldBe false
                NotificationSettings().receives(MEETING_AUTO_ENDED, EMAIL) shouldBe true
            }

            it("설정 화면에 한 줄로만 나온다") {
                NotificationSettings.items shouldBe
                    listOf(
                        WORKSPACE_INVITATION,
                        ANALYSIS_READY,
                        MEETING_PAUSED_REMINDER,
                        INQUIRY_ANSWERED,
                        SUBSCRIPTION_ENDED_UNPAID,
                        SUBSCRIPTION_BILLING_STOPPED,
                        SUBSCRIPTION_PAYMENT_DECLINED,
                    )
            }
        }

        describe("바꿀 수 있는 항목은") {
            it("필수 종류·제공하지 않는 채널·설정을 따르는 종류를 빼고 선택 종류의 제공 채널뿐이다") {
                WORKSPACE_INVITATION.policy.isChangeable(WEB) shouldBe false
                WORKSPACE_INVITATION.policy.isChangeable(EMAIL) shouldBe false
                MEETING_PAUSED_REMINDER.policy.isChangeable(WEB) shouldBe false
                MEETING_PAUSED_REMINDER.policy.isChangeable(EMAIL) shouldBe true
                MEETING_AUTO_ENDED.policy.isChangeable(EMAIL) shouldBe false
                // 갱신 거절 종료 알림은 필수라 끌 수 없고 메일은 없다(APP-1560)
                SUBSCRIPTION_ENDED_UNPAID.policy.isChangeable(WEB) shouldBe false
                SUBSCRIPTION_ENDED_UNPAID.policy.channels shouldBe setOf(WEB)
                // 결제자가 떠나 청구가 멈춘 알림도 같다(APP-1588)
                SUBSCRIPTION_BILLING_STOPPED.policy.isChangeable(WEB) shouldBe false
                SUBSCRIPTION_BILLING_STOPPED.policy.channels shouldBe setOf(WEB)
                // 갱신 거절로 미납 유예가 시작된 알림은 필수이고 메일도 간다(APP-1623)
                SUBSCRIPTION_PAYMENT_DECLINED.policy.isChangeable(EMAIL) shouldBe false
                SUBSCRIPTION_PAYMENT_DECLINED.policy.channels shouldBe setOf(WEB, EMAIL)
            }
        }
    })
