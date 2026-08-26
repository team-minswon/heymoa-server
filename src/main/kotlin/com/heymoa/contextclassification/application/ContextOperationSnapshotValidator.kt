package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import java.text.Normalizer

internal class ContextOperationSnapshotValidator(private val json: StrictOutboxJsonReader) {
    fun revision(node: JsonNode, scope: OutboxScope, expectedSourceRunKey: String?): OutboxRevision {
        json.exact(node, REVISION_FIELDS)
        val sourceRunKey = json.runKey(node, "sourceRunKey")
        if (json.tsid(node, "workspaceId") != scope.workspaceId ||
            json.tsid(node, "projectId") != scope.projectId ||
            json.tsid(node, "noteId") != scope.noteId ||
            (expectedSourceRunKey != null && sourceRunKey != expectedSourceRunKey) ||
            json.text(node, "origin") != "AI_CLASSIFIER" ||
            json.text(node, "actorType") != "AI" ||
            !json.nullable(node, "actorId").isNull ||
            json.enum<ContextCandidateRevisionSource>(node, "revisionSource") != ContextCandidateRevisionSource.LIVE
        ) {
            json.fail("revision provenance가 일치하지 않습니다")
        }
        val revision = OutboxRevision(
            json.tsid(node, "candidateId"),
            json.long(node, "revision"),
            json.enum(node, "kind"),
            json.enum(node, "status"),
            json.nullableEnum(node, "closeReason"),
            json.text(node, "content"),
            sourceRunKey,
            json.long(node, "createdSequence"),
            json.long(node, "lastEvidenceSequence"),
            json.int(node, "aiSemanticRevisionCount"),
            json.nullable(node, "resolvesCandidateId").takeUnless {
                it.isNull
            }?.let { json.tsid(node, "resolvesCandidateId") },
            json.instant(node, "createdAt"),
        )
        val codePoints = revision.content.codePointCount(0, revision.content.length)
        if (revision.revision < 1 || revision.createdSequence < 1 ||
            revision.lastEvidenceSequence < revision.createdSequence || revision.semanticCount < 0 ||
            codePoints !in 1..500 || Normalizer.normalize(revision.content, Normalizer.Form.NFC) != revision.content
        ) {
            json.fail("revision 값 범위가 올바르지 않습니다")
        }
        revision.validateStatus(json)
        return revision
    }

    fun evidence(node: JsonNode, revision: OutboxRevision): List<ContextCandidateDeliveryEvidence> {
        if (!node.isArray || node.size() !in 1..3) json.fail("evidenceLinks 개수가 올바르지 않습니다")
        val links = node.map { link ->
            json.exact(link, EVIDENCE_FIELDS)
            val role = json.enum<ContextEvidenceRole>(link, "role")
            val sources = if (role == ContextEvidenceRole.REFERENCES) setOf("WINDOW", "BATCH") else setOf("BATCH")
            validateLink(link, revision, "evidenceLinkId", sources)
            ContextCandidateDeliveryEvidence(json.tsid(link, "segmentId"), json.long(link, "sequence"), role)
        }
        if (links.map { it.segmentId to it.role }.toSet().size != links.size) {
            json.fail("evidence identity가 중복됩니다")
        }
        return links
    }

    fun anchors(node: JsonNode, revision: OutboxRevision) {
        if (!node.isArray || node.size() !in 0..3) json.fail("contextAnchorLinks 개수가 올바르지 않습니다")
        val ids = node.map { link ->
            json.exact(link, ANCHOR_FIELDS)
            validateLink(link, revision, "contextAnchorLinkId", setOf("WINDOW"))
            json.tsid(link, "segmentId")
        }
        if (ids.toSet().size != ids.size) json.fail("anchor identity가 중복됩니다")
    }

    fun validateTransition(operation: ContextCandidateOperation, from: OutboxRevision?, to: OutboxRevision) {
        if (operation == ContextCandidateOperation.CREATE) {
            if (from != null || to.revision != 1L || to.status != ContextCandidateStatus.OPEN ||
                to.closeReason != null || to.semanticCount != 0
            ) {
                json.fail("CREATE revision 전이가 올바르지 않습니다")
            }
            return
        }
        val previous = from ?: json.fail("revision operation의 fromRevision이 없습니다")
        if (previous.candidateId != to.candidateId || to.revision != previous.revision + 1) {
            json.fail("from/to revision 계보가 일치하지 않습니다")
        }
        when (operation) {
            ContextCandidateOperation.AMEND, ContextCandidateOperation.CORRECT ->
                if (!previous.sameIdentity(to) || to.semanticCount != previous.semanticCount + 1 ||
                    previous.content == to.content || previous.status != ContextCandidateStatus.OPEN
                ) {
                    json.fail("content revision 전이가 올바르지 않습니다")
                }

            ContextCandidateOperation.RETRACT ->
                if (!previous.sameCore(to) || to.semanticCount != previous.semanticCount + 1 ||
                    previous.status != ContextCandidateStatus.OPEN || to.status != ContextCandidateStatus.CLOSED ||
                    to.closeReason != ContextCandidateCloseReason.RETRACTED
                ) {
                    json.fail("RETRACT revision 전이가 올바르지 않습니다")
                }

            ContextCandidateOperation.RESOLVE -> Unit

            ContextCandidateOperation.CREATE -> error("위에서 처리했습니다")
        }
    }

