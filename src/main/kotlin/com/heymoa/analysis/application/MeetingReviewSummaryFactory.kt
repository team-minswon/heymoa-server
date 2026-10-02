package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationKey
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import org.springframework.stereotype.Component

/**
 * 보관한 SUMMARY 를 화면 어휘로 다시 조립합니다. 클러스터와 문단을 `ordinal` 로 합쳐 주제로 만들고, 명제 참조를 검토 항목 ID 로
 * 풀고, 관계에는 같은 callback RELATIONS 결과의 이름·이유·판정·근거를 붙입니다.
 *
 * 짝과 관계 키는 수신이 검사했고 검토본은 callback 시점 원장의 명제 전부로 만들어지므로, 여기서 어긋나면 불변식 위반입니다.
 */
@Component
class MeetingReviewSummaryFactory {
    fun create(region: MeetingSummaryRegion?, reviewItems: List<MeetingReviewItem>): MeetingReviewSummary =
        when (region?.status) {
            null -> MeetingReviewSummary.notAvailable()

            MeetingRegionStatus.FAILED -> MeetingReviewSummary.failed()

            MeetingRegionStatus.PENDING -> error("종결 callback 에 대기 중인 SUMMARY 영역이 있습니다.")

            MeetingRegionStatus.SUCCEEDED -> assemble(
                checkNotNull(region.result) { "성공한 SUMMARY 영역에 결과가 없습니다." },
                checkNotNull(region.resultVersion) { "성공한 SUMMARY 영역에 결과 판이 없습니다." },
                checkNotNull(region.relations) { "SUMMARY 가 성공했는데 RELATIONS 결과가 없습니다." },
                reviewItems,
            )
        }

    private fun assemble(
        summary: MeetingSummaryResult,
        resultVersion: String,
        relations: MeetingRelationsResult,
        reviewItems: List<MeetingReviewItem>,
    ): MeetingReviewSummary {
        val itemIds = reviewItems.mapNotNull { item -> item.originalProposalRef?.let { it.proposalId to item.itemId } }
            .toMap()
        // 사람이 추가한 항목은 명제 참조가 없어 item() 을 거치지 않고, 저장된 주제 번호로 그 주제 members 끝에 붙인다.
        val addedByTopic = reviewItems.filter { it.originalProposalRef == null && it.topicOrdinal != null }
            .groupBy { it.topicOrdinal }
        val relationByKey = relations.relations.associateBy { MeetingRelationKey(it.source, it.target, it.kind) }
        val paragraphs = summary.paragraphs.associateBy { it.ordinal }

        fun item(reference: MeetingAnalysisReference) = checkNotNull(itemIds[reference.proposalId]) {
            "SUMMARY 가 가리키는 명제의 검토 항목이 없습니다: proposalId=${reference.proposalId}"
        }

        fun items(references: List<MeetingAnalysisReference>) = references.map(::item)

        fun key(key: MeetingRelationKey) =
            MeetingReviewSummary.RelationKey(item(key.source), item(key.target), key.kind)

        fun relation(relationKey: MeetingRelationKey): MeetingReviewSummary.Relation {
            val found = checkNotNull(relationByKey[relationKey]) { "SUMMARY 가 가리키는 관계가 RELATIONS 결과에 없습니다." }
            return MeetingReviewSummary.Relation(
                key(relationKey),
                found.label,
                found.reason,
                found.judgment,
                found.citations,
            )
        }

        val topics = summary.clusters.sortedBy { it.ordinal }.map { cluster ->
            val paragraph = checkNotNull(paragraphs[cluster.ordinal]) {
                "클러스터와 짝인 문단이 없습니다: ordinal=${cluster.ordinal}"
            }
            val slots = paragraph.slots
            MeetingReviewSummary.Topic(
                cluster.ordinal,
                paragraph.topic,
                cluster.agenda?.let(::item),
                cluster.center?.let(::item),
                cluster.members.map { MeetingReviewSummary.Member(item(it.proposal), it.kind, it.uncertain) } +
                    addedByTopic[cluster.ordinal].orEmpty().map {
                        MeetingReviewSummary.Member(it.itemId, it.kind, false)
                    },
                items(cluster.also),
                cluster.relations.map(::relation),
                paragraph.sentences.map {
                    MeetingReviewSummary.Sentence(it.text, items(it.proposals), it.relations.map(::key))
                },
                MeetingReviewSummary.Outline(
                    slots.decisions.map { MeetingReviewSummary.DecisionEntry(item(it.proposal), items(it.insights)) },
                    slots.actions.map { MeetingReviewSummary.ActionItemEntry(item(it.proposal), items(it.progress)) },
                    slots.issues.map {
                        MeetingReviewSummary.IssueEntry(item(it.proposal), items(it.background), items(it.resolvedBy))
                    },
                    items(slots.observations),
                ),
                items(paragraph.open),
                cluster.signals.let {
                    MeetingReviewSummary.Signals(it.proposals, it.conclusions, it.open, it.agendaSequence)
                },
            )
        }
        return MeetingReviewSummary(
            MeetingReviewSummaryStatus.SUCCEEDED,
            resultVersion,
            summary.headline?.let { MeetingReviewSummary.Headline(it.text, it.clusters) },
            summary.lead.map { MeetingReviewSummary.LeadSentence(it.text, it.clusters) },
            topics,
        )
    }
}
