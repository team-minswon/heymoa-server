package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRelationsFailedEvent
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.ProjectTask
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.operation.AmendOperation
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RecordApplicationEvents
class ReceiveMeetingAnalysisCallbackServiceIT(
    private val receive: ReceiveMeetingAnalysisCallbackService,
    private val callbackReader: MeetingAnalysisCallbackReader,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val reviews: MeetingReviewRepository,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val mapper: ObjectMapper,
    private val knowledge: ProjectKnowledgeRepository,
    private val knowledgeReader: ProjectKnowledgeReader,
    private val source: MeetingAnalysisSourceMatchHandler,
    private val lifecycle: MeetingAnalysisLifecycleLog,
    private val createReview: CreateMeetingReviewHandler,
    private val enrichReview: ApplyItemEnrichmentToReviewHandler,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val expiry: RecordExpiredAnalysisRequestsHandler,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val transactions: PlatformTransactionManager,
    private val responses: MeetingAnalysisResponseReader,
    private val events: ApplicationEventPublisher,
    private val productEvent: RecordNoteProductEventHandler,
    private val rejection: RecordMeetingAnalysisRejectionHandler,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val agendaHandler: NoteAgendasHandler,
    private val agendas: AgendaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `한도를 넘긴 뒤 온 콜백은 그대로 수락하고 지각 시각만 적으며 흐름 판정은 검토 가능입니다`() {
        val meeting = meeting()
        val speaker = """{"type":"SPEAKER","speakerId":"label:S1"}"""
        val body = callback(meeting, listOf(assignment(meeting.action, speaker, "null")))
        val late = requireNotNull(requests.findById(meeting.requestId)).createdAt
            .plus(properties.requestTimeout).plusSeconds(1)
        expiry.record(late)

        receiveAt(late)(meeting.requestId, callbackReader.read(meeting.requestId, body))

        val stored = requireNotNull(requests.findById(meeting.requestId))
        assertThat(stored.callbackBody).isNotNull()
        assertThat(stored.expiredAt).isEqualTo(late)
        assertThat(stored.lateCallbackAt).isEqualTo(late)
        assertThat(flow.statusOf(stored)).isEqualTo(MeetingAnalysisFlowStatus.REVIEWABLE)
        assertThat(reviews.findByNoteId(meeting.noteId)).isNotNull()
    }

    @Test
    fun `스윕이 아직 안 지나간 요청이라도 한도를 넘긴 콜백이면 지각 시각을 적습니다`() {
        val meeting = meeting()
        val body = callback(meeting)
        val late = requireNotNull(requests.findById(meeting.requestId)).createdAt
            .plus(properties.requestTimeout).plusSeconds(1)

        receiveAt(late)(meeting.requestId, callbackReader.read(meeting.requestId, body))

        val stored = requireNotNull(requests.findById(meeting.requestId))
        assertThat(stored.expiredAt).isNull()
        assertThat(stored.lateCallbackAt).isEqualTo(late)
    }

    @Test
    fun `늦은 콜백의 트랜잭션이 롤백되면 지각 카운터는 오르지 않고 재시도에서 한 번만 오릅니다`() {
        val meeting = meeting()
        val body = callback(meeting)
        val late = requireNotNull(requests.findById(meeting.requestId)).createdAt
            .plus(properties.requestTimeout).plusSeconds(1)
        val counter = Metrics.globalRegistry
            .counter(AnalysisRequestMetrics.CALLBACK_LATE, "kind", AnalysisRequestMetrics.KIND_MEETING)
        val before = counter.count()

        receiveAt(late, rollback = true)(meeting.requestId, callbackReader.read(meeting.requestId, body))

        assertThat(requests.findById(meeting.requestId)?.lateCallbackAt).isNull()
        assertThat(counter.count()).isEqualTo(before)

        receiveAt(late)(meeting.requestId, callbackReader.read(meeting.requestId, body))

        assertThat(requests.findById(meeting.requestId)?.lateCallbackAt).isEqualTo(late)
        assertThat(counter.count()).isEqualTo(before + 1)
    }

    /** 시계를 바꾼 서비스는 Spring 프록시가 아니라 `@Transactional` 이 안 걸린다 — 행 잠금을 위해 트랜잭션을 밖에서 연다. */
    private fun receiveAt(
        instant: Instant,
        rollback: Boolean = false,
    ): (String, ReceiveMeetingAnalysisCommand) -> Unit {
        val service = ReceiveMeetingAnalysisCallbackService(
            requests,
            source,
            lifecycle,
            createReview,
            enrichReview,
            knowledgeReader,
            properties,
            metrics,
            responses,
            changed,
            notes,
            agendaHandler,
            events,
            Clock.fixed(instant, ZoneOffset.UTC),
            productEvent,
        )
        return { id, command ->
            TransactionTemplate(transactions).executeWithoutResult {
                service(id, command)
                if (rollback) it.setRollbackOnly()
            }
        }
    }

    @Test
    fun `대체 제안이 할 일을 가리키면 콜백을 거절합니다`() {
        val meeting = meeting()
        val task = requireNotNull(knowledge.saveTask(ProjectTask.create(meeting.projectId, "기존 할 일")).id)
        val body = callback(meeting, projectRelations = listOf(projectRelation(meeting, target = task)))

        assertThatThrownBy { receive(meeting.requestId, callbackReader.read(meeting.requestId, body)) }
            .isInstanceOfSatisfying(AiResultInvalidException::class.java) {
                assertThat(it.rules).containsExactly(MeetingAnalysisRejectReason.TARGET_OUT_OF_SCOPE)
            }
        assertThat(requests.findById(meeting.requestId)?.callbackBody).isNull()
    }

    @Test
    fun `SUMMARY 가 요청에 없는 명제를 가리키면 콜백을 거절합니다`() {
        val meeting = meeting()
        val outsider = """{"proposalId":"${TSID.Factory.getTsid()}","revision":1}"""
        val summary = """{"clusters":[{"ordinal":1,"agenda":null,"center":null,""" +
            """"members":[{"proposal":$outsider,"kind":"DECISION","uncertain":false}],"relations":[],"also":[],""" +
            """"signals":{"proposals":1,"conclusions":1,"open":0,"agendaSequence":null}}],""" +
            """"headline":null,"lead":[],"paragraphs":[{"ordinal":1,"topic":"주제",""" +
            """"slots":{"decisions":[],"actions":[],"issues":[],"observations":[]},"sentences":[],"open":[]}]}"""
        val body = callback(meeting, summary = summary)

        assertThatThrownBy { receive(meeting.requestId, callbackReader.read(meeting.requestId, body)) }
            .isInstanceOfSatisfying(AiResultInvalidException::class.java) {
                assertThat(it.rules).containsExactly(MeetingAnalysisRejectReason.REFERENCE_OUT_OF_SCOPE)
            }
        assertThat(requests.findById(meeting.requestId)?.callbackBody).isNull()
        assertThat(reviews.findByNoteId(meeting.noteId)).isNull()
    }

    @Test
    fun `성공 콜백의 할 일 담당·기한이 검토본 1판에 들어갑니다`() {
        val meeting = meeting()
        val speaker = """{"type":"SPEAKER","speakerId":"label:S1"}"""
        val body = callback(meeting, listOf(assignment(meeting.action, speaker, "\"2026-09-18\"")))

        receive(meeting.requestId, callbackReader.read(meeting.requestId, body))

        val items = requireNotNull(reviews.findByNoteId(meeting.noteId)).items
        val action = items.single { it.kind == ProposalKind.ACTION_ITEM }
        assertThat(action.assignee).isEqualTo(Assignee.speaker(meeting.noteId, "S1"))
        assertThat(action.due).isEqualTo(LocalDate.parse("2026-09-18"))
        assertThat(items.single { it.kind == ProposalKind.DECISION }.assignee).isNull()
        assertThat(requests.findById(meeting.requestId)?.lateCallbackAt).isNull()
    }

    @Test
    fun `할 일이 아닌 명제의 담당·요청 밖 화자·프로젝트에 없는 대상은 콜백을 거절합니다`() {
        val meeting = meeting()
        val outsider = """{"type":"SPEAKER","speakerId":"label:S9"}"""
        val cases = mapOf(
            MeetingAnalysisRejectReason.ASSIGNMENT_NOT_TASK to
                callback(meeting, listOf(assignment(meeting.decision, "null", "\"2026-09-18\""))),
            MeetingAnalysisRejectReason.ASSIGNEE_OUT_OF_SCOPE to
                callback(meeting, listOf(assignment(meeting.action, outsider, "null"))),
            MeetingAnalysisRejectReason.TARGET_OUT_OF_SCOPE to
                callback(meeting, projectRelations = listOf(projectRelation(meeting))),
        )

        cases.forEach { (reason, body) ->
            assertThatThrownBy { receive(meeting.requestId, callbackReader.read(meeting.requestId, body)) }
                .isInstanceOfSatisfying(AiResultInvalidException::class.java) {
                    assertThat(it.rules).containsExactly(reason)
                }
        }
        assertThat(requests.findById(meeting.requestId)?.callbackBody).isNull()
        assertThat(reviews.findByNoteId(meeting.noteId)).isNull()
    }

    @Test
    fun `재요청 뒤 늦게 온 옛 요청의 성공 콜백은 보관만 하고 검토본은 최신 요청의 콜백이 만듭니다`() {
        val meeting = meeting()
        val retryId = TSID.Factory.getTsid().toString()
        val retry = meeting.copy(requestId = retryId, requestBody = capture(meeting.userId, meeting.noteId, retryId))
        val speaker = """{"type":"SPEAKER","speakerId":"label:S1"}"""
        val late = callback(meeting, listOf(assignment(meeting.action, speaker, "null")))
        val latest = callback(
            retry,
            listOf(assignment(retry.action, "null", "\"2026-09-25\"")),
            runId = TSID.Factory.getTsid().toString(),
        )

        receive(meeting.requestId, callbackReader.read(meeting.requestId, late))

        assertThat(requests.findById(meeting.requestId)?.callbackBody).isNotNull()
        assertThat(reviews.findByNoteId(meeting.noteId)).isNull()

        receive(retryId, callbackReader.read(retryId, latest))

        val action = requireNotNull(reviews.findByNoteId(meeting.noteId)).items.single {
            it.kind == ProposalKind.ACTION_ITEM
        }
        assertThat(action.assignee).isNull()
        assertThat(action.due).isEqualTo(LocalDate.parse("2026-09-25"))
    }

    @Test
    fun `요청 뒤 늦은 실행이 명제 판을 올려도 같은 명제의 담당·기한이 검토본에 들어갑니다`() {
        val meeting = meeting()
        val target = ProposalKey(meeting.action["proposalId"].stringValue(), meeting.action["revision"].longValue())
        val amend = ProposalDelta(AmendOperation, target, null, "고친 내용", emptyList(), emptyList(), "{}", "{}")
        val runId = TSID.Factory.getTsid().toString()
        apply(ApplyTranscriptAnalysisRunCommand(meeting.noteId, runId, 1, 1, listOf(amend), emptyList()))
        val speaker = """{"type":"SPEAKER","speakerId":"label:S1"}"""
        val body = callback(meeting, listOf(assignment(meeting.action, speaker, "\"2026-09-18\"")))

        receive(meeting.requestId, callbackReader.read(meeting.requestId, body))

        val action = requireNotNull(reviews.findByNoteId(meeting.noteId)).items.single {
            it.kind == ProposalKind.ACTION_ITEM
        }
        assertThat(action.originalProposalRef?.revision).isEqualTo(target.revision + 1)
        assertThat(action.assignee).isEqualTo(Assignee.speaker(meeting.noteId, "S1"))
        assertThat(action.due).isEqualTo(LocalDate.parse("2026-09-18"))
    }

    @Test
    fun `옛 요청도 담당 영역을 함께 요청하고 그 결과의 담당·기한이 검토본에 들어가 판이 오릅니다`(recorded: ApplicationEvents) {
        val meeting = meeting()
        val speaker = """{"type":"SPEAKER","speakerId":"label:S1"}"""
        val body = enrichmentCallback(meeting, enrichment(meeting.action, speaker, "\"2026-10-09\""))
        val eventsBefore = recorded.stream(MeetingAnalysisChangedEvent::class.java).count()

        receive(meeting.requestId, callbackReader.read(meeting.requestId, body))

        assertThat(requests.findById(meeting.requestId)?.requestedRegions)
            .contains(MeetingAnalysisRegion.ITEM_ENRICHMENT)
        val review = requireNotNull(reviews.findByNoteId(meeting.noteId))
        val action = review.items.single { it.kind == ProposalKind.ACTION_ITEM }
        assertThat(action.assignee).isEqualTo(Assignee.speaker(meeting.noteId, "S1"))
        assertThat(action.due).isEqualTo(LocalDate.parse("2026-10-09"))
        assertThat(action.edited).isFalse()
        assertThat(action.revision).isEqualTo(2)
        assertThat(review.revision).isEqualTo(2)
        assertThat(recorded.stream(MeetingAnalysisChangedEvent::class.java).count()).isEqualTo(eventsBefore + 1)
    }

    @Test
    fun `사람이 고친 항목은 늦게 온 담당 결과가 덮지 않습니다`() {
        val meeting = meeting()
        TransactionTemplate(transactions).executeWithoutResult {
            createReview.ensure(meeting.noteId)
            val review = requireNotNull(reviews.findByNoteIdForUpdate(meeting.noteId))
            val action = review.items.single { it.kind == ProposalKind.ACTION_ITEM }
            val edited = action.copy(
                edited = true,
                assignee = Assignee.user(meeting.userId),
                due = LocalDate.parse("2026-12-01"),
            )
            review.replace(review.revision, action.revision, edited)
            reviews.save(review)
        }
        val speaker = """{"type":"SPEAKER","speakerId":"label:S1"}"""
        val body = enrichmentCallback(meeting, enrichment(meeting.action, speaker, "\"2026-10-09\""))

        receive(meeting.requestId, callbackReader.read(meeting.requestId, body))

        val review = requireNotNull(reviews.findByNoteId(meeting.noteId))
        val action = review.items.single { it.kind == ProposalKind.ACTION_ITEM }
        assertThat(action.assignee).isEqualTo(Assignee.user(meeting.userId))
        assertThat(action.due).isEqualTo(LocalDate.parse("2026-12-01"))
        assertThat(review.revision).isEqualTo(2)
    }

    private fun enrichment(proposal: JsonNode, assignee: String, due: String) =
        """{"proposal":$proposal,"assignee":$assignee,"due":$due,"citations":[]}"""

    /** 옛 모양 콜백의 ITEM_ENRICHMENT 영역만 성공으로 바꿉니다. 나머지 영역은 실패로 남습니다. */
    private fun enrichmentCallback(meeting: Meeting, vararg assignments: String): String {
        val body = meetingAnalysisResponse(mapper, meeting.requestBody, true)
        val region = body["regions"].single { it["region"].stringValue() == "ITEM_ENRICHMENT" } as ObjectNode
        region.remove("error")
        region.put("status", "SUCCEEDED").put("resultVersion", TSID.Factory.getTsid().toString())
        region.set("result", mapper.readTree("""{"assignments":[${assignments.joinToString(",")}]}"""))
        return body.toString()
    }

    private data class Meeting(
        val userId: String,
        val projectId: String,
        val noteId: String,
        val requestId: String,
        val requestBody: String,
        val segmentId: String,
        val action: JsonNode,
        val decision: JsonNode,
    )

    /** 라벨 S1 발화 하나에 할 일·결정 명제가 걸린 종료 회의와 그 분석 요청. */
    private fun meeting(): Meeting {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
        val segment = TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "금요일까지 합니다", 0, 1_000)
        val segmentId = requireNotNull(segments.save(segment.apply { assignSpeaker("S1") }).id)
        val deltas = listOf(ProposalKind.ACTION_ITEM, ProposalKind.DECISION).map { kind ->
            val citation = Citation(segmentId, CitationRole.SUPPORTS, "{}")
            ProposalDelta(CreateOperation, null, kind, "저장 내용", emptyList(), listOf(citation), "{}", "{}")
        }
        apply(ApplyTranscriptAnalysisRunCommand(f.noteId, TSID.Factory.getTsid().toString(), 1, 1, deltas, emptyList()))
        val requestId = TSID.Factory.getTsid().toString()
        val body = capture(f.userId, f.noteId, requestId)
        val proposals = mapper.readTree(body)["inputs"]["proposals"]
        fun reference(kind: ProposalKind) = proposals.single { it["kind"].stringValue() == kind.name }["reference"]
        return Meeting(
            f.userId,
            f.projectId,
            f.noteId,
            requestId,
            body,
            segmentId,
            reference(ProposalKind.ACTION_ITEM),
            reference(ProposalKind.DECISION),
        )
    }

    private fun callback(
        meeting: Meeting,
        assignments: List<String> = emptyList(),
        projectRelations: List<String> = emptyList(),
        runId: String? = null,
        summary: String? = null,
    ): String {
        val body = meetingAnalysisResponse(mapper, meeting.requestBody, true)
        runId?.let { body.put("runId", it) }
        val region = body["regions"][0] as ObjectNode
        region.remove("error")
        region.put("status", "SUCCEEDED").put("resultVersion", TSID.Factory.getTsid().toString())
        val result = """{"contexts":[],"relations":[],"assignments":[${assignments.joinToString(",")}],""" +
            """"projectRelations":[${projectRelations.joinToString(",")}],"taskChanges":[]}"""
        region.set("result", mapper.readTree(result))
        summary?.let {
            val summaryRegion = body["regions"].single { r -> r["region"].stringValue() == "SUMMARY" } as ObjectNode
            summaryRegion.remove("error")
            summaryRegion.put("status", "SUCCEEDED").put("resultVersion", TSID.Factory.getTsid().toString())
            summaryRegion.set("result", mapper.readTree(it))
        }
        return body.toString()
    }

    private fun assignment(proposal: JsonNode, assignee: String, due: String) =
        """{"proposal":$proposal,"assignee":$assignee,"assigneeCandidates":[],""" +
            """"due":$due,"dueCandidates":[],"citations":[]}"""

    private fun projectRelation(meeting: Meeting, target: String = TSID.Factory.getTsid().toString()) =
        """{"source":${meeting.action},""" +
            """"target":{"type":"APPROVED","itemId":"$target","revision":1},""" +
            """"kind":"REPLACES","label":"대체","definitionVersion":1,"judgment":"PROPOSED","endsTarget":true,""" +
            """"reason":"회의에서 바꿈","conditions":null,"citations":["${meeting.segmentId}"]}"""

    @Test
    fun `판 2 종결의 프로젝트 대비가 실패하면 재요청 계기를 내고 중간 콜백과 옛 콜백에는 내지 않는다`(recorded: ApplicationEvents) {
        val requestId = v2Request()
        val failed = """{"region":"RELATIONS","status":"FAILED","error":{"code":"MODEL","message":"x"}}"""

        receiveV2(requestId, "RUNNING", summaryRegion("요약"))
        assertThat(recorded.stream(MeetingAnalysisRelationsFailedEvent::class.java)).isEmpty()

        receiveV2(requestId, "TERMINAL", summaryRegion("요약"), failed)
        assertThat(recorded.stream(MeetingAnalysisRelationsFailedEvent::class.java).toList()).singleElement()
            .satisfies({ assertThat(it.noteId).isEqualTo(requireNotNull(requests.findById(requestId)).noteId) })
    }

    @Test
    fun `판 2 중간 콜백을 저장하고 정해진 영역이 늘어난 종결로 교체한다`() {
        val requestId = v2Request()

        receiveV2(requestId, "RUNNING", summaryRegion("요약"))
        assertThat(storedStatus(requestId)).isEqualTo("RUNNING")

        receiveV2(requestId, "TERMINAL", summaryRegion("요약"), relationsRegion())
        val stored = requireNotNull(requests.findById(requestId))
        assertThat(storedStatus(requestId)).isEqualTo("TERMINAL")
        assertThat(mapper.readTree(stored.callbackBody)["regions"].size()).isEqualTo(2)
    }

    @Test
    fun `판 2 는 RELATIONS 를 기다리지 않고 처음 저장된 중간 콜백에서 검토본을 만든다`() {
        val requestId = v2Request()

        receiveV2(requestId, "RUNNING", summaryRegion("요약"))

        assertThat(reviews.findByNoteId(requireNotNull(requests.findById(requestId)).noteId)).isNotNull()
    }

    @Test
    fun `같거나 줄어든 콜백과 종결 뒤 중간 콜백은 아무것도 바꾸지 않는다`() {
        val requestId = v2Request()
        receiveV2(requestId, "TERMINAL", summaryRegion("요약"), relationsRegion())
        val before = requireNotNull(requests.findById(requestId)).callbackBody

        receiveV2(requestId, "RUNNING", summaryRegion("요약"))
        receiveV2(requestId, "TERMINAL", summaryRegion("요약"), relationsRegion())

        assertThat(requireNotNull(requests.findById(requestId)).callbackBody).isEqualTo(before)
    }

    @Test
    fun `이미 정해진 영역의 내용이 다른 콜백은 충돌이다`() {
        val requestId = v2Request()
        receiveV2(requestId, "RUNNING", summaryRegion("요약"))

        assertThatThrownBy { receiveV2(requestId, "TERMINAL", summaryRegion("다른 요약"), relationsRegion()) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
    }

    @Test
    fun `저장한 뒤 거절돼도 원문은 남고 그 요청은 더 받지 않는다`() {
        val requestId = v2Request()
        receiveV2(requestId, "RUNNING", summaryRegion("요약"))

        rejection(
            requestId,
            AiResultInvalidException(requestId, rules = listOf(MeetingAnalysisRejectReason.RESULT_MISSING)),
        )

        val stored = requireNotNull(requests.findById(requestId))
        assertThat(stored.rejectedAt).isNotNull()
        assertThat(stored.callbackBody).isNotNull()
        assertThatThrownBy { receiveV2(requestId, "TERMINAL", summaryRegion("요약"), relationsRegion()) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
    }

    @Test
    fun `회의 뒤 안건 확정 결과는 노트의 안건을 통째로 바꾸고 누적 콜백에서도 같은 안건을 잇는다`() {
        val f = fixtures.memberWithNote()
        val decision = fixtures.proposals(f.noteId, ProposalKind.DECISION to "화요일에 배포한다").single().proposalId
        val requestId = v2Request(f)

        receiveV2(requestId, "RUNNING", settledSummary(decision))
        val first = agendas.findAllByNoteId(f.noteId).single()
        receiveV2(requestId, "TERMINAL", settledSummary(decision), relationsRegion())

        val again = agendas.findAllByNoteId(f.noteId).single()
        assertThat(again.id).isEqualTo(first.id)
        assertThat(again.title).isEqualTo("배포")
        assertThat(again.summary).isEqualTo("화요일 배포로 정했다")
        assertThat(again.proposalIds).containsExactly(decision)
        assertThat(agendas.findAsOfSequence(f.noteId)).isEqualTo(9)
    }

    @Test
    fun `회의 뒤 안건을 0개로 확정해도 분석이 안건을 썼다고 남는다`() {
        val f = fixtures.memberWithNote()
        val requestId = v2Request(f)
        assertThat(agendas.isAnalyzed(f.noteId)).isFalse()

        receiveV2(
            requestId,
            "RUNNING",
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"$V2_RESULT",""" +
                """"result":{"headline":"요약","decisions":[],"asOfSequence":9,"sections":[]}}""",
        )

        assertThat(agendas.findAllByNoteId(f.noteId)).isEmpty()
        assertThat(agendas.isAnalyzed(f.noteId)).isTrue()
    }

    @Test
    fun `안건 확정이 다른 노트의 명제를 소속으로 실으면 콜백을 거절하고 안건은 그대로다`() {
        val f = fixtures.memberWithNote()
        val foreign = fixtures.proposals(fixtures.memberWithNote().noteId, ProposalKind.DECISION to "남의 결정")
            .single().proposalId
        val requestId = v2Request(f)

        assertThatThrownBy { receiveV2(requestId, "RUNNING", settledSummary(foreign)) }
            .isInstanceOf(AiResultInvalidException::class.java)

        assertThat(agendas.findAllByNoteId(f.noteId)).isEmpty()
        assertThat(requireNotNull(requests.findById(requestId)).callbackBody).isNull()
    }

    @Test
    fun `회의 간 연결은 출발만 요청 범위를 보고 앞선 노트를 가리키는 도착은 그대로 받는다`() {
        val f = fixtures.memberWithNote()
        val source = fixtures.proposals(f.noteId, ProposalKind.DECISION to "목요일로 바꾼다").single()
        val prior = fixtures.memberWithNote()
        val target = fixtures.proposals(prior.noteId, ProposalKind.DECISION to "화요일에 배포한다").single()
        val sourceRef = """{"proposalId":"${source.proposalId}","revision":${source.revision}}"""
        val requestId = v2Request(f, """[{"reference":$sourceRef,"kind":"DECISION"}]""")
        val targetRef = """{"noteId":"${prior.noteId}",""" +
            """"proposalId":"${target.proposalId}","revision":${target.revision}}"""
        val links = """"meetingLinks":[{"source":$sourceRef,"target":$targetRef,"kind":"SUPERSEDES",""" +
            """"evidenceSequences":[1],"reason":"요일이 바뀌었다"}],""" +
            """"agendaLinks":[{"source":{"ref":"a1"},"target":{"noteId":"${prior.noteId}","agendaId":"0HZX2K7M9Q4G1"}}]"""

        receiveV2(
            requestId,
            "RUNNING",
            """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"$V2_RESULT",""" +
                """"result":{"projectRelations":[],"taskChanges":[],$links}}""",
        )

        val stored = mapper.readTree(requireNotNull(requests.findById(requestId)).callbackBody)
        assertThat(stored["regions"][0]["result"]["meetingLinks"][0]["kind"].stringValue()).isEqualTo("SUPERSEDES")
    }

    private fun settledSummary(proposalId: String) =
        """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"$V2_RESULT",""" +
            """"result":{"headline":"요약","decisions":[],"asOfSequence":9,"sections":[{"ref":"a1","title":"배포",""" +
            """"completed":false,"proposalIds":["$proposalId"],"summary":"화요일 배포로 정했다",""" +
            """"description":[],"conclusions":[],"openItems":[]}]}}"""

    private fun v2Request(f: MemberWithNote = fixtures.memberWithNote(), proposals: String = "[]"): String {
        val requestId = TSID.Factory.getTsid().toString()
        val body = """{"schemaVersion":2,"requestId":"$requestId","requestedRegions":["SUMMARY","RELATIONS"],""" +
            """"inputs":{"noteId":"${f.noteId}","projectId":"${f.projectId}","proposals":$proposals,"utterances":[]}}"""
        requests.save(
            MeetingAnalysisRequest.create(
                requestId,
                f.noteId,
                f.userId,
                body,
                listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            ),
        )
        return requestId
    }

    private fun receiveV2(requestId: String, status: String, vararg regions: String) {
        val body = """{"schemaVersion":2,"runId":"$V2_RUN","inputVersion":"v","status":"$status",""" +
            """"regions":[${regions.joinToString(",")}]}"""
        receive(requestId, callbackReader.read(requestId, body))
    }

    private fun summaryRegion(headline: String) =
        """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"$V2_RESULT",""" +
            """"result":{"headline":"$headline","decisions":[],"sections":[]}}"""

    private fun relationsRegion() = """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"$V2_RESULT",""" +
        """"result":{"projectRelations":[],"taskChanges":[]}}"""

    private fun storedStatus(requestId: String) =
        mapper.readTree(requireNotNull(requests.findById(requestId)).callbackBody)["status"].stringValue()
}

private val V2_RUN = TSID.Factory.getTsid().toString()
private val V2_RESULT = TSID.Factory.getTsid().toString()
