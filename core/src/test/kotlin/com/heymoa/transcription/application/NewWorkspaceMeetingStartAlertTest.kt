package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.domain.ProjectView
import com.heymoa.shared.infra.NewWorkspaceAlertProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private val NOW = Instant.parse("2026-10-18T12:00:00Z")

class NewWorkspaceMeetingStartAlertTest :
    DescribeSpec({
        val appender = ListAppender<ILoggingEvent>()
        val logger = LoggerFactory.getLogger(NewWorkspaceMeetingStartAlert::class.java) as Logger

        beforeSpec {
            appender.start()
            logger.addAppender(appender)
        }
        afterSpec { logger.detachAppender(appender) }
        beforeEach { appender.list.clear() }

        fun alert(
            workspaceAge: Duration,
            properties: NewWorkspaceAlertProperties = NewWorkspaceAlertProperties(),
            workspaceLookup: () -> Workspace? = {
                Workspace.restore("W1", "팀", null, false, NOW.minus(workspaceAge), NOW)
            },
        ): NewWorkspaceMeetingStartAlert {
            val projects = mockk<ProjectReader> { every { findById("P1") } returns ProjectView("P1", "W1", "프로젝트", 0L) }
            val workspaces = mockk<WorkspaceRepository> { every { findById("W1") } answers { workspaceLookup() } }
            val users = mockk<UserRepository> {
                every { findById("U1") } returns User.restore("U1", "김\n민수", "secret@example.com", null, NOW, NOW)
            }
            val clock = Clock.fixed(NOW, ZoneOffset.UTC)
            return NewWorkspaceMeetingStartAlert(properties, projects, workspaces, users, clock)
        }

        it("7일이 안 된 워크스페이스는 이름과 함께 한 줄을 남긴다 — 문구와 키가 고정이다") {
            alert(Duration.ofDays(6).plusHours(23))("U1", "N1", "P1")

            appender.list.map { it.level to it.formattedMessage } shouldBe listOf(
                Level.INFO to "신규 워크스페이스 회의 시작: userId=U1, userName=김 민수, " +
                    "workspaceId=W1, noteId=N1, workspaceAgeDays=6",
            )
        }

        it("정확히 7일이면 남기지 않는다") {
            alert(Duration.ofDays(7))("U1", "N1", "P1")

            appender.list.shouldBeEmpty()
        }

        it("이메일은 로그에 없다") {
            alert(Duration.ofDays(1))("U1", "N1", "P1")

            appender.list.none { "secret@example.com" in it.formattedMessage } shouldBe true
        }

        it("제외 목록의 사용자와 꺼진 설정은 남기지 않는다") {
            alert(Duration.ofDays(1), NewWorkspaceAlertProperties(excludeUserIds = listOf("U1")))("U1", "N1", "P1")
            alert(Duration.ofDays(1), NewWorkspaceAlertProperties(enabled = false))("U1", "N1", "P1")

            appender.list.shouldBeEmpty()
        }

        it("조회가 실패해도 던지지 않고 WARN 만 남긴다") {
            alert(Duration.ofDays(1), workspaceLookup = { error("db down") })("U1", "N1", "P1")

            appender.list.map { it.level to it.formattedMessage } shouldBe listOf(
                Level.WARN to "신규 워크스페이스 판정 실패: noteId=N1, exception=IllegalStateException",
            )
        }
    })
