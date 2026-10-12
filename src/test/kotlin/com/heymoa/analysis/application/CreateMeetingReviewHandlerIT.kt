package com.heymoa.analysis.application

import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier

class CreateMeetingReviewHandlerIT(
    private val create: CreateMeetingReviewHandler,
    private val reviews: MeetingReviewRepository,
    private val fixtures: Fixtures,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `요청 A 와 요청 B 의 콜백이 같은 노트에 동시에 와도 검토본은 하나만 만든다`() {
        val f = fixtures.memberWithNote()
        fixtures.proposals(f.noteId, ProposalKind.DECISION to "결정")
        val barrier = CyclicBarrier(2)

        val created = (1..2).map {
            CompletableFuture.supplyAsync {
                barrier.await()
                TransactionTemplate(transactions).execute { create.ensure(f.noteId).id }
            }
        }.map { it.join() }

        assertThat(created.distinct()).hasSize(1)
        assertThat(reviews.findByNoteId(f.noteId)?.id).isEqualTo(created.first())
    }

    /** web 이 회의 간 연결을 결론 줄에 붙이는 열쇠라, 분석이 만든 항목에서 빠지면 연결이 조용히 사라집니다. */
    @Test
    fun `분석이 만든 검토 항목은 모두 원래 명제를 가리킨다`() {
        val f = fixtures.memberWithNote()
        val proposals = fixtures.proposals(f.noteId, ProposalKind.DECISION to "결정", ProposalKind.ACTION_ITEM to "할 일")

        val items = TransactionTemplate(transactions).execute { create.ensure(f.noteId) }!!.items

        assertThat(items.map { it.originalProposalRef?.proposalId })
            .containsExactlyInAnyOrderElementsOf(proposals.map { it.proposalId })
    }
}
