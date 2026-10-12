package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.Note
import com.heymoa.project.domain.Project
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ProjectMeetingLinksHandlerIT(
    private val handler: ProjectMeetingLinksHandler,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val agendas: AgendaRepository,
    private val requests: MeetingAnalysisRequestRepository,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private val starter by lazy { requireNotNull(fixtures.user().id) }

    private fun endedMeeting(project: Project): Note {
        val note = fixtures.note(project)
        note.startMeetingBy(starter)
        note.endMeeting(Instant.now())
        return notes.save(note)
    }

    private fun agenda(noteId: String, title: String, members: List<String>, origin: Agenda.Origin? = null) =
        tx.execute {
            agendas.replaceAll(noteId, listOf(Agenda(null, noteId, title, false, members, origin = origin)), 1)
        }.single()

    /** RELATIONS 결과만 실린 종결 callback 을 저장한 요청을 만듭니다. */
    private fun relationsCallback(noteId: String, result: String): String {
        val requestId = TSID.Factory.getTsid().toString()
        val request = MeetingAnalysisRequest.create(
            requestId,
            noteId,
            starter,
            "{}",
            listOf(MeetingAnalysisRegion.RELATIONS),
        )
        request.storeCallback(
            """{"schemaVersion":2,"runId":"${TSID.Factory.getTsid()}","inputVersion":"v","status":"TERMINAL",""" +
                """"regions":[{"region":"RELATIONS","status":"SUCCEEDED",""" +
                """"resultVersion":"${TSID.Factory.getTsid()}",""" +
                """"result":{"projectRelations":[],"taskChanges":[],$result}}]}""",
            Instant.now(),
        )
        requests.save(request)
        return requestId
    }

    @Test
    fun `앞선 회의로 향하고 양 끝이 프로젝트의 최근 노트 안에 있는 연결만 끝점 본문과 함께 내고 ref 는 안건 출처로 푼다`() {
        val project = fixtures.project(fixtures.workspace())
        val earlier = endedMeeting(project)
        val later = endedMeeting(project)
        val foreign = endedMeeting(fixtures.project(fixtures.workspace()))
        val decided = fixtures.proposals(requireNotNull(earlier.id), ProposalKind.DECISION to "화요일에 배포한다").single()
        val changed = fixtures.proposals(requireNotNull(later.id), ProposalKind.DECISION to "목요일로 바꾼다").single()
        val elsewhere = fixtures.proposals(requireNotNull(foreign.id), ProposalKind.DECISION to "남의 결정").single()
        val earlierAgenda = agenda(requireNotNull(earlier.id), "배포 일정", listOf(decided.proposalId))
        fun ref(proposal: com.heymoa.shared.application.dto.ProposalRevisionProjection, noteId: String) =
            """{"noteId":"$noteId","proposalId":"${proposal.proposalId}","revision":${proposal.revision}}"""
        val source = """{"proposalId":"${changed.proposalId}","revision":${changed.revision}}"""
        val requestId = relationsCallback(
            requireNotNull(later.id),
            """"meetingLinks":[""" +
                """{"source":$source,"target":${ref(decided, requireNotNull(earlier.id))},"kind":"SUPERSEDES",""" +
                """"evidenceSequences":[1],"reason":"요일이 바뀌었다"},""" +
                """{"source":$source,"target":${ref(elsewhere, requireNotNull(foreign.id))},"kind":"CANCELS",""" +
                """"evidenceSequences":[1],"reason":"남의 프로젝트"},""" +
                """{"source":$source,"target":${ref(changed, requireNotNull(later.id))},"kind":"COMPLETES",""" +
                """"evidenceSequences":[1],"reason":"자기 회의를 가리킴"}],""" +
                """"agendaLinks":[{"source":{"ref":"a1"},""" +
                """"target":{"noteId":"${earlier.id}","agendaId":"${earlierAgenda.id}"}},""" +
                """{"source":{"ref":"a1","agendaId":"${earlierAgenda.id}"},""" +
                """"target":{"noteId":"${earlier.id}","agendaId":"${earlierAgenda.id}"}}]""",
        )
        val laterAgenda = agenda(
            requireNotNull(later.id),
            "배포 일정 변경",
            listOf(changed.proposalId),
            Agenda.Origin(requestId, "a1"),
        )

        val links = handler.read(requireNotNull(project.id))

        assertThat(links.notes.map { it.noteId }).containsExactly(later.id, earlier.id)
        val link = links.meetingLinks.single()
        assertThat(link.kind).isEqualTo("SUPERSEDES")
        assertThat(link.source.content).isEqualTo("목요일로 바꾼다")
        assertThat(link.target.noteId).isEqualTo(earlier.id)
        assertThat(link.target.content).isEqualTo("화요일에 배포한다")
        val agendaLink = links.agendaLinks.single()
        assertThat(agendaLink.source.agendaId).isEqualTo(laterAgenda.id)
        assertThat(agendaLink.target.agendaId).isEqualTo(earlierAgenda.id)

        val around = handler.read(requireNotNull(project.id), requireNotNull(earlier.id))
        assertThat(around.meetingLinks).hasSize(1)
        assertThat(around.notes.map { it.noteId }).containsExactlyInAnyOrder(later.id, earlier.id)
        // 재분석의 RELATIONS 가 아직 대기 중이거나 실패했으면 직전 성공분의 연결을 그대로 씁니다
        unsettledRelationsCallback(requireNotNull(later.id), "RUNNING", "PENDING")
        assertThat(handler.read(requireNotNull(project.id)).meetingLinks).hasSize(1)
        unsettledRelationsCallback(requireNotNull(later.id), "TERMINAL", "FAILED")
        assertThat(handler.read(requireNotNull(project.id)).meetingLinks).hasSize(1)
    }

    /** RELATIONS 가 대기 중이거나 실패한 callback 을 저장한 요청을 만듭니다. */
    private fun unsettledRelationsCallback(noteId: String, status: String, regionStatus: String) {
        val request = MeetingAnalysisRequest.create(
            TSID.Factory.getTsid().toString(),
            noteId,
            starter,
            "{}",
            listOf(MeetingAnalysisRegion.RELATIONS),
        )
        request.storeCallback(
            """{"schemaVersion":2,"runId":"${TSID.Factory.getTsid()}","inputVersion":"v","status":"$status",""" +
                """"regions":[{"region":"RELATIONS","status":"$regionStatus"}]}""",
            Instant.now(),
        )
        requests.save(request)
    }
}
