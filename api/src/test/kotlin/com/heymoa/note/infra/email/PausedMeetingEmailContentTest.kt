package com.heymoa.note.infra.email

import com.heymoa.note.application.MeetingAutoEndNoticeEmail
import com.heymoa.note.application.PausedMeetingReminderEmail
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.shared.infra.email.emailTemplateEngine
import com.heymoa.shared.infra.email.withoutMsoComments
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class PausedMeetingEmailContentTest :
    DescribeSpec({
        val engine = emailTemplateEngine()
        val reminderContent = PausedMeetingReminderEmailContent(engine)
        val noticeContent = MeetingAutoEndNoticeEmailContent(engine)
        val links = UnsubscribeLinks(
            "https://heymoa.app/unsubscribe?t=tok",
            "https://api.heymoa.app/v1/mail/unsubscribe?t=tok",
        )
        val settingsUrl = "https://heymoa.app/settings/notifications?utm_source=heymoa&utm_medium=email" +
            "&utm_campaign=paused-meeting-reminder"
        val noteUrl = "https://heymoa.app/w/W/notes/N?utm_source=heymoa&utm_medium=email" +
            "&utm_campaign=paused-meeting-reminder"

        fun reminder(autoEndAt: Instant? = Instant.parse("2026-10-23T07:20:00Z"), title: String = "주간 제품 회의") =
            PausedMeetingReminderEmail(
                followupId = "F",
                to = "minsu@example.com",
                workspaceName = "제품팀",
                noteTitle = title,
                pausedAt = Instant.parse("2026-10-20T07:20:00Z"),
                idleDays = 1,
                autoEndAt = autoEndAt,
                noteUrl = noteUrl,
                unsubscribe = links,
                settingsUrl = settingsUrl,
            )

        val notice = MeetingAutoEndNoticeEmail(
            followupId = "F",
            to = "minsu@example.com",
            workspaceName = "제품팀",
            noteTitle = "주간 제품 회의",
            pausedAt = Instant.parse("2026-10-20T07:20:00Z"),
            endedAt = Instant.parse("2026-10-23T07:20:00Z"),
            businessDays = 3,
            noteUrl = noteUrl,
            unsubscribe = links,
            settingsUrl = settingsUrl,
        )

        // 홍보·재방문 권유·효익·내부 처리 순서 문구가 새지 않는다(PRO-67 문구 축소 2026-10-22)
        val forbidden = listOf("확인하세요", "보강", "화자 나누기", "다시 방문", "놓치지", "지금 바로", "새 기능")

        describe("리마인더") {
            it("제목줄은 [HeyMoa] 접두어와 따옴표 친 회의 제목이다") {
                reminderContent.subject(reminder()) shouldBe "[HeyMoa] \"주간 제품 회의\" 회의가 아직 종료되지 않았습니다"
            }
            it("예고된 회의는 확정한 날짜·시각이 든 예정 줄 한 줄을 싣는다") {
                val html = reminderContent.html(reminder())

                html shouldContain "회의가 1일째 일시정지 상태입니다"
                html shouldContain "계속 일시정지 상태라면 <span style=\"white-space:nowrap\">10월 23일(금) 오후 4시 20분</span> 이후"
                reminderContent.preheader(reminder()) shouldBe
                    "계속 일시정지 상태라면 10월 23일(금) 오후 4시 20분 이후 자동 종료될 예정입니다. 10월 20일(화) 오후 4시 20분부터 일시정지 상태입니다."
            }
            it("예고하지 않은 회의에는 예정 줄이 없다") {
                val html = reminderContent.html(reminder(autoEndAt = null))

                html shouldNotContain "자동 종료될"
                reminderContent.text(reminder(autoEndAt = null)) shouldNotContain "자동 종료"
                reminderContent.preheader(reminder(autoEndAt = null)) shouldBe "10월 20일(화) 오후 4시 20분부터 일시정지 상태입니다(1일째)."
            }
            it("선택 메일 푸터에 종류 설명과 알림 설정·수신거부 링크를 단다 — 수신거부 링크에는 UTM 이 없다") {
                val html = reminderContent.html(reminder())

                html shouldContain PausedMeetingMailText.KIND_NOTICE
                html shouldContain """href="https://heymoa.app/unsubscribe?t=tok""""
                html shouldContain """href="${settingsUrl.replace("&", "&amp;")}" """
                html shouldContain ">${MailLayout.SETTINGS_LABEL}</a>"
                reminderContent.text(reminder()) shouldContain "${MailLayout.SETTINGS_LABEL}: $settingsUrl"
                noticeContent.html(notice) shouldContain ">${MailLayout.SETTINGS_LABEL}</a>"
                html shouldNotContain MailLayout.REQUIRED_NOTICE
                html shouldContain ">회의 열기</a>"
            }
            it("회의 제목의 마크업을 이스케이프하고 제목줄·평문은 한 줄로 접는다") {
                val evil = reminder(title = "회의</td><a href=\"https://evil.example\">x</a>\n가짜 줄")

                reminderContent.html(evil) shouldNotContain "<a href=\"https://evil.example\">"
                reminderContent.subject(evil) shouldNotContain "\n"
                reminderContent.text(evil).lines().none { it == "가짜 줄" } shouldBe true
            }
            it("권유·효익·내부 처리 문구가 없고 템플릿 주석이 새지 않는다") {
                val all = reminderContent.html(reminder()) + reminderContent.text(reminder())
                forbidden.forEach { all shouldNotContain it }
                withoutMsoComments(reminderContent.html(reminder())) shouldNotContain "<!--"
            }
        }

        describe("자동 종료 안내") {
            it("제목·본문·버튼 아래 한 문장이 합의안 그대로다") {
                val html = noticeContent.html(notice)

                noticeContent.subject(notice) shouldBe "[HeyMoa] \"주간 제품 회의\" 회의를 자동으로 종료했습니다"
                html shouldContain "회의를 자동으로 종료했습니다"
                html shouldContain "마지막 일시정지 후 3영업일이 지나 아래 회의를 자동으로 종료하고 분석을 시작했습니다."
                html shouldContain "종료된 회의에는 이어서 녹음할 수 없습니다."
                html shouldContain "10월 23일(금) 오후 4시 20분"
            }
            it("본문 자리에 템플릿 원문이 이스케이프된 채 찍히지 않는다") {
                // 문장 변수를 공통 틀의 본문 자리 이름(`body`)으로 넣으면 틀이 본문 조각 대신 그 문장을 끼워
                // 템플릿 원문(`th:fragment`…)이 글자로 나간다. 문장 포함 단언만으로는 원문 속 같은 문장에 속는다
                val html = noticeContent.html(notice)

                html shouldNotContain "th:fragment"
                html shouldNotContain "&lt;div"
                html shouldContain "<h1"
            }
            it("취소·되돌리기 링크가 없고 권유·효익·내부 처리 문구가 없다") {
                val all = noticeContent.html(notice) + noticeContent.text(notice)
                (forbidden + listOf("취소", "되돌리")).forEach { all shouldNotContain it }
            }
        }
    })
