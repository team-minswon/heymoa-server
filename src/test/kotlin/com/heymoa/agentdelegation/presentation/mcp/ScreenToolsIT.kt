package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mcp.McpTestClient
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode

class ScreenToolsIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val mcp: McpTestClient,
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val environment: Environment,
) : AbstractIntegrationTest() {
    @Test
    fun `네 화면의 주소를 web 이 받는 모양으로 돌려준다`() {
        val f = fixtures.memberWithNote()
        val token = token(f)
        val live = meeting(f, MeetingStatus.IN_PROGRESS)
        val ended = meeting(f, MeetingStatus.ENDED)
        val segmentId = segment(ended)
        val web = environment.getRequiredProperty("app.web.base-url")
        val notes = "$web/w/${f.workspaceId}/notes"

        assertThat(
            url(token, "NEW_MEETING", "projectId" to f.projectId),
        ).isEqualTo("$notes/new?projectId=${f.projectId}")
        assertThat(url(token, "LIVE_MEETING", "meetingId" to live)).isEqualTo("$notes/$live")
        assertThat(url(token, "EVIDENCE", "meetingId" to ended, "evidenceId" to segmentId))
            .isEqualTo("$notes/$ended?tab=transcript&segment=$segmentId")
        assertThat(url(token, "REVIEW", "meetingId" to ended)).isEqualTo("$notes/$ended?tab=summary")
    }

    /** 「회의 시작」이 노트를 미리 만들면 사용자가 화면을 닫았을 때 빈 회의가 남는다. 어떤 화면을 몇 번 열어도 행이 늘면 안 된다. */
    @Test
    fun `몇 번 불러도 노트와 세션과 후보와 승인 행이 늘지 않는다`() {
        val f = fixtures.memberWithNote()
        val token = token(f)
        val live = meeting(f, MeetingStatus.IN_PROGRESS)
        val ended = meeting(f, MeetingStatus.ENDED)
        val segmentId = segment(ended)
        val before = counts()

        repeat(3) {
            url(token, "NEW_MEETING", "projectId" to f.projectId)
            url(token, "LIVE_MEETING", "meetingId" to live)
            url(token, "EVIDENCE", "meetingId" to ended, "evidenceId" to segmentId)
            url(token, "REVIEW", "meetingId" to ended)
        }

        assertThat(counts()).isEqualTo(before)
    }

    /** 같은 사람이 속한 다른 워크스페이스도 위임 밖이다 — 노트 접근 확인은 멤버인지만 보므로 도구가 따로 묶는다. */
    @Test
    fun `위임 밖 회의와 남의 회의 발화는 없는 대상과 같은 응답이다`() {
        val f = fixtures.memberWithNote()
        val token = token(f)
        val elsewhere = fixtures.workspace(name = "다른 팀")
        fixtures.member(elsewhere, f.user)
        val theirs = meeting(
            MemberWithNote(elsewhere, f.user, fixtures.project(elsewhere), f.note),
            MeetingStatus.IN_PROGRESS,
        )
        val ours = meeting(f, MeetingStatus.ENDED)
        val foreignSegment = segment(meeting(f, MeetingStatus.ENDED))
        val missing = TSID.Factory.getTsid().toString()

        val otherWorkspace = call(token, "LIVE_MEETING", "meetingId" to theirs)
        val noMeeting = call(token, "LIVE_MEETING", "meetingId" to missing)
        val otherSegment = call(token, "EVIDENCE", "meetingId" to ours, "evidenceId" to foreignSegment)
        val noSegment = call(token, "EVIDENCE", "meetingId" to ours, "evidenceId" to missing)

        assertThat(otherWorkspace.at("/result")).isEqualTo(noMeeting.at("/result"))
        assertThat(otherSegment.at("/result")).isEqualTo(noSegment.at("/result"))
        assertThat(noMeeting.at("/result/isError").asBoolean()).isTrue()
        assertThat(noMeeting.at("/result/content/0/text").asString()).isEqualTo("찾을 수 없습니다. 목록 도구로 다시 고르세요.")
    }

    @Test
    fun `지금 열 수 없는 화면은 열었다고 하지 않고 이유를 돌려준다`() {
        val f = fixtures.memberWithNote()
        val token = token(f)
        val ended = meeting(f, MeetingStatus.ENDED)
        val notStarted = meeting(f, MeetingStatus.NOT_STARTED)

        val liveOfEnded = call(token, "LIVE_MEETING", "meetingId" to ended)
        val reviewOfNotStarted = call(token, "REVIEW", "meetingId" to notStarted)
        val missingArgument = call(token, "EVIDENCE", "meetingId" to ended)

        assertThat(liveOfEnded.at("/result/isError").asBoolean()).isTrue()
        assertThat(liveOfEnded.at("/result/content/0/text").asString()).contains("끝났습니다").contains("REVIEW")
        assertThat(reviewOfNotStarted.at("/result/isError").asBoolean()).isTrue()
        assertThat(reviewOfNotStarted.at("/result/content/0/text").asString()).contains("아직 끝나지 않았습니다")
        assertThat(missingArgument.at("/result/content/0/text").asString()).contains("evidenceId")
        assertThat(listOf(liveOfEnded, reviewOfNotStarted).map { it.at("/result/structuredContent/url").isMissingNode })
            .containsOnly(true)
    }

    private fun token(f: MemberWithNote): String = createAgentDelegationService(f.userId, f.workspaceId, "노트북").token

    private fun call(token: String, screen: String, vararg arguments: Pair<String, Any>): JsonNode =
        mcp.json(mcp.callTool(token, "open_screen", mapOf("screen" to screen, *arguments)))

    private fun url(token: String, screen: String, vararg arguments: Pair<String, Any>): String {
        val response = call(token, screen, *arguments)
        assertThat(response.at("/result/isError").asBoolean()).`as`(response.toString()).isFalse()
        return response.at("/result/structuredContent/url").asString()
    }

    /** 그 프로젝트의 회의 하나를 [status] 로. 상태 전이는 녹음 흐름 전체를 요구해 시험 전제로는 열 값만 바꾼다. */
    private fun meeting(f: MemberWithNote, status: MeetingStatus): String {
        val noteId = requireNotNull(fixtures.note(f.project).id)
        jdbcTemplate.update("update notes set meeting_status = ? where id = ?", status.name, noteId)
        return noteId
    }

    private fun segment(noteId: String): String {
        val session = fixtures.session(noteId)
        return requireNotNull(
            segments.save(TranscriptSegment.create(requireNotNull(session.id), noteId, 1, "근거 발화", 0, 100)).id,
        )
    }

    private fun counts(): Map<String, Int> = listOf("notes", "transcription_sessions", "proposals", "meeting_approvals")
        .associateWith { requireNotNull(jdbcTemplate.queryForObject("select count(*) from $it", Int::class.java)) }
}