    fun validateResolve(from: OutboxRevision, to: OutboxRevision, results: List<OutboxResult>) {
        if (!from.sameCore(to) || from.kind != ContextCandidateKind.QUESTION ||
            from.status != ContextCandidateStatus.OPEN || to.status != ContextCandidateStatus.CLOSED ||
            to.closeReason != ContextCandidateCloseReason.RESOLVED || to.semanticCount != from.semanticCount + 1 ||
            to.lastEvidenceSequence != from.lastEvidenceSequence ||
            results.any {
                it.revision.revision != 1L ||
                    it.revision.semanticCount != 0 ||
                    it.revision.kind == ContextCandidateKind.QUESTION ||
                    it.revision.status != ContextCandidateStatus.OPEN ||
                    it.revision.closeReason != null
            }
        ) {
            json.fail("RESOLVE revision 전이가 올바르지 않습니다")
        }
    }

    fun validateEvidence(
        operation: ContextCandidateOperation,
        from: OutboxRevision?,
        to: OutboxRevision,
        evidence: List<ContextCandidateDeliveryEvidence>,
    ) {
        val roles = evidence.map { it.role }.toSet()
        val rolesValid = when (operation) {
            ContextCandidateOperation.CREATE, ContextCandidateOperation.RESOLVE ->
                ContextEvidenceRole.SUPPORTS in roles && roles.all { it in CREATE_ROLES }

            ContextCandidateOperation.AMEND ->
                roles.any { it == ContextEvidenceRole.SUPPORTS || it == ContextEvidenceRole.CONDITIONS } &&
                    roles.all { it in AMEND_ROLES }

            ContextCandidateOperation.CORRECT ->
                ContextEvidenceRole.SUPPORTS in roles && ContextEvidenceRole.REFUTES in roles &&
                    roles.all { it in CORRECT_ROLES }

            ContextCandidateOperation.RETRACT -> roles == setOf(ContextEvidenceRole.RETRACTS)
        }
        if (!rolesValid) json.fail("operation evidence 역할이 올바르지 않습니다")
        val maxEvidence = evidence.maxOf { it.sequence }
        val expectedLast = if (operation ==
            ContextCandidateOperation.CREATE
        ) {
            maxEvidence
        } else {
            maxOf(from!!.lastEvidenceSequence, maxEvidence)
        }
        if (to.lastEvidenceSequence != expectedLast) json.fail("revision lastEvidenceSequence가 일치하지 않습니다")
        if (operation == ContextCandidateOperation.CREATE) {
            val firstSupports = evidence.filter { it.role == ContextEvidenceRole.SUPPORTS }.minOf { it.sequence }
            if (to.createdSequence != firstSupports) json.fail("revision createdSequence가 일치하지 않습니다")
        }
    }

    private fun validateLink(link: JsonNode, revision: OutboxRevision, idField: String, sources: Set<String>) {
        json.tsid(link, idField)
        if (json.tsid(link, "candidateId") != revision.candidateId ||
            json.long(link, "candidateRevision") != revision.revision ||
            json.long(link, "sequence") !in 1..revision.lastEvidenceSequence ||
            json.text(link, "source") !in sources || json.int(link, "line") < 1 ||
            json.int(link, "startOffset") < 0 || json.int(link, "endOffset") <= json.int(link, "startOffset") ||
            !StrictOutboxJsonReader.SHA256_PATTERN.matches(json.text(link, "renderedTextHash"))
        ) {
            json.fail("provenance link 값이 올바르지 않습니다")
        }
        json.tsid(link, "segmentId")
    }

    private companion object {
        val REVISION_FIELDS = setOf(
            "candidateId", "revision", "kind", "status", "closeReason", "content", "origin", "actorType",
            "actorId", "sourceRunKey", "workspaceId", "projectId", "noteId", "createdSequence",
            "lastEvidenceSequence", "aiSemanticRevisionCount", "revisionSource", "resolvesCandidateId",
            "createdAt",
        )
        val EVIDENCE_FIELDS = setOf(
            "evidenceLinkId", "candidateId", "candidateRevision", "segmentId", "sequence", "role", "source",
            "line", "startOffset", "endOffset", "renderedTextHash",
        )
        val ANCHOR_FIELDS = setOf(
            "contextAnchorLinkId", "candidateId", "candidateRevision", "segmentId", "sequence", "source", "line",
            "startOffset", "endOffset", "renderedTextHash",
        )
        val CREATE_ROLES = setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.REFERENCES)
        val AMEND_ROLES = setOf(
            ContextEvidenceRole.SUPPORTS,
            ContextEvidenceRole.CONDITIONS,
            ContextEvidenceRole.REFERENCES,
        )
        val CORRECT_ROLES = setOf(
            ContextEvidenceRole.SUPPORTS,
            ContextEvidenceRole.REFUTES,
            ContextEvidenceRole.REFERENCES,
        )
    }
}
