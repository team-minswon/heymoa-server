package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.AppendRelationEventsCommand
import com.heymoa.proposal.application.dto.RelationAppendResult
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventRejectReason
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.shared.application.event.RelationChangedEvent
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.RelationKey
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.onNewThread
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

@RecordApplicationEvents
class AppendRelationEventsServiceIT(
    private val append: AppendRelationEventsService,
    private val getEvents: GetRelationEventsService,
    private val relations: ReadNoteRelationsHandler,
    private val fixtures: Fixtures,
    private val projects: com.heymoa.shared.application.ProjectReader,
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val transaction = TransactionTemplate(transactionManager)

    @Test
    fun `관계 덧붙이기는 삭제의 프로젝트 잠금을 기다리는 동안 회의를 잠그지 않는다`() {
        val f = fixtures.memberWithNote()
        val (a, b) = fixtures.proposals(f.noteId, ProposalKind.DECISION to "결정", ProposalKind.QUESTION to "질문")
        fixtures.approvedNodes(f, ProposalKind.DECISION to "독립 결정")
        val command = command(
            f.noteId,
            draft(
                RelationEventType.ASSERTED,
                ProposalKey(a.proposalId, a.revision),
                ProposalKey(b.proposalId, b.revision),
            ),
        )
        lateinit var writing: CompletableFuture<List<RelationAppendResult>>
        try {
            transaction.executeWithoutResult {
                projects.findByIdForUpdate(f.projectId)
                val owner = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!
                writing = onNewThread { append(command) }
                await().atMost(java.time.Duration.ofSeconds(5)).until {
                    jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                        Int::class.java,
                        owner,
                    )!! > 0
                }
                assertThat(
                    jdbc.queryForObject(
                        "SELECT id FROM notes WHERE id = ? FOR UPDATE NOWAIT",
                        String::class.java,
                        f.noteId,
                    ),
                ).isEqualTo(f.noteId)
            }
        } finally {
            writing.get(5, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    @Test
    fun `사건마다 받거나 거절하고 받은 것만 순번을 받아 원장에 남긴다`(events: ApplicationEvents) {
        val (noteId, a, b) = note()
        val results = append(
            command(
                noteId,
                draft(RelationEventType.ASSERTED, a, b),
                draft(RelationEventType.ASSERTED, a, ProposalKey(b.proposalId, 9)),
                draft(RelationEventType.ASSERTED, a, a.copy(revision = 1)),
                draft(RelationEventType.FLAGGED, a, b),
            ),
        )

        assertThat(results).containsExactly(
            RelationAppendResult.applied(1),
            RelationAppendResult.rejected(RelationEventRejectReason.UNKNOWN_REVISION),
            RelationAppendResult.rejected(RelationEventRejectReason.SAME_PROPOSAL),
            RelationAppendResult.applied(2),
        )
        assertThat(getEvents(noteId, 0, 100).events.map { it.sequence to it.type })
            .containsExactly(1L to RelationEventType.ASSERTED, 2L to RelationEventType.FLAGGED)
        assertThat(relations.open(noteId).map { it.relationKey }).containsExactly(key(a, b))
        assertThat(events.stream(RelationChangedEvent::class.java).toList().single().relations)
            .containsExactly(RelationChangedEvent.Change(key(a, b), true))
    }

    @Test
    fun `같은 바퀴 키로 다시 오면 첫 응답을 돌려주고 원장에 다시 쌓지 않는다`(events: ApplicationEvents) {
        val (noteId, a, b) = note()
        val command =
            command(
                noteId,
                draft(RelationEventType.ASSERTED, a, b),
                draft(RelationEventType.ASSERTED, b, a.copy(revision = 7)),
            )
        val first = append(command)
        events.clear()

        val again = append(command.copy(events = command.events.take(1)))

        assertThat(again).isEqualTo(first)
        assertThat(getEvents(noteId, 0, 100).events).hasSize(1)
        assertThat(events.stream(RelationChangedEvent::class.java).toList()).isEmpty()
    }

    @Test
    fun `닫는 사건은 관계를 닫아 알리고 이어 읽기는 다음 쪽 순번을 준다`(events: ApplicationEvents) {
        val (noteId, a, b) = note()
        append(command(noteId, draft(RelationEventType.ASSERTED, a, b)))
        append(command(noteId, draft(RelationEventType.WITHDRAWN, a, b), draft(RelationEventType.ASSERTED, b, a)))

        assertThat(relations.open(noteId).map { it.relationKey }).containsExactly(key(b, a))
        assertThat(events.stream(RelationChangedEvent::class.java).toList().last().relations).containsExactly(
            RelationChangedEvent.Change(key(a, b), false),
            RelationChangedEvent.Change(key(b, a), true),
        )
        val page = getEvents(noteId, 0, 2)
        assertThat(page.events.map { it.sequence }).containsExactly(1L, 2L)
        assertThat(page.nextSince).isEqualTo(2L)
        assertThat(getEvents(noteId, 2, 2).let { it.events.map { e -> e.sequence } to it.nextSince })
            .isEqualTo(listOf(3L) to null)
    }

    @Test
    fun `동시에 온 두 바퀴도 노트 잠금으로 순번이 겹치거나 비지 않는다`() {
        val (noteId, a, b) = note()
        val start = CountDownLatch(1)
        val futures = (1..2).map {
            onNewThread {
                start.await()
                append(command(noteId, draft(RelationEventType.ASSERTED, a, b), draft(RelationEventType.FLAGGED, a, b)))
            }
        }
        start.countDown()
        futures.forEach { it.join() }

        assertThat(getEvents(noteId, 0, 100).events.map { it.sequence }).containsExactly(1L, 2L, 3L, 4L)
    }

    private fun note(): Triple<String, ProposalKey, ProposalKey> {
        val note = fixtures.memberWithNote()
        val (a, b) = fixtures.proposals(note.noteId, ProposalKind.DECISION to "결정", ProposalKind.QUESTION to "질문")
        return Triple(note.noteId, ProposalKey(a.proposalId, a.revision), ProposalKey(b.proposalId, b.revision))
    }

    private fun command(noteId: String, vararg drafts: RelationEventDraft) =
        AppendRelationEventsCommand(noteId, TSID.Factory.getTsid().toString(), drafts.toList())

    private fun draft(type: RelationEventType, source: ProposalKey, target: ProposalKey) =
        RelationEventDraft(type, RelationEventActor.AI, source, target, "SUPPORTS", 1, "뒷받침", null, null)

    private fun key(source: ProposalKey, target: ProposalKey) =
        RelationKey(source.proposalId, target.proposalId, "SUPPORTS")
}
