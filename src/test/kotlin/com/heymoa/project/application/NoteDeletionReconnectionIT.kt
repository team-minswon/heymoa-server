package com.heymoa.project.application

import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.Note
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Instant

class NoteDeletionReconnectionIT(
    private val fixtures: Fixtures,
    private val projects: ProjectRepository,
    private val delete: DeleteNoteService,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: com.heymoa.note.application.NoteRepository,
    private val agendas: AgendaRepository,
    private val get: GetNoteDeletionReconnectionService,
    private val generalGet: GetMeetingAnalysisRequestBodyService,
    private val receive: ReceiveNoteDeletionReconnectionService,
    private val links: ProjectMeetingLinksHandler,
    private val codec: NoteDeletionReconnectionCodec,
    private val meetings: com.heymoa.analysis.application.EndedMeetingQueryDao,
    private val outbox: OutboxEventStore,
    private val jdbc: JdbcTemplate,
    private val mapper: ObjectMapper,
    private val priorNotes: com.heymoa.analysis.application.ReadPriorNotesHandler,
    private val priorAgendaLinks: com.heymoa.analysis.application.PriorAgendaLinksReader,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private val independent = TransactionTemplate(transactionManager).apply {
        propagationBehavior = org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    private data class Graph(
        val userId: String,
        val projectId: String,
        val deleted: String,
        val before: List<String>,
        val after: List<String>,
    )

    private fun graph(): Graph {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val before = List(2) { requireNotNull(fixtures.note(f.project).id) }
        val after = List(2) { requireNotNull(fixtures.note(f.project).id) }
        val all = before + f.noteId + after
        all.forEachIndexed { index, id ->
            jdbc.update(
                "UPDATE notes SET meeting_status = 'ENDED', meeting_started_at = ?, meeting_ended_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-10-01T00:00:00Z").plusSeconds(index * 3600L)),
                java.sql.Timestamp.from(Instant.parse("2026-10-01T00:00:00Z").plusSeconds(index * 3600L + 1800)),
                id,
            )
            val propositions = fixtures.proposals(
                id,
                ProposalKind.DECISION to "주문 $index",
                ProposalKind.DECISION to "채용 $index",
            )
            tx.executeWithoutResult {
                agendas.replaceAll(
                    id,
                    propositions.mapIndexed { topic, p -> Agenda(null, id, "논점 $topic", false, listOf(p.proposalId)) },
                    1,
                )
            }
        }
        fun callback(noteId: String, targets: List<String>) {
            val sourceAgendas = agendas.findAllByNoteId(noteId)
            fun reference(id: String, ordinal: Int): Map<String, Any> {
                val p = agendas.findAllByNoteId(id)[ordinal].proposalIds.single()
                return mapOf("noteId" to id, "proposalId" to p, "revision" to 1)
            }
            val relationLinks = sourceAgendas.indices.flatMap { ordinal ->
                targets.map { target ->
                    mapOf(
                        "source" to reference(noteId, ordinal).filterKeys { it != "noteId" },
                        "target" to reference(target, ordinal),
                        "kind" to "SUCCEEDS",
                        "reason" to "기존 연결",
                        "evidenceSequences" to listOf(1),
                    )
                }
            }
            val agendaLinks = sourceAgendas.indices.flatMap { ordinal ->
                targets.map { target ->
                    mapOf(
                        "source" to mapOf("agendaId" to sourceAgendas[ordinal].id),
                        "target" to mapOf(
                            "noteId" to target,
                            "agendaId" to agendas.findAllByNoteId(target)[ordinal].id,
                        ),
                    )
                }
            }
            val result = mapOf(
                "projectRelations" to emptyList<Any>(),
                "taskChanges" to emptyList<Any>(),
                "meetingLinks" to relationLinks,
                "agendaLinks" to agendaLinks,
            )
            fixtures.meetingAnalysisV2(
                requireNotNull(notes.findById(noteId)),
                f.userId,
                listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.RELATIONS),
                mapper.writeValueAsString(
                    mapOf(
                        "region" to "RELATIONS",
                        "status" to "SUCCEEDED",
                        "resultVersion" to "fixture",
                        "result" to result,
                    ),
                ),
            )
        }
        callback(f.noteId, before)
        after.forEach { callback(it, listOf(f.noteId)) }
        return Graph(f.userId, f.projectId, f.noteId, before, after)
    }

    private fun input(g: Graph): NoteDeletionReconnectionInput {
        delete(g.userId, g.deleted)
        val request = requests.findReconnections(g.projectId).single()
        assertThat(request.kind).isEqualTo(MeetingAnalysisRequestKind.NOTE_DELETION_RECONNECTION)
        assertThat(requests.findLatestByNoteId(request.noteId)?.id).isNotEqualTo(request.id)
        assertThatThrownBy { generalGet(request.id) }.isInstanceOf(MeetingAnalysisRequestNotFoundException::class.java)
        return codec.readInput(get(request.id))
    }

    private fun success(input: NoteDeletionReconnectionInput): NoteDeletionReconnectionResult {
        val facts = input.meetings.associateBy { it.noteId }
        return NoteDeletionReconnectionResult(
            input.requestId,
            input.inputVersion,
            NoteDeletionReconnectionResult.Status.SUCCEEDED,
            input.groups.map { group ->
                val pairs = group.successors.mapIndexed { index, source ->
                    source to group.predecessors[index % group.predecessors.size]
                }
                NoteDeletionReconnectionResult.Group(
                    group.groupId,
                    pairs.map { (source, target) ->
                        val fromId = source.proposalIds.single()
                        val toId = target.proposalIds.single()
                        NoteDeletionReconnectionResult.Link(
                            NoteDeletionReconnectionResult.Reference(source.noteId, fromId, 1),
                            NoteDeletionReconnectionResult.Reference(target.noteId, toId, 1),
                            "SUCCEEDS",
                            facts.getValue(source.noteId).proposals.single {
                                it.proposalId == fromId
                            }.evidence.map { it.sequence },
                            "생존 명제 근거로 이어집니다",
                        )
                    },
                    emptyList(),
                    pairs.map { (source, target) ->
                        NoteDeletionReconnectionResult.AgendaLink(
                            NoteDeletionReconnectionResult.AgendaReference(source.noteId, source.agendaIds.single()),
                            NoteDeletionReconnectionResult.AgendaReference(target.noteId, target.agendaIds.single()),
                        )
                    },
                )
            },
        )
    }

    @Test
    fun `수락한 단일 선행은 후속 분석에 반영하고 다중 선행은 임의 선택하지 않는다`() {
        listOf(false, true).forEach { multiple ->
            val g = graph()
            val input = input(g)
            val selected = success(input)
            val result = if (!multiple) {
                selected
            } else {
                selected.copy(
                    groups = selected.groups.map { resultGroup ->
                        val group = input.groups.single { it.groupId == resultGroup.groupId }
                        resultGroup.copy(
                            agendaLinks = group.successors.flatMap { source ->
                                group.predecessors.map { target ->
                                    NoteDeletionReconnectionResult.AgendaLink(
                                        NoteDeletionReconnectionResult.AgendaReference(
                                            source.noteId,
                                            source.agendaIds.single(),
                                        ),
                                        NoteDeletionReconnectionResult.AgendaReference(
                                            target.noteId,
                                            target.agendaIds.single(),
                                        ),
                                    )
                                }
                            },
                        )
                    },
                )
            }
            receive(input.requestId, result)
            val next = fixtures.note(requireNotNull(projects.findById(g.projectId)))
            jdbc.update(
                "UPDATE notes SET meeting_started_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-10-02T00:00:00Z")),
                next.id,
            )
            val visible = links.read(g.projectId).agendaLinks
            assertThat(visible).hasSize(if (multiple) 8 else 4)
            val prior = priorNotes.read(requireNotNull(next.id)).associateBy { it.noteId }
            g.after.forEach { source ->
                agendas.findAllByNoteId(source).forEach { agenda ->
                    val expected = visible.filter { it.source.noteId == source && it.source.agendaId == agenda.id }
                    val previous = prior.getValue(source).previousAgendas[agenda.id]
                    if (multiple) {
                        assertThat(previous).isNull()
                    } else {
                        assertThat(previous?.noteId).isEqualTo(expected.single().target.noteId)
                        assertThat(previous?.agendaId).isEqualTo(expected.single().target.agendaId)
                    }
                }
            }
            if (multiple) {
                val bounded = meetings.findBefore(requireNotNull(next.id), 3)
                assertThat(bounded.map { it.noteId }).doesNotContain(g.before.first())
                assertThat(priorAgendaLinks.read(requireNotNull(next.id), bounded)).noneSatisfy {
                    assertThat(it.source.noteId).isIn(g.after)
                }
                tx.executeWithoutResult { agendas.replaceAll(g.before.first(), emptyList(), 1) }
                assertThat(priorAgendaLinks.read(requireNotNull(next.id), bounded)).hasSize(4).allSatisfy {
                    assertThat(it.target.noteId).isEqualTo(g.before.last())
                }
            }
        }
    }

    @Test
    fun `삭제 전 다중 선행과 후속을 논점별로 모으고 선택한 연결만 멱등 적용한다`() {
        val g = graph()
        val agendasBefore = (g.before + g.after).associateWith { agendas.findAllByNoteId(it) }
        val input = input(g)
        assertThat(input.groups).hasSize(2)
        assertThat(input.groups).allSatisfy {
            assertThat(it.predecessors).hasSize(2)
            assertThat(it.successors).hasSize(2)
        }
        assertThat(input.meetings.map { it.noteId }).doesNotContain(g.deleted)
        assertThat(get(input.requestId)).doesNotContain(g.deleted)
        val result = success(input)
        receive(input.requestId, result)
        receive(input.requestId, result)
        val actual = links.read(g.projectId)
        assertThat(actual.meetingLinks).hasSize(4)
        assertThat(actual.agendaLinks).hasSize(4)
        assertThat(actual.meetingLinks).allSatisfy {
            assertThat(it.source.noteId).isIn(g.after)
            assertThat(it.target.noteId).isIn(g.before)
        }
        agendasBefore.forEach { (id, before) -> assertThat(agendas.findAllByNoteId(id)).isEqualTo(before) }
        assertThatThrownBy { receive(input.requestId, result.copy(groups = result.groups.reversed())) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
    }

    @Test
    fun `후속이 없는 마지막 회의는 재연결 없이 물리 삭제와 삭제 알림을 수행한다`() {
        val g = graph()
        delete(g.userId, g.after.last())
        assertThat(requests.findReconnections(g.projectId)).isEmpty()
        assertThat(notes.findById(g.after.last())).isNull()
        assertThat(outbox.findAll().map { it.eventType }).contains("NOTE_DELETED")
        assertThat(outbox.findAll().map { it.eventType }).doesNotContain("NOTE_DELETION_RECONNECTION_REQUESTED")
    }

    @Test
    fun `같은 시각과 미래의 항목은 선행 또는 후속 후보로 승격하지 않는다`() {
        val g = graph()
        jdbc.update(
            "UPDATE notes SET meeting_started_at = " +
                "(SELECT meeting_started_at FROM notes WHERE id = ?) WHERE id IN (?, ?)",
            g.deleted,
            g.before.last(),
            g.after.last(),
        )
        val input = input(g)
        assertThat(input.groups).allSatisfy {
            assertThat(it.predecessors.map { end -> end.noteId }).containsExactly(g.before.first())
            assertThat(it.successors.map { end -> end.noteId }).containsExactly(g.after.first())
        }
    }

    @Test
    fun `직접 연결이 없는 회의의 분석 결과를 재분석하거나 파싱하지 않는다`() {
        val g = graph()
        val project = requireNotNull(projects.findById(g.projectId))
        val other = fixtures.note(project)
        jdbc.update("UPDATE notes SET meeting_status = 'ENDED' WHERE id = ?", other.id)
        fixtures.meetingAnalysis(other, g.userId, relationsResult = "{\"unknown\":true}")

        delete(g.userId, g.deleted)

        assertThat(requests.findReconnections(g.projectId)).hasSize(1)
    }

    @Test
    fun `그룹 누락과 중복 및 다른 그룹 대상은 전체 적용을 거절한다`() {
        val input = input(graph())
        val result = success(input)
        val first = result.groups.first()
        listOf(
            result.copy(groups = result.groups.take(1)),
            result.copy(groups = listOf(first, first)),
            result.copy(
                groups = result.groups.mapIndexed { index, group ->
                    if (index != 0) group else group.copy(meetingLinks = result.groups.last().meetingLinks)
                },
            ),
        ).forEach { invalid ->
            assertThatThrownBy { receive(input.requestId, invalid) }.isInstanceOf(AiResultInvalidException::class.java)
            assertThat(requests.findById(input.requestId)?.callbackBody).isNull()
        }
    }

    @Test
    fun `생존 명제 편집 뒤 입력과 오래된 결과를 거절한다`() {
        val input = input(graph())
        val source = input.meetings.last().proposals.first()
        jdbc.update(
            "UPDATE proposals SET content = ? WHERE proposal_id = ? AND revision = ?",
            "편집한 현재 사실",
            source.proposalId,
            source.revision,
        )
        assertThatThrownBy { get(input.requestId) }.isInstanceOf(MeetingAnalysisRequestNotFoundException::class.java)
        assertThatThrownBy {
            receive(input.requestId, success(input))
        }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
    }

    @Test
    fun `추가 삭제는 전용 사본을 비우고 늦은 결과를 막는다`() {
        val g = graph()
        val input = input(g)
        delete(g.userId, g.before.first())
        val row = requireNotNull(requests.findById(input.requestId))
        assertThat(row.inputInvalidated).isTrue()
        assertThat(row.requestBody).doesNotContain(g.before.first())
        assertThatThrownBy { get(input.requestId) }.isInstanceOf(MeetingAnalysisRequestNotFoundException::class.java)
        assertThatThrownBy {
            receive(input.requestId, success(input))
        }.isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
    }

    @Test
    fun `실패는 정상 빈 연결과 구분하여 보관하고 다른 관계를 변경하지 않는다`() {
        val g = graph()
        val input = input(g)
        val failed =
            NoteDeletionReconnectionResult(
                input.requestId,
                input.inputVersion,
                NoteDeletionReconnectionResult.Status.FAILED,
                emptyList(),
                "MODEL_FAILED",
            )
        receive(input.requestId, failed)
        assertThat(links.read(g.projectId).meetingLinks).isEmpty()
        assertThat(codec.readResult(requireNotNull(requests.findById(input.requestId)?.callbackBody)).status)
            .isEqualTo(NoteDeletionReconnectionResult.Status.FAILED)
    }

    @Test
    fun `모든 그룹의 빈 성공을 받아 연결 없음으로 반영한다`() {
        val g = graph()
        val input = input(g)
        val result = success(input).copy(
            groups = input.groups.map {
                NoteDeletionReconnectionResult.Group(it.groupId, emptyList(), emptyList(), emptyList())
            },
        )
        receive(input.requestId, result)
        assertThat(links.read(g.projectId).meetingLinks).isEmpty()
        assertThat(links.read(g.projectId).agendaLinks).isEmpty()
    }

    @Test
    fun `수락 뒤 후보나 저장소 기준 회의를 지워도 다른 생존 연결은 보존한다`() {
        val g = graph()
        val input = input(g)
        receive(input.requestId, success(input))
        val anchor = requireNotNull(requests.findById(input.requestId)).noteId

        delete(g.userId, anchor)

        val remaining = links.read(g.projectId)
        assertThat(remaining.meetingLinks).hasSize(2)
        assertThat(remaining.meetingLinks).noneSatisfy { assertThat(it.source.noteId).isEqualTo(anchor) }
        val stored = requireNotNull(requests.findById(input.requestId))
        assertThat(stored.requestBody).doesNotContain(anchor)
        assertThat(stored.callbackBody).doesNotContain(anchor)
        assertThat(remaining.agendaLinks).hasSize(2)
    }

    @Test
    fun `수락한 결과 재전달은 새 일반 요청 대기 중에도 성공하며 이전 연결을 보존한다`() {
        val g = graph()
        val input = input(g)
        val result = success(input)
        receive(input.requestId, result)
        fixtures.meetingAnalysis(requireNotNull(notes.findById(g.after.first())), g.userId, callback = false)

        receive(input.requestId, result)

        assertThat(links.read(g.projectId).meetingLinks).hasSize(4)
        assertThat(links.read(g.projectId).agendaLinks).hasSize(4)
    }

    @Test
    fun `한 후속의 일반 관계 성공은 그 후속만 대체하고 다른 후속 연결을 보존한다`() {
        val g = graph()
        val input = input(g)
        receive(input.requestId, success(input))
        fixtures.meetingAnalysisV2(
            requireNotNull(notes.findById(g.after.first())),
            g.userId,
            listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.RELATIONS),
            mapper.writeValueAsString(
                mapOf(
                    "region" to "RELATIONS",
                    "status" to "SUCCEEDED",
                    "resultVersion" to "new",
                    "result" to mapOf(
                        "projectRelations" to emptyList<Any>(),
                        "taskChanges" to emptyList<Any>(),
                        "meetingLinks" to emptyList<Any>(),
                        "agendaLinks" to emptyList<Any>(),
                    ),
                ),
            ),
        )

        val actual = links.read(g.projectId)
        assertThat(actual.meetingLinks).hasSize(2).allSatisfy {
            assertThat(it.source.noteId).isEqualTo(g.after.last())
        }
        assertThat(actual.agendaLinks).hasSize(2)
    }

    @Test
    fun `새 요약의 빈 안건 연결은 그 후속의 안건만 대체한다`() {
        val g = graph()
        val input = input(g)
        receive(input.requestId, success(input))
        val sections = agendas.findAllByNoteId(g.after.first()).map {
            mapOf(
                "agendaId" to it.id,
                "title" to it.title,
                "completed" to it.completed,
                "proposalIds" to it.proposalIds,
                "description" to emptyList<Any>(),
                "conclusions" to emptyList<Any>(),
                "openItems" to emptyList<Any>(),
            )
        }
        fixtures.meetingAnalysisV2(
            requireNotNull(notes.findById(g.after.first())),
            g.userId,
            listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.SUMMARY),
            mapper.writeValueAsString(
                mapOf(
                    "region" to "SUMMARY",
                    "status" to "SUCCEEDED",
                    "resultVersion" to "new",
                    "result" to mapOf(
                        "headline" to null,
                        "decisions" to emptyList<Any>(),
                        "sections" to sections,
                        "asOfSequence" to 1,
                        "agendaLinks" to emptyList<Any>(),
                    ),
                ),
            ),
        )

        val actual = links.read(g.projectId)
        assertThat(actual.meetingLinks).hasSize(4)
        assertThat(actual.agendaLinks).hasSize(2).allSatisfy {
            assertThat(it.source.noteId).isEqualTo(g.after.last())
        }
    }

    @Test
    fun `새 관계의 빈 안건 결과는 재연결 전 요약의 생존 연결도 되살리지 않는다`() {
        val g = graph()
        val sourceAgendas = agendas.findAllByNoteId(g.after.first())
        val oldTargetAgendas = listOf(g.deleted, g.before.last()).associateWith(agendas::findAllByNoteId)
        fixtures.meetingAnalysisV2(
            requireNotNull(notes.findById(g.after.first())),
            g.userId,
            listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.SUMMARY),
            mapper.writeValueAsString(
                mapOf(
                    "region" to "SUMMARY",
                    "status" to "SUCCEEDED",
                    "resultVersion" to "old",
                    "result" to mapOf(
                        "headline" to null,
                        "decisions" to emptyList<Any>(),
                        "asOfSequence" to 1,
                        "sections" to sourceAgendas.map {
                            mapOf(
                                "agendaId" to it.id,
                                "title" to it.title,
                                "completed" to it.completed,
                                "proposalIds" to it.proposalIds,
                                "description" to emptyList<Any>(),
                                "conclusions" to emptyList<Any>(),
                                "openItems" to emptyList<Any>(),
                            )
                        },
                        "agendaLinks" to sourceAgendas.flatMapIndexed { index, agenda ->
                            oldTargetAgendas.map { (targetId, targets) ->
                                mapOf(
                                    "source" to mapOf("agendaId" to agenda.id),
                                    "target" to mapOf("noteId" to targetId, "agendaId" to targets[index].id),
                                )
                            }
                        },
                    ),
                ),
            ),
        )
        val input = input(g)
        receive(input.requestId, success(input))
        assertThat(links.read(g.projectId).agendaLinks).hasSize(4)
        fixtures.meetingAnalysisV2(
            requireNotNull(notes.findById(g.after.first())),
            g.userId,
            listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.RELATIONS),
            mapper.writeValueAsString(
                mapOf(
                    "region" to "RELATIONS",
                    "status" to "SUCCEEDED",
                    "resultVersion" to "new",
                    "result" to mapOf(
                        "projectRelations" to emptyList<Any>(),
                        "taskChanges" to emptyList<Any>(),
                        "meetingLinks" to emptyList<Any>(),
                        "agendaLinks" to emptyList<Any>(),
                    ),
                ),
            ),
        )

        assertThat(links.read(g.projectId).agendaLinks).hasSize(2).allSatisfy {
            assertThat(it.source.noteId).isEqualTo(g.after.last())
        }
    }

    @Test
    fun `잠금 전 읽은 안건이 다른 트랜잭션에서 바뀌어도 현재 입력을 보관한다`() {
        val g = graph()
        tx.executeWithoutResult {
            meetings.findInProject(g.projectId, Int.MAX_VALUE)
            independent.executeWithoutResult {
                jdbc.update("UPDATE note_agendas SET content = ? WHERE note_id = ?", "현재 수정한 안건", g.after.first())
            }
            delete(g.userId, g.deleted)
        }
        val request = requests.findReconnections(g.projectId).single()
        val input = codec.readInput(get(request.id))
        assertThat(input.meetings.single { it.noteId == g.after.first() }.agendas).allSatisfy {
            assertThat(it.title).isEqualTo("현재 수정한 안건")
        }
    }
}
