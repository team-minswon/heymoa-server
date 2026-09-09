package com.heymoa.project.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.KnowledgeReferenceType
import com.heymoa.project.application.dto.ProjectApprovalAddition
import com.heymoa.project.application.dto.ProjectApprovalEffects
import com.heymoa.project.application.dto.ProjectApprovalSupport
import com.heymoa.project.application.dto.ProjectApprovalTextChange
import com.heymoa.project.application.dto.ProjectApprovalUpdate
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component

@Component
class ProjectApprovalEffectsReader(mapper: ObjectMapper, private val completion: ProjectComparisonApprovalReader) {
    private val reader = mapper.readerFor(Envelope::class.java)
        .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .with(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)

    fun read(body: String): ProjectApprovalEffects {
        completion.read(body) ?: throw ProjectKnowledgeConflictException()
        return try {
            val result = reader.readValue<Envelope>(body).result
            ProjectApprovalEffects(result.updates.map { it.toEffect() }, result.additions.map { it.toEffect() })
        } catch (_: JsonProcessingException) {
            throw ProjectKnowledgeUnavailableException()
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Envelope(val result: Effects)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Effects(val updates: List<Update>, val additions: List<Addition>)

    private data class Reference(val type: KnowledgeReferenceType, val itemId: String, val revision: Long) {
        fun toReference(expected: KnowledgeReferenceType): KnowledgeReference {
            if (type != expected || !TSID.isValid(itemId) || revision <= 0) throw ProjectKnowledgeUnavailableException()
            return KnowledgeReference(itemId, revision)
        }
    }

    private data class Support(val item: Reference, val citations: List<String>) {
        fun toSupport(): ProjectApprovalSupport {
            if (citations.isEmpty() || citations.distinct().size != citations.size ||
                citations.any { !TSID.isValid(it) }
            ) {
                throw ProjectKnowledgeUnavailableException()
            }
            return ProjectApprovalSupport(item.toReference(KnowledgeReferenceType.REVIEW), citations)
        }
    }

    private data class Update(
        val target: Reference,
        val support: List<Support>,
        val content: JsonNode? = null,
        val current: JsonNode? = null,
        val taskStatus: JsonNode? = null,
        val assigneeText: JsonNode? = null,
        val dueText: JsonNode? = null,
    ) {
        fun toEffect(): ProjectApprovalUpdate {
            if (support.isEmpty() ||
                (current != null && !current.isBoolean)
            ) {
                throw ProjectKnowledgeUnavailableException()
            }
            val status = taskStatus?.text()?.let { value ->
                KnowledgeTaskStatus.entries.singleOrNull { it.name == value }
                    ?: throw ProjectKnowledgeUnavailableException()
            }
            return ProjectApprovalUpdate(
                target.toReference(KnowledgeReferenceType.APPROVED),
                support.map { it.toSupport() },
                content?.text(),
                current?.booleanValue(),
                status,
                assigneeText?.change(),
                dueText?.change(),
            )
        }
    }

    private data class Addition(
        val source: Support,
        val assigneeText: JsonNode? = null,
        val dueText: JsonNode? = null,
    ) {
        fun toEffect() =
            ProjectApprovalAddition(source.toSupport(), assigneeText?.change()?.value, dueText?.change()?.value)
    }

    private companion object {
        fun JsonNode.text(): String {
            if (!isTextual || textValue().isBlank()) throw ProjectKnowledgeUnavailableException()
            return textValue()
        }

        fun JsonNode.change() = ProjectApprovalTextChange(if (isNull) null else text())
    }
}
