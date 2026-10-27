package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentSearchHits
import com.heymoa.agentdelegation.application.dto.AgentSearchQuery
import com.heymoa.agentdelegation.application.dto.AgentSearchResult
import com.heymoa.agentdelegation.application.dto.AgentSearchTarget
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Agenda
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.TimeUnit

/**
 * 범위·다시 읽기를 본다. ai 는 대상마다 병렬로 불려 도착 순서가 정해지지 않으므로 경로로 답을 고른다. 답이 없는 경로는 503 이다.
 */
class SearchAgentKnowledgeServiceIT(
    private val search: SearchAgentKnowledgeService,
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val proposals: ProposalQueryDao,
    private val proposalStore: ProposalRepository,
    private val agendas: AgendaRepository,
    private val objectMapper: ObjectMapper,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private val server get() = MockServers.ai

    /** 경로 → 응답 본문. ai 의 결과 모양 그대로다(`rank` 는 준 순서). */
    private fun answer(vararg routes: Pair<String, Any>) {
        val bodies = routes.associate { (target, value) -> "/internal/v1/$target/search" to value }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val value = bodies[request.path] ?: return MockResponse().setResponseCode(503)
                if (value is Int) return MockResponse().setResponseCode(value)
                @Suppress("UNCHECKED_CAST")
                val items = (value as List<Map<String, Any>>).mapIndexed { index, item -> item + ("rank" to index + 1) }
                return MockResponse().setHeader("Content-Type", "application/json")
                    .setBody(objectMapper.writeValueAsString(mapOf("items" to items)))
            }
        }
    }

    private fun requests(): Map<String, Map<*, *>> = generateSequence { server.takeRequest(100, TimeUnit.MILLISECONDS) }
        .associate { it.path!!.removePrefix("/internal/v1/").removeSuffix("/search") to body(it) }

    private fun body(request: RecordedRequest): Map<*, *> =
        objectMapper.readValue(request.body.readUtf8(), Map::class.java)

    private fun query(vararg targets: AgentSearchTarget, projectId: String? = null, meetingIds: List<String>? = null) =
        AgentSearchQuery(
            "재시도",
            targets.toSet().ifEmpty {
                AgentSearchTarget.entries.toSet()
            },
            projectId,
            meetingIds,
            10,
        )

    private fun run(f: MemberWithNote, query: AgentSearchQuery): AgentSearchResult =
        search(f.userId, f.workspaceId, query)

    private fun <T> AgentSearchHits<T>?.found(): List<T> = (this as AgentSearchHits.Found<T>).items

    @Test
    fun `범위는 위임 워크스페이스의 노트와 프로젝트이고 남의 것은 ai 에 넘기지 않는다`() {
        val f = fixtures.memberWithNote()
        val otherProject = fixtures.project(f.workspace, "가격")
        val otherNote = requireNotNull(fixtures.note(otherProject).id)
        val foreign = fixtures.memberWithNote()
        answer(
            "transcripts" to emptyList<Any>(),
            "proposals" to emptyList<Any>(),
            "agendas" to emptyList<Any>(),
            "knowledge" to emptyList<Any>(),
            "meeting-records" to emptyList<Any>(),
        )

        val result = run(f, query())

        assertThat(result.meetingCount).isEqualTo(2)
        val sent = requests()
        assertThat(
            sent.keys,
        ).containsExactlyInAnyOrder("transcripts", "proposals", "agendas", "knowledge", "meeting-records")
        listOf("transcripts", "proposals", "agendas", "meeting-records").forEach {
            assertThat(sent.getValue(it)["noteIds"] as List<*>).containsExactlyInAnyOrder(f.noteId, otherNote)
        }
        assertThat(sent.getValue("knowledge")["projectIds"] as List<*>)
            .containsExactlyInAnyOrder(f.projectId, otherProject.id)
            .doesNotContain(foreign.projectId)
        assertThat(sent.getValue("knowledge")["limit"]).isEqualTo(10)
    }

    @Test
    fun `밖의 회의나 프로젝트를 주면 ai 를 부르지 않고 없는 것과 같게 거절한다`() {
        val f = fixtures.memberWithNote()
        val foreign = fixtures.memberWithNote()
        val otherProject = requireNotNull(fixtures.project(f.workspace, "가격").id)

        assertThatThrownBy { run(f, query(meetingIds = listOf(f.noteId, foreign.noteId))) }
            .isInstanceOf(NoteNotFoundException::class.java)
        assertThatThrownBy { run(f, query(projectId = foreign.projectId)) }
            .isInstanceOf(ProjectNotFoundException::class.java)
        // 같은 워크스페이스라도 준 프로젝트의 회의가 아니면 없는 회의다
        assertThatThrownBy { run(f, query(projectId = otherProject, meetingIds = listOf(f.noteId))) }
            .isInstanceOf(NoteNotFoundException::class.java)
        assertThat(requests()).isEmpty()
    }

    @Test
    fun `회의를 주면 그 회의만 묻고 지식은 그 회의의 프로젝트에서 찾는다`() {
        val f = fixtures.memberWithNote()
        fixtures.note(f.project)
        fixtures.project(f.workspace, "가격")
        answer("transcripts" to emptyList<Any>(), "knowledge" to emptyList<Any>())

        val result =
            run(f, query(AgentSearchTarget.TRANSCRIPT, AgentSearchTarget.KNOWLEDGE, meetingIds = listOf(f.noteId)))

        assertThat(result.meetingCount).isEqualTo(1)
        assertThat(result.proposals).isNull()
        val sent = requests()
        assertThat(sent.keys).containsExactlyInAnyOrder("transcripts", "knowledge")
        assertThat(sent.getValue("transcripts")["noteIds"] as List<*>).containsExactly(f.noteId)
        assertThat(sent.getValue("knowledge")["projectIds"] as List<*>).containsExactly(f.projectId)
    }

    /** ai 는 빈 범위를 400 으로 거절한다. 노트 없는 프로젝트의 노트 대상은 묻지 않고 비어 있다. */
    @Test
    fun `노트가 없는 프로젝트는 노트 대상을 묻지 않고 빈 결과다`() {
        val f = fixtures.memberWithNote()
        val empty = requireNotNull(fixtures.project(f.workspace, "빈 프로젝트").id)
        answer("knowledge" to emptyList<Any>())

        val result = run(f, query(AgentSearchTarget.TRANSCRIPT, AgentSearchTarget.KNOWLEDGE, projectId = empty))

        assertThat(result.transcripts.found()).isEmpty()
        assertThat(result.allUnavailable).isFalse()
        assertThat(requests().keys).containsExactly("knowledge")
    }

    @Test
    fun `전사 조각은 그 시각에 시작하는 발화로 잇고 없으면 뺀다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        val segmentId =
            requireNotNull(segments.save(TranscriptSegment.create(session, f.noteId, 1, "재시도는", 4_000, 5_000)).id)
        val foreign = fixtures.memberWithNote()
        answer(
            "transcripts" to listOf(
                mapOf("noteId" to foreign.noteId, "startMs" to 0, "text" to "남의 말"),
                mapOf("noteId" to f.noteId, "startMs" to 4_000, "text" to "재시도는 세 번"),
                mapOf("noteId" to f.noteId, "startMs" to 3_000, "text" to "다시 정리된 조각"),
            ),
        )

        val result = run(f, query(AgentSearchTarget.TRANSCRIPT))

        val items = result.transcripts.found()
        assertThat(items).hasSize(1)
        assertThat(items.single().segmentId).isEqualTo(segmentId)
        assertThat(items.single().atMs).isEqualTo(4_000)
        assertThat(items.single().text).isEqualTo("재시도는 세 번")
        assertThat(result.meetingTitles).containsOnlyKeys(f.noteId)
    }

    /** ai 조각은 시작 시각과 본문만 준다. 같은 시각의 앞 발화 ID 를 뒤 발화 본문에 붙이면 따라간 원문이 다르다. */
    @Test
    fun `같은 시각에 시작하는 발화가 여럿이면 조각의 앞머리 본문으로 고르고 못 고르면 뺀다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "네", 4_000, 4_500))
        val later =
            requireNotNull(segments.save(TranscriptSegment.create(session, f.noteId, 2, "재시도는 세 번", 4_000, 6_000)).id)
        answer(
            "transcripts" to listOf(
                mapOf("noteId" to f.noteId, "startMs" to 4_000, "text" to "재시도는 세 번 그렇게 하죠"),
                mapOf("noteId" to f.noteId, "startMs" to 4_000, "text" to "다시 정리되어 없는 말"),
            ),
        )

        val items = run(f, query(AgentSearchTarget.TRANSCRIPT)).transcripts.found()

        assertThat(items).singleElement().satisfies({ assertThat(it.segmentId).isEqualTo(later) })
    }

    @Test
    fun `명제는 지금 판으로 내고 뒤집힌 것과 남의 것은 빼며 승인된 회의록 항목을 잇는다`() {
        val f = fixtures.memberWithNote()
        val (kept, revised, retracted) = fixtures.proposals(
            f.noteId,
            ProposalKind.DECISION to "재시도는 세 번",
            ProposalKind.ISSUE to "재시도 간격",
            ProposalKind.QUESTION to "재시도를 없앨까",
        )
        tx.executeWithoutResult {
            val original = proposals.findAllByProposalId(f.noteId, revised.proposalId).single()
            proposalStore.saveProposal(original.revise(original.originChangeId, "재시도 간격은 1초", "{}"))
            val question = proposals.findAllByProposalId(f.noteId, retracted.proposalId).single()
            proposalStore.saveProposal(question.close(question.originChangeId, ProposalCloseReason.RETRACTED, "{}"))
        }
        val recordItem = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.DECISION,
            "재시도는 세 번",
            true,
            emptyList(),
            ReviewOriginalProposalRef(kept.proposalId, 1),
            null,
            projectSelected = false,
        )
        fixtures.review(f, listOf(recordItem))
        val foreign = fixtures.memberWithNote()
        val foreignProposal = fixtures.proposals(foreign.noteId, ProposalKind.DECISION to "남의 결정").single()
        answer(
            "proposals" to listOf(
                mapOf("noteId" to f.noteId, "proposalId" to revised.proposalId, "revision" to 1),
                mapOf("noteId" to foreign.noteId, "proposalId" to foreignProposal.proposalId, "revision" to 1),
                mapOf("noteId" to f.noteId, "proposalId" to retracted.proposalId, "revision" to 1),
                mapOf("noteId" to f.noteId, "proposalId" to kept.proposalId, "revision" to 1),
            ),
        )

        val items = run(f, query(AgentSearchTarget.PROPOSAL)).proposals.found()

        assertThat(items.map { it.proposal.key.proposalId }).containsExactly(revised.proposalId, kept.proposalId)
        val current = items.first()
        assertThat(current.proposal.key.revision).isEqualTo(2)
        assertThat(current.proposal.content).isEqualTo("재시도 간격은 1초")
        assertThat(current.recordItemId).isNull()
        assertThat(items.last().recordItemId).isEqualTo(recordItem.itemId)
        assertThat(items.last().evidence).singleElement().satisfies({ assertThat(it.atMs).isZero() })
    }

    @Test
    fun `사라진 안건은 빼고 남은 안건을 순위대로 낸다`() {
        val f = fixtures.memberWithNote()
        tx.executeWithoutResult {
            agendas.replaceAll(
                f.noteId,
                listOf(Agenda(null, f.noteId, "재시도 정책", false, emptyList(), summary = "세 번")),
                1,
            )
        }
        val agendaId = requireNotNull(agendas.findAllByNoteId(f.noteId).single().id)
        answer(
            "agendas" to listOf(
                mapOf("noteId" to f.noteId, "agendaId" to TSID.Factory.getTsid().toString()),
                mapOf("noteId" to f.noteId, "agendaId" to agendaId),
            ),
        )

        val items = run(f, query(AgentSearchTarget.AGENDA)).agendas.found()

        assertThat(items).singleElement().satisfies({
            assertThat(it.agendaId).isEqualTo(agendaId)
            assertThat(it.title).isEqualTo("재시도 정책")
            assertThat(it.summary).isEqualTo("세 번")
        })
    }

    @Test
    fun `회의록 항목은 승인되고 포함된 것만 프로젝트 반영 여부와 함께 낸다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        val segmentId =
            requireNotNull(segments.save(TranscriptSegment.create(session, f.noteId, 1, "말", 7_000, 8_000)).id)
        fun decision(content: String, included: Boolean = true, projectSelected: Boolean = false) = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.DECISION,
            content,
            included,
            listOf(ReviewCitation(segmentId, CitationRole.SUPPORTS)),
            null,
            null,
            projectSelected = projectSelected,
        )
        val recordOnly = decision("환불은 다음 분기")
        val dropped = decision("뺀 결정", included = false)
        fixtures.review(f, listOf(recordOnly, dropped))
        val pending = fixtures.note(f.project)
        val pendingItem = decision("검토 중")
        fixtures.review(f, listOf(pendingItem), note = pending, approved = false)
        answer(
            "meeting-records" to listOf(
                mapOf("noteId" to f.noteId, "itemId" to dropped.itemId, "revision" to 1),
                mapOf("noteId" to requireNotNull(pending.id), "itemId" to pendingItem.itemId, "revision" to 1),
                mapOf("noteId" to f.noteId, "itemId" to recordOnly.itemId, "revision" to 1),
            ),
        )

        val items = run(f, query(AgentSearchTarget.MEETING_RECORD)).meetingRecords.found()

        assertThat(items).singleElement().satisfies({
            assertThat(it.record.item.itemId).isEqualTo(recordOnly.itemId)
            assertThat(it.record.inProject).isFalse()
            assertThat(it.record.evidence.single().atMs).isEqualTo(7_000)
        })
    }

    @Test
    fun `지식은 지금 판으로 내고 없는 항목과 범위 밖 프로젝트는 뺀다`() {
        val f = fixtures.memberWithNote()
        val node = fixtures.approvedNodes(f, ProposalKind.DECISION to "재시도는 세 번").single()
        val task = fixtures.task(f.projectId, "재시도 문서 쓰기")
        val foreign = fixtures.memberWithNote()
        val foreignTask = fixtures.task(foreign.projectId, "남의 할 일")
        answer(
            "knowledge" to listOf(
                mapOf("projectId" to f.projectId, "itemId" to task.id!!, "revision" to 1),
                mapOf("projectId" to foreign.projectId, "itemId" to foreignTask.id!!, "revision" to 1),
                mapOf("projectId" to f.projectId, "itemId" to TSID.Factory.getTsid().toString(), "revision" to 1),
                mapOf("projectId" to f.projectId, "itemId" to node.itemId, "revision" to 1),
            ),
        )

        val items = run(f, query(AgentSearchTarget.KNOWLEDGE)).knowledge.found()

        assertThat(items.map { it.item.reference.itemId }).containsExactly(task.id, node.itemId)
        assertThat(items.map { it.projectId }).containsOnly(f.projectId)
    }

    @Test
    fun `한 대상이 424 면 그 대상만 쓸 수 없고 모두 실패면 그렇다고 알린다`() {
        val f = fixtures.memberWithNote()
        answer("proposals" to 424, "agendas" to emptyList<Any>())

        val partial = run(f, query(AgentSearchTarget.PROPOSAL, AgentSearchTarget.AGENDA))
        answer("proposals" to 424, "agendas" to 500)
        val none = run(f, query(AgentSearchTarget.PROPOSAL, AgentSearchTarget.AGENDA))

        assertThat(partial.proposals).isEqualTo(AgentSearchHits.Unavailable)
        assertThat(partial.agendas.found()).isEmpty()
        assertThat(partial.allUnavailable).isFalse()
        assertThat(none.allUnavailable).isTrue()
    }
}
