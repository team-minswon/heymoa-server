package com.heymoa.project.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.project.application.dto.ProjectComparisonSourceScope
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.domain.KnowledgeReference
import org.springframework.stereotype.Component

@Component
class ProjectComparisonRequestReader(private val mapper: ObjectMapper) {
    private val reader = mapper.readerFor(ProjectComparisonAnalysisApiRequest::class.java)

    fun read(body: String): ProjectComparisonSourceScope = try {
        val input = reader.readValue<ProjectComparisonAnalysisApiRequest>(body).inputs
        val meeting = mapper.treeToValue(input.meeting, Meeting::class.java)
        ProjectComparisonSourceScope(
            meeting.reviewSnapshot.items.filter { it.included }.map {
                KnowledgeReference(it.reference.itemId, it.reference.revision)
            }.toSet(),
            input.project.items.filter { it.current }.associate { it.reference.toReference() to it.evidence.toSet() },
            meeting.utterances.map { it.id }.toSet(),
        )
    } catch (error: JsonProcessingException) {
        throw ProjectKnowledgeUnavailableException()
    }

    fun sameInputs(storedBody: String, currentBody: String): Boolean = try {
        val stored = reader.readValue<ProjectComparisonAnalysisApiRequest>(storedBody)
        val current = reader.readValue<ProjectComparisonAnalysisApiRequest>(currentBody)
        stored.inputs == current.inputs
    } catch (_: JsonProcessingException) {
        throw ProjectKnowledgeUnavailableException()
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Meeting(val utterances: List<Utterance>, val reviewSnapshot: Review)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Utterance(val id: String)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Review(val items: List<Item>)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Item(val reference: Reference, val included: Boolean)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Reference(val itemId: String, val revision: Long)
}
