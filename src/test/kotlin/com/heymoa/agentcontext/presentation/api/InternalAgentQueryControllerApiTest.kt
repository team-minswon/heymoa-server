package com.heymoa.agentcontext.presentation.api

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import io.restassured.filter.Filter
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate

class InternalAgentQueryControllerApiTest(
    private val rawProposals: ProposalQueryDao,
    private val rawRepository: ProposalRepository,
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val turns: AgentChatTurnRepository,
    private val projects: ProjectRepository,
) : AbstractApiTest() {
    @Test
    fun `알려진 원본 명제의 판과 인용을 HTTP로 읽는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val item = fixtures.proposals(t.f.noteId, ProposalKind.DECISION to "원본 결정").single()
        val path = "/internal/v2/notes/${t.f.noteId}/query/proposals/${item.proposalId}"
        val request = tasks(t).queryParam("revision", 1).queryParam("evidenceLimit", 1)
        val first = request.get(path).then().statusCode(200)
            .body("data.proposal.proposalId", equalTo(item.proposalId))
            .body("data.proposal.revision", equalTo(1))
            .body("data.citations.size()", equalTo(1)).body("data.hasMoreEvidence", equalTo(false))
            .extract().path<Any>("data")
        assertThat(request.get(path).then().statusCode(200).extract().path<Any>("data")).isEqualTo(first)
    }

    @Test
    fun `알려진 승인 지식의 출처와 근거를 HTTP로 읽는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val item = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "승인 결정").single()
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge/${item.itemId}"
        val request = tasks(t).queryParam("revision", 1)
        val first = request.get(path).then().statusCode(200)
            .body("data.item.reference.type", equalTo("APPROVED"))
            .body("data.item.reference.itemId", equalTo(item.itemId))
            .body("data.origins.items[0].noteId", equalTo(t.f.noteId))
            .extract().path<Any>("data")
        assertThat(request.get(path).then().statusCode(200).extract().path<Any>("data")).isEqualTo(first)
    }

    @Test
    fun `기존 v1 그래프와 v2 그래프의 응답 계약과 경로를 분리한다`() {
        val t = fixtures.liveTurn()
        val approval = fixtures.meetingApproval(t.f)
        val nodes = fixtures.approvedNodes(
            t.f,
            ProposalKind.DECISION to "출발",
            ProposalKind.DECISION to "대상",
            approval = approval,
        )
        val relation = fixtures.knowledgeRelation(
            t.f.projectId,
            requireNotNull(approval.id),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes[0].itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes[1].itemId),
        )
        val old = given().header("X-Internal-Token", "test-internal-token")
            .queryParam("requestedBy", t.userId).queryParam("workspaceId", t.workspaceId)
            .queryParam("itemId", nodes[0].itemId).queryParam("hops", 1).queryParam("limit", 1)
            .get("/internal/v1/projects/${t.f.projectId}/knowledge/relations").then().statusCode(200)
            .body("data.relations.id", contains(relation.id)).extract().path<Map<String, Any?>>("data")
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge-relations"
        val current = tasks(t).queryParam("itemIds", nodes[0].itemId).queryParam("limit", 1)
            .get(path).then().statusCode(200).body("data.relations.id", contains(relation.id))
            .extract().path<Map<String, Any?>>("data")
        assertThat(old).containsKeys("truncated", "truncatedAtHop")
            .doesNotContainKeys("continuations", "stopReason")
        assertThat(current).containsKeys("continuations", "stopReason", "reachedDepth")
            .doesNotContainKey("truncatedAtHop")
        tasks(t).queryParam("itemIds", nodes[0].itemId)
            .get(path.replace("/internal/v2/", "/internal/v1/")).then().statusCode(404)
        given().queryParam("requestedBy", t.userId).queryParam("turnId", t.turnId)
            .queryParam("itemIds", nodes[0].itemId).get(path).then().statusCode(401)
    }

    @Test
    fun `다른 항목의 관계와 근거 위치는 거절하고 자기 관계 위치는 이어 읽는다`() {
        val t = fixtures.liveTurn()
        val approval = fixtures.meetingApproval(t.f)
        val nodes = fixtures.approvedNodes(
            t.f,
            ProposalKind.DECISION to "A",
            ProposalKind.DECISION to "B",
            ProposalKind.DECISION to "C",
            approval = approval,
        ).map { KnowledgeEndpoint(KnowledgeEndpointKind.NODE, it.itemId) }
        val own = fixtures.knowledgeRelation(t.f.projectId, requireNotNull(approval.id), nodes[0], nodes[1])
        val foreign = fixtures.knowledgeRelation(t.f.projectId, approval.id, nodes[1], nodes[2])
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge/${nodes[0].id}"
        val version = tasks(t).queryParam("relationLimit", 1).get(path).then().statusCode(200)
            .body("data.relations.items[0].id", equalTo(own.id)).extract().path<Number>("data.approvalVersion").toLong()
        tasks(t).queryParam("afterRelationId", own.id).get(path).then().statusCode(400)
        tasks(t).queryParam("approvalVersion", version).queryParam("afterRelationId", own.id)
            .get(path).then().statusCode(200)
            .body("data.relations.items", empty<Any>())
        tasks(
            t,
        ).queryParam(
            "approvalVersion",
            version,
        ).queryParam("afterRelationId", foreign.id).get(path).then().statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
        val unrelated = fixtures.proposals(t.f.noteId, ProposalKind.DECISION to "별개 원본").single()
        val foreignEvidence = rawProposals.findCitations(listOf(unrelated.proposalId)).single().segmentId
        tasks(
            t,
        ).queryParam(
            "approvalVersion",
            version,
        ).queryParam("afterEvidenceId", foreignEvidence).get(path).then().statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `승인 지식 목록의 다음 페이지는 승인 판을 요구하고 변경된 판을 섞지 않는다`() {
        val t = fixtures.liveTurn()
        val nodes = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "첫 결정", ProposalKind.DECISION to "다음 결정")
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge"
        val first = tasks(t).queryParam("limit", 1).get(path).then().statusCode(200).extract()
        val after = first.path<String>("data.nextItemId")
        val version = first.path<Number>("data.approvalVersion").toLong()
        tasks(t).queryParam("afterItemId", after).get(path).then().statusCode(400)
        tasks(t).queryParam("afterItemId", after).queryParam("approvalVersion", version)
            .get(path).then().statusCode(200)
            .body("data.items.reference.itemId", contains(nodes.map { it.itemId }.sorted().last()))
        projects.save(requireNotNull(projects.findById(t.f.projectId)).apply { advanceApproval() })
        tasks(t).queryParam("afterItemId", after).queryParam("approvalVersion", version)
            .get(path).then().statusCode(409).body("error.code", equalTo("PROJECT_KNOWLEDGE_CONFLICT"))
    }

    @Test
    fun `중복 턴으로 노트 카드 밖 회의와 워크스페이스 할 일 범위를 넓힐 수 없다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        fixtures.endedNote(t.f.project, t.userId, "카드 밖 비공개 회의")
        val otherProject = requireNotNull(fixtures.project(t.f.workspace).id)
        fixtures.task(otherProject, "카드 밖 할 일")
        val meetings = "/internal/v2/projects/${t.f.projectId}/query/meetings"
        tasks(t).get(meetings).then().statusCode(200).body("data.meetings", empty<Any>())
        tasks(t).get(taskPath(t)).then().statusCode(200).body("data.tasks", empty<Any>())
        listOf(meetings, taskPath(t)).forEach { path ->
            tasks(t).queryParam("turnId", t.turnId).get(path).then().statusCode(404)
                .body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
        }
    }

    @Test
    fun `회의 연결의 callback 위치로 HTTP 페이지를 재시도한다`() {
        val t = fixtures.liveTurn()
        val earlier = fixtures.endedNote(t.f.project, t.userId)
        val later = fixtures.endedNote(t.f.project, t.userId)
        val earlierId = requireNotNull(earlier.id)
        val laterId = requireNotNull(later.id)
        val target = fixtures.proposals(earlierId, ProposalKind.DECISION to "이전 결정").single()
        val source = fixtures.proposals(laterId, ProposalKind.DECISION to "변경 결정").single()
        val link = """{"source":{"proposalId":"${source.proposalId}","revision":1},
            "target":{"noteId":"$earlierId","proposalId":"${target.proposalId}","revision":1},
            "kind":"SUPERSEDES","evidenceSequences":[1],"reason":"변경"}"""
        val callback = fixtures.meetingAnalysis(
            later,
            t.userId,
            schemaVersion = 2,
            relationsResult = """{"projectRelations":[],"taskChanges":[],"meetingLinks":[$link,$link]}""",
        )
        val path = "/internal/v2/projects/${t.f.projectId}/query/meetings/$laterId/links"
        tasks(t).queryParam("limit", 1).get(path).then().statusCode(200)
            .body("data.requestId", equalTo(callback.id)).body("data.nextLinkIndex", equalTo(1))
            .body("data.stopReason", equalTo("LIMIT"))
        val request = tasks(t).queryParam("limit", 1).queryParam("requestId", callback.id)
            .queryParam("afterLinkIndex", 1)
        val next = request.get(path).then().statusCode(200)
            .body("data.meetingLinks[0].link.target.noteId", equalTo(earlierId))
            .body("data.stopReason", equalTo("EXHAUSTED")).body("data.hasMore", equalTo(false))
            .extract().path<Any>("data")
        assertThat(request.get(path).then().statusCode(200).extract().path<Any>("data")).isEqualTo(next)
    }

    @Test
    fun `끝난 회의 목록은 노트 카드의 범위를 먼저 적용한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        fixtures.endedNote(t.f.project, t.userId)
        val path = "/internal/v2/projects/${t.f.projectId}/query/meetings"
        tasks(t).queryParam("limit", 1).get(path).then().statusCode(200)
            .body("data.meetings", empty<Any>()).body("data.hasMore", equalTo(false))
    }

    @Test
    fun `회의 연결 조회도 카드 밖 출발 회의를 찾았다고 노출하지 않는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.endedNote(t.f.project, t.userId).id)
        val path = "/internal/v2/projects/${t.f.projectId}/query/meetings/$other/links"
        tasks(t).get(path).then().statusCode(404).body("error.code", equalTo("NOT_FOUND"))
    }

    @Test
    fun `카드 범위와 조건을 DB에서 적용한 뒤 기한 커서로 이어 읽는다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.project(t.f.workspace).id)
        fixtures.task(other, "페이지를 차지하면 안 되는 할 일", due = LocalDate.of(2020, 1, 1))
        val first = requireNotNull(fixtures.task(t.f.projectId, "첫째", due = LocalDate.of(2026, 1, 1)).id)
        val second = requireNotNull(fixtures.task(t.f.projectId, "둘째", due = LocalDate.of(2026, 1, 1)).id)
        val third = requireNotNull(fixtures.task(t.f.projectId, "기한 없음").id)

        tasks(t).queryParam("limit", 1).get(taskPath(t)).then().statusCode(200)
            .body("data.tasks.taskId", contains(first))
            .body("data.totalCount", equalTo(3))
            .body("data.hasMore", equalTo(true))
        val request = tasks(t).queryParam("limit", 2).queryParam("afterTaskId", first)
            .queryParam("afterDue", "2026-01-01")
        val page = request.get(taskPath(t)).then().statusCode(200)
            .body("data.tasks.taskId", contains(second, third)).body("data.hasMore", equalTo(false))
            .extract().path<Any>("data")
        assertThat(request.get(taskPath(t)).then().statusCode(200).extract().path<Any>("data")).isEqualTo(page)
    }

    @Test
    fun `후보 앞부분이 탈락해도 AI 순위를 유지하며 뒤에서 채우고 같은 위치를 재조회한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val foreign = requireNotNull(fixtures.task(requireNotNull(fixtures.project(t.f.workspace).id), "범위 밖").id)
        val done = requireNotNull(fixtures.task(t.f.projectId, "완료", taskStatus = KnowledgeTaskStatus.COMPLETED).id)
        val earlierDue = requireNotNull(fixtures.task(t.f.projectId, "기한은 먼저", due = LocalDate.of(2020, 1, 1)).id)
        val higherRank = requireNotNull(fixtures.task(t.f.projectId, "관련성은 먼저").id)
        val last = requireNotNull(fixtures.task(t.f.projectId, "마지막").id)
        val request = tasks(t).queryParam("candidateIds", listOf(foreign, done, higherRank, earlierDue, last))
            .queryParam("status", "OPEN").queryParam("limit", 1)
        val path = "/internal/v2/workspaces/${t.workspaceId}/query/task-candidates"
        request.get(path).then().statusCode(200)
            .body("data.tasks.taskId", contains(higherRank)).body("data.nextCandidateIndex", equalTo(3))
            .body("data.batchExhausted", equalTo(false))
        request.queryParam("afterCandidateIndex", 3)
        val next = request.get(path).then().statusCode(200)
            .body("data.tasks.taskId", contains(earlierDue)).body("data.nextCandidateIndex", equalTo(4))
            .extract().path<Any>("data")
        assertThat(request.get(path).then().statusCode(200).extract().path<Any>("data")).isEqualTo(next)
        tasks(t).queryParam("candidateIds", listOf(foreign, done)).queryParam("status", "OPEN").get(path)
            .then().statusCode(200).body("data.tasks", empty<Any>()).body("data.batchExhausted", equalTo(true))
    }

    @Test
    fun `새 페이지 조회도 기존 화자 지정으로 풀린 내 담당을 사용한다`() {
        val t = fixtures.liveTurn()
        val mine =
            requireNotNull(fixtures.task(t.f.projectId, "라벨 담당", assignee = fixtures.speakerLabelResolvedTo(t.f)).id)
        fixtures.task(t.f.projectId, "담당 없음")
        fixtures.task(t.f.projectId, "계정 담당", assignee = Assignee.user(t.userId))
        tasks(t).queryParam("assignee", "me").get(taskPath(t)).then().statusCode(200)
            .body("data.tasks.size()", equalTo(2))
            .body("data.tasks.find { it.taskId == '$mine' }.assignee.id", equalTo(t.userId))
    }

    @Test
    fun `처음의 끝 순번을 유지하고 새 발화를 제외하며 같은 전사 페이지를 재조회한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val session = requireNotNull(fixtures.session(t.f.noteId).id)
        fun append(seq: Long) =
            segments.save(TranscriptSegment.create(session, t.f.noteId, seq, "원문 $seq", seq, seq + 1))
        append(1)
        append(3)
        append(8)
        val path = "/internal/v2/notes/${t.f.noteId}/query/transcript"
        tasks(t).queryParam("limit", 1).get(path).then().statusCode(200)
            .body("data.throughSequence", equalTo(8)).body("data.segments.sequence", contains(1))
            .body("data.nextAfterSequence", equalTo(1))
        append(9)
        val request = tasks(t).queryParam("limit", 2).queryParam("afterSequence", 1).queryParam("throughSequence", 8)
        val page = request.get(path).then().statusCode(200)
            .body("data.segments.sequence", contains(3, 8)).body("data.hasMore", equalTo(false))
            .extract().path<Any>("data")
        assertThat(request.get(path).then().statusCode(200).extract().path<Any>("data")).isEqualTo(page)
    }

    @Test
    fun `노트 카드로 같은 프로젝트의 다른 노트 전사를 읽을 수 없고 종료된 턴도 거절한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.note(t.f.project).id)
        tasks(t).get("/internal/v2/notes/$other/query/transcript").then().statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))
        turns.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())
        tasks(t).get(taskPath(t)).then().statusCode(404).body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
    }

    @Test
    fun `담당 조건은 중간 결정에 적용하지 않고 두 홉 뒤 내 할 일에서 멈춘다`() {
        val t = fixtures.liveTurn()
        val approval = fixtures.meetingApproval(t.f)
        val nodes = fixtures.approvedNodes(
            t.f,
            ProposalKind.DECISION to "시작",
            ProposalKind.QUESTION to "중간 질문",
            approval = approval,
        )
        val mine = requireNotNull(fixtures.task(t.f.projectId, "내 할 일", assignee = Assignee.user(t.userId)).id)
        val start = KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes[0].itemId)
        val middle = KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes[1].itemId)
        val end = KnowledgeEndpoint(KnowledgeEndpointKind.TASK, mine)
        fixtures.knowledgeRelation(t.f.projectId, requireNotNull(approval.id), start, middle)
        fixtures.knowledgeRelation(t.f.projectId, approval.id, middle, end)
        fixtures.knowledgeRelation(t.f.projectId, approval.id, middle, start)
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge-relations"
        tasks(t).queryParam("itemIds", nodes[0].itemId).queryParam("direction", "OUTGOING").queryParam("hops", 3)
            .queryParam("targetAssignee", "me").queryParam("targetStatus", "OPEN").get(path).then().statusCode(200)
            .body("data.stopReason", equalTo("TARGET_FOUND"))
            .body("data.reachedDepth", equalTo(2)).body("data.matchedItemIds", contains(mine))
            .body("data.items.size()", equalTo(3))
            .body("data.relations.findAll { it.hop == 1 }.size()", equalTo(1))
    }

    @Test
    fun `고차수 직접 관계는 같은 관계 ID 위치로 이어 읽고 재시도해도 소비되지 않는다`() {
        val t = fixtures.liveTurn()
        val approval = fixtures.meetingApproval(t.f)
        val nodes = fixtures.approvedNodes(
            t.f,
            *(
                (0..1100).map {
                    ProposalKind.DECISION to "결정 $it"
                }.toTypedArray()
                ),
            approval = approval,
        )
        val root = KnowledgeEndpoint(KnowledgeEndpointKind.NODE, nodes.first().itemId)
        val expected = nodes.drop(1).map {
            requireNotNull(
                fixtures.knowledgeRelation(
                    t.f.projectId,
                    requireNotNull(approval.id),
                    root,
                    KnowledgeEndpoint(KnowledgeEndpointKind.NODE, it.itemId),
                ).id,
            )
        }
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge-relations"
        val selected = mutableListOf<String>()
        var after: String? = null
        do {
            val request = tasks(t).queryParam("itemIds", nodes.first().itemId).queryParam("direction", "OUTGOING")
                .queryParam("limit", 100).queryParam("hops", 1)
            after?.let { request.queryParam("afterRelationId", it) }
            val response = request.get(path).then().statusCode(200).extract()
            val page = response.path<Any>("data")
            assertThat(request.get(path).then().statusCode(200).extract().path<Any>("data")).isEqualTo(page)
            val ids = response.path<List<String>>("data.relations.id")
            assertThat(ids).hasSizeLessThanOrEqualTo(100)
            selected += ids
            after = response.path<List<String>>("data.continuations.afterRelationId").firstOrNull()
            assertThat(response.path<Boolean>("data.truncated")).isEqualTo(after != null)
        } while (after != null)
        assertThat(selected).containsExactlyElementsOf(expected)
    }

    @Test
    fun `노트 카드 밖 승인 명제는 관계 끝점과 직접 목표에서 모두 제외한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val approval = fixtures.meetingApproval(t.f)
        val root = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "카드 안 원문", approval = approval).single()
        val otherNote = fixtures.note(t.f.project)
        val outside = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "카드 밖 원문", note = otherNote).single()
        fixtures.knowledgeRelation(
            t.f.projectId,
            requireNotNull(approval.id),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, root.itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, outside.itemId),
        )
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge-relations"
        tasks(t).queryParam("itemIds", root.itemId).get(path).then().statusCode(200)
            .body("data.relations", empty<Any>()).body("data.items.reference.itemId", contains(root.itemId))
        tasks(t).queryParam("itemIds", root.itemId).queryParam("targetItemIds", outside.itemId).get(path).then()
            .statusCode(404).body("error.code", equalTo("NOT_FOUND"))
    }

    @Test
    fun `일치 항목 전체를 요청하면 첫 일치 뒤의 홉도 탐색한다`() {
        val t = fixtures.liveTurn()
        val approval = fixtures.meetingApproval(t.f)
        val root = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "시작", approval = approval).single()
        val first = requireNotNull(fixtures.task(t.f.projectId, "첫 내 할 일", assignee = Assignee.user(t.userId)).id)
        val second = requireNotNull(fixtures.task(t.f.projectId, "다음 내 할 일", assignee = Assignee.user(t.userId)).id)
        fixtures.knowledgeRelation(
            t.f.projectId,
            requireNotNull(approval.id),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, root.itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.TASK, first),
        )
        fixtures.knowledgeRelation(
            t.f.projectId,
            approval.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.TASK, first),
            KnowledgeEndpoint(KnowledgeEndpointKind.TASK, second),
        )
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge-relations"
        tasks(t).queryParam("itemIds", root.itemId).queryParam("direction", "OUTGOING").queryParam("hops", 3)
            .queryParam("targetAssignee", "me").queryParam("stopOnTarget", false).get(path).then().statusCode(200)
            .body("data.matchedItemIds", org.hamcrest.Matchers.containsInAnyOrder(first, second))
            .body("data.stopReason", equalTo("EXHAUSTED"))
        fixtures.knowledgeRelation(
            t.f.projectId,
            approval.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, root.itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.TASK, second),
        )
        tasks(t).queryParam("itemIds", root.itemId).queryParam("direction", "OUTGOING").queryParam("hops", 1)
            .queryParam("targetAssignee", "me").queryParam("stopOnTarget", false).queryParam("limit", 1)
            .get(path).then().statusCode(200).body("data.matchedItemIds", contains(first))
    }

    @Test
    fun `명제 후보는 지정한 판과 현재 조건을 지키고 탈락 뒤에도 AI 순위를 보존한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val items = fixtures.proposals(t.f.noteId, ProposalKind.DECISION to "결정", ProposalKind.QUESTION to "질문")
        val original = rawProposals.findAllByProposalId(t.f.noteId, items[0].proposalId).single()
        rawRepository.saveProposal(original.revise(original.originChangeId, "수정 결정", "{}"))
        val foreignNote = requireNotNull(fixtures.note(t.f.project).id)
        val foreign = fixtures.proposals(foreignNote, ProposalKind.DECISION to "다른 노트").single()
        val ids = listOf(foreign.proposalId, items[0].proposalId, items[1].proposalId, items[0].proposalId)
        val revisions = listOf(1, 1, 1, 2)
        val path = "/internal/v2/notes/${t.f.noteId}/query/proposal-candidates"
        tasks(t).queryParam("candidateIds", ids).queryParam("candidateRevisions", revisions).queryParam("limit", 1)
            .get(path).then().statusCode(200).body("data.proposals[0].proposalId", equalTo(items[1].proposalId))
            .body("data.nextCandidateIndex", equalTo(3))
        tasks(t).queryParam("candidateIds", ids).queryParam("candidateRevisions", revisions).queryParam("limit", 1)
            .queryParam("afterCandidateIndex", 3).get(path).then().statusCode(200)
            .body("data.proposals[0].content", equalTo("수정 결정"))
            .body("data.proposals[0].revision", equalTo(2)).body("data.batchExhausted", equalTo(true))
        tasks(t).queryParam("candidateIds", listOf(items[0].proposalId)).queryParam("candidateRevisions", 1)
            .queryParam("currentOnly", false).get(path).then().statusCode(200)
            .body("data.proposals[0].content", equalTo("결정")).body("data.proposals[0].revision", equalTo(1))
    }

    @Test
    fun `승인 후보는 카드 밖과 다른 판을 제외한 뒤 명제와 할 일을 한 순위로 합친다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val nodes = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "결정", ProposalKind.QUESTION to "질문")
        val taskId = requireNotNull(fixtures.task(t.f.projectId, "할 일").id)
        val other = fixtures.note(t.f.project)
        val hidden = fixtures.approvedNodes(t.f, ProposalKind.DECISION to "카드 밖", note = other).single()
        val ids = listOf(hidden.itemId, taskId, nodes[1].itemId, nodes[0].itemId, taskId)
        val revisions = listOf(1, 99, 1, 1, 1)
        val path = "/internal/v2/projects/${t.f.projectId}/query/knowledge-candidates"
        tasks(t).queryParam("candidateIds", ids).queryParam("candidateRevisions", revisions).queryParam("limit", 1)
            .get(path).then().statusCode(200).body("data.items[0].reference.itemId", equalTo(nodes[1].itemId))
            .body("data.nextCandidateIndex", equalTo(3))
        tasks(
            t,
        ).queryParam("candidateIds", ids).queryParam("candidateRevisions", revisions).queryParam("status", "OPEN")
            .get(path).then().statusCode(200).body("data.items.reference.itemId", contains(taskId))
            .body("data.batchExhausted", equalTo(true))
        tasks(t).queryParam("limit", 1).get("/internal/v2/projects/${t.f.projectId}/query/knowledge").then()
            .statusCode(200).body("data.items.size()", equalTo(1)).body("data.hasMore", equalTo(true))
    }

    @Test
    fun `최대 후보 묶음도 CSV 쿼리로 보내고 마지막 유효 후보를 읽는다`() {
        val t = fixtures.liveTurn()
        val taskId = requireNotNull(fixtures.task(t.f.projectId, "마지막 후보").id)
        val ids = (1..299).map { TSID.Factory.getTsid().toString() } + taskId
        tasks(t).queryParam("candidateIds", ids.joinToString(","))
            .queryParam("candidateRevisions", List(300) { "1" }.joinToString(","))
            .get("/internal/v2/projects/${t.f.projectId}/query/knowledge-candidates").then().statusCode(200)
            .body("data.items.reference.itemId", contains(taskId))
            .body("data.examinedThroughCandidateIndex", equalTo(300))
            .body("data.batchExhausted", equalTo(true))
    }

    private fun tasks(t: LiveTurn) = given().filter(export()).header("X-Internal-Token", "test-internal-token")
        .queryParam("requestedBy", t.userId).queryParam("turnId", t.turnId)

    private fun export(): Filter = Filter { request, response, context ->
        val actual = context.next(request, response)
        System.getenv("APP1159_QUERY_EXPORT_DIR")?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            val uri = URI(request.uri)
            val name = "${uri.path.substringAfterLast('/')}-${System.nanoTime()}"
            val metadata = mapOf(
                "method" to request.method,
                "path" to uri.path,
                "query" to request.queryParams,
                "rawQuery" to uri.rawQuery,
                "status" to actual.statusCode,
            )
            Files.writeString(
                root.resolve("$name.request.json"),
                jacksonObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(metadata),
            )
            Files.write(root.resolve("$name.response.json"), actual.asByteArray())
        }
        actual
    }

    private fun taskPath(t: LiveTurn) = "/internal/v2/workspaces/${t.workspaceId}/query/tasks"
}
