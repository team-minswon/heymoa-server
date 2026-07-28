package com.heymoa.transcription.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractE2eTest
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.*

class TranscriptionSessionControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `세션을 생성하면 READY 상태와 만료 시각을 반환한다`() {
        val fixture = saveFixture()

        given().cookie(cookieName(), token(fixture.user))
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(201)
            .body("data.sessionId", notNullValue())
            .body("data.status", equalTo("READY"))
            .body("data.readyExpiresAt", notNullValue())
    }

    @Test
    fun `세션 상태를 조회하면 종료 상태와 사유를 반환한다`() {
        val fixture = saveFixture()
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            now.plusSeconds(60),
        )
        session.activate(now)
        session.interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, now.plusSeconds(10))
        sessionJpaRepository.saveAndFlush(session)

        given().cookie(cookieName(), token(fixture.user))
            .get("/v1/transcription-sessions/${session.id}")
            .then().statusCode(200)
            .body("data.status", equalTo("INTERRUPTED"))
            .body("data.endReason", equalTo("CLIENT_DISCONNECTED"))
    }

    @Test
    fun `노트의 현재 전사 세션을 조회한다`() {
        val fixture = saveFixture()
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            Instant.now().plusSeconds(300),
        )
        sessionJpaRepository.saveAndFlush(session)

        given().cookie(cookieName(), token(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcription-sessions/current")
            .then().statusCode(200)
            .body("data.sessionId", equalTo(session.id))
            .body("data.status", equalTo("READY"))
    }

    @Test
    fun `만료된 READY 세션은 현재 세션으로 반환하지 않는다`() {
        val fixture = saveFixture()
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            Instant.parse("2026-07-13T00:01:00Z"),
        )
        sessionJpaRepository.saveAndFlush(session)

        given().cookie(cookieName(), token(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcription-sessions/current")
            .then().statusCode(200)
            .body("data", nullValue())
    }

    @Test
    fun `현재 전사 세션이 없으면 데이터가 null이다`() {
        val fixture = saveFixture()

        given().cookie(cookieName(), token(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcription-sessions/current")
            .then().statusCode(200)
            .body("data", nullValue())
    }

    @Test
    fun `현재 전사 세션이 없어도 비멤버는 다른 노트를 조회할 수 없다`() {
        val owner = saveFixture()
        val outsider = saveFixture()

        given().cookie(cookieName(), token(outsider.user))
            .get("/v1/notes/${owner.note.id}/transcription-sessions/current")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `노트 전사는 여러 세션의 확정 구간을 반환한다`() {
        val fixture = saveFixture()
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            now.plusSeconds(60),
        )
        session.activate(now)
        session.complete(now.plusSeconds(10))
        sessionJpaRepository.saveAndFlush(session)
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(requireNotNull(session.id), 1, "확정", 0, 1000))

        given().cookie(cookieName(), token(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcript")
            .then().statusCode(200)
            .body("data.segments.size()", equalTo(1))
            .body("data.segments[0].text", equalTo("확정"))
    }

    @Test
    fun `비멤버는 다른 노트의 세션을 조회할 수 없다`() {
        val owner = saveFixture()
        val outsider = saveFixture()
        val sessionId = given().cookie(cookieName(), token(owner.user))
            .post("/v1/notes/${owner.note.id}/transcription-sessions")
            .then().statusCode(201).extract().path<String>("data.sessionId")

        given().cookie(cookieName(), token(outsider.user))
            .get("/v1/transcription-sessions/$sessionId")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    private data class Fixture(val user: User, val note: Note)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        return Fixture(user, noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의")))
    }

    private fun token(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name
}
