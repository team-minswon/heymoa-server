package com.heymoa.note.domain

import com.heymoa.note.domain.AgendaSettlement.Draft
import com.heymoa.note.domain.AgendaSettlement.Result
import com.heymoa.note.domain.AgendaSettlement.Rule
import com.heymoa.note.domain.AgendaSettlement.Writer
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class AgendaSettlementTest :
    DescribeSpec({
        val noteId = "0HZNOTE0001AB"
        val proposals = setOf("P1", "P2", "P3")

        fun agenda(id: String, title: String, origin: Agenda.Origin? = null) =
            Agenda(id, noteId, title, false, emptyList(), origin = origin)

        fun draft(
            title: String,
            agendaId: String? = null,
            ref: String? = null,
            members: List<String> = emptyList(),
            description: List<Agenda.Sentence> = emptyList(),
        ) = Draft(agendaId, ref, title, false, members, description)

        fun settle(current: List<Agenda>, drafts: List<Draft>, writer: Writer) =
            AgendaSettlement.settle(noteId, current, drafts, writer, proposals)

        fun settled(current: List<Agenda>, drafts: List<Draft>, writer: Writer) =
            settle(current, drafts, writer).shouldBeInstanceOf<Result.Settled>().agendas

        fun rejected(current: List<Agenda>, drafts: List<Draft>, writer: Writer = Writer.LiveSettle) =
            settle(current, drafts, writer).shouldBeInstanceOf<Result.Rejected>().rules

        describe("확정은") {
            it("이어 쓴 안건의 자리를 지키고 새 안건은 끝에 붙인다") {
                val current = listOf(agenda("A1", "일정"), agenda("A2", "예산"))

                val agendas = settled(
                    current,
                    listOf(draft("채용", ref = "r1"), draft("예산 확정", agendaId = "A2", members = listOf("P1"))),
                    Writer.LiveSettle,
                )

                agendas.map { it.id } shouldBe listOf("A2", null)
                agendas.first().title shouldBe "예산 확정"
            }

            it("회의 뒤 분석은 기존 안건의 ID 를 유지하며 최종 섹션 순서로 저장한다") {
                val current = listOf(agenda("A1", "일정"), agenda("A2", "예산"))
                val result = settled(
                    current,
                    listOf(
                        draft("새 안건", ref = "r1"),
                        draft("예산", agendaId = "A2"),
                        draft("일정", agendaId = "A1"),
                    ),
                    Writer.Analysis("REQ1"),
                )
                result.map { it.id } shouldBe listOf(null, "A2", "A1")
            }

            it("같은 분석 요청의 같은 ref 는 처음 만든 안건을 잇고 다른 요청의 ref 는 새 안건이다") {
                val current = listOf(agenda("A1", "채용", origin = Agenda.Origin("REQ1", "r1")))

                settled(current, listOf(draft("채용", ref = "r1")), Writer.Analysis("REQ1")).single().id shouldBe "A1"
                settled(current, listOf(draft("채용", ref = "r1")), Writer.Analysis("REQ2")).single().id shouldBe null
            }

            it("분석이 직전 목록에 없는 agendaId 를 보내면 새 안건으로 받고 회의 중 확정은 막는다") {
                val current = listOf(agenda("C1", "합친 안건"))
                val drafts = listOf(draft("채용", agendaId = "A1", ref = "r1"))

                val agenda = settled(current, drafts, Writer.Analysis("REQ1")).single()
                agenda.id shouldBe null
                agenda.origin shouldBe Agenda.Origin("REQ1", "r1")
                rejected(current, drafts) shouldBe listOf(Rule.UNKNOWN_AGENDA)
            }
        }

        describe("규칙은") {
            val current = listOf(agenda("A1", "채용", origin = Agenda.Origin("REQ1", "r1")))

            it("ref 가 이미 풀린 안건 id 를 다른 안건이 직접 실으면 같은 안건이 둘이라 막는다") {
                rejected(
                    current,
                    listOf(draft("가", ref = "r1"), draft("나", agendaId = "A1")),
                    Writer.Analysis("REQ1"),
                ) shouldBe listOf(Rule.DUPLICATE_AGENDA)
            }

            it("직전 목록에 없는 agendaId 와 이 노트에 없는 명제를 함께 알린다") {
                rejected(current, listOf(draft("가", agendaId = "ZZ", members = listOf("P9")))) shouldBe
                    listOf(Rule.UNKNOWN_AGENDA, Rule.UNKNOWN_PROPOSAL)
            }

            it("명제 하나가 두 안건에 속하는 것을 막는다") {
                rejected(
                    current,
                    listOf(draft("가", members = listOf("P1")), draft("나", members = listOf("P1"))),
                ) shouldBe listOf(Rule.PROPOSAL_IN_TWO_AGENDAS)
            }

            it("문장의 근거 명제가 안건 밖이면 막는다") {
                rejected(
                    current,
                    listOf(
                        draft("가", members = listOf("P1"), description = listOf(Agenda.Sentence("설명", listOf("P2")))),
                    ),
                ) shouldBe listOf(Rule.SENTENCE_OUTSIDE_AGENDA)
            }

            it("소속이 비어 있는 안건은 받는다") {
                settled(current, listOf(draft("채용", agendaId = "A1")), Writer.LiveSettle).single().id shouldBe "A1"
            }
        }

        describe("읽을 때") {
            it("빼라는 명제를 소속과 문장 근거에서 뺀다") {
                val agenda = Agenda(
                    "A1",
                    noteId,
                    "가",
                    false,
                    listOf("P1", "P2"),
                    description = listOf(Agenda.Sentence("설명", listOf("P1", "P2"))),
                ).without(setOf("P2"))

                agenda.proposalIds shouldBe listOf("P1")
                agenda.description.single().proposalIds shouldBe listOf("P1")
            }
        }
    })
