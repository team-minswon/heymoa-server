package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.project.application.CreateProjectDecisionService
import com.heymoa.project.application.EndProjectDecisionService
import com.heymoa.project.application.GetProjectDecisionRevisionsService
import com.heymoa.project.application.GetProjectDecisionService
import com.heymoa.project.application.ListProjectDecisionsService
import com.heymoa.project.application.SupersedeProjectDecisionService
import com.heymoa.project.application.UpdateProjectDecisionService
import com.heymoa.project.application.dto.CreateProjectDecisionCommand
import com.heymoa.project.application.dto.EndProjectDecisionCommand
import com.heymoa.project.application.dto.ProjectDecisionDetail
import com.heymoa.project.application.dto.ProjectDecisionEnd
import com.heymoa.project.application.dto.ProjectDecisionLink
import com.heymoa.project.application.dto.ProjectDecisionNote
import com.heymoa.project.application.dto.ProjectDecisionPage
import com.heymoa.project.application.dto.ProjectDecisionRef
import com.heymoa.project.application.dto.ProjectDecisionRelation
import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.ProjectDecisionRevisionResult
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.SupersedeProjectDecisionCommand
import com.heymoa.project.application.dto.UpdateProjectDecisionCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsAttribute
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.restdocs.snippet.Attributes.key
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class ProjectDecisionControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var listDecisions: ListProjectDecisionsService

    @Autowired private lateinit var getDecision: GetProjectDecisionService

    @Autowired private lateinit var getRevisions: GetProjectDecisionRevisionsService

    @Autowired private lateinit var createDecision: CreateProjectDecisionService

    @Autowired private lateinit var updateDecision: UpdateProjectDecisionService

    @Autowired private lateinit var endDecision: EndProjectDecisionService

    @Autowired private lateinit var supersedeDecision: SupersedeProjectDecisionService

    private val workspace = DocsFixtures.WORKSPACE_ID
    private val project = DocsFixtures.PROJECT_ID
    private val member = DocsFixtures.MEMBER_ID
    private val id = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    private val nextId = DocsFixtures.MEETING_ITEM_ID
    private val at = Instant.parse(DocsFixtures.OCCURRED_AT.toString())
    private val decisions = "/v1/workspaces/{workspaceId}/projects/{projectId}/decisions"
    private val decision = "$decisions/{decisionId}"
    private val ref = ProjectDecisionRef(member, workspace, project, id, 2)

    @Test
    @WithMockMember
    fun `결정 목록을 조회한다`() {
        every { listDecisions(member, workspace, project, false, id, 20) } returns
            ProjectDecisionPage(listOf(ended()), true, id)

        mockMvc.perform(
            get(decisions, workspace, project).param("currentOnly", "false").param("afterId", id).param("limit", "20")
                .accept(MediaType.APPLICATION_JSON),
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.decisions[0].end.supersededBy.decisionId").value(nextId))
            .andDocument(
                LIST,
                "Success",
                query = true,
                response = listOf(
                    fieldWithPath("data.decisions").description("결정 목록. ID 오름차순").docsField(JsonFieldType.ARRAY),
                    fieldWithPath("data.hasMore").description("다음 쪽이 있는가").docsField(JsonFieldType.BOOLEAN),
                    tsidField("data.nextId", "다음 쪽 커서(afterId). 다음 쪽이 없으면 null", id, nullable = true),
                ) + decisionFields("data.decisions[]"),
            )
    }

    @Test
    @WithMockMember
    fun `결정 상세를 조회한다`() {
        every { getDecision(member, workspace, project, id) } returns ProjectDecisionDetail(
            ended(),
            listOf(ProjectDecisionLink(nextId, "연간 결제는 다음 분기에 연다")),
            listOf(
                ProjectDecisionRelation(
                    id,
                    "DEPENDS_ON",
                    "의존",
                    "결제 방식이 정해져야 한다",
                    false,
                    true,
                    nextId,
                    ProposalKind.ISSUE,
                    "환불 기준이 없다",
                ),
            ),
            listOf(ProjectKnowledgeEvidence(id, DocsFixtures.NOTE_ID, id, "월 결제만 먼저 열죠", null, 61000)),
        )

        mockMvc.perform(get(decision, workspace, project, id).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andDocument(DETAIL, "Success", response = detailFields())
    }

    @Test
    @WithMockMember
    fun `결정 이력을 조회한다`() {
        every { getRevisions(member, workspace, project, id) } returns
            listOf(ProjectDecisionRevisionResult(2, CONTENT, member, at))

        mockMvc.perform(get("$decision/revisions", workspace, project, id).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andDocument(
                REVISIONS,
                "Success",
                response = listOf(
                    fieldWithPath("data.revisions").description("이력. 판 오름차순").docsField(JsonFieldType.ARRAY),
                    number("data.revisions[].revision", "판", 2),
                    text("data.revisions[].content", "그 판의 내용", CONTENT),
                    tsidField("data.revisions[].changedBy", "바꾼 사용자. 회의 승인 원문이면 null", member, nullable = true),
                    instantField("data.revisions[].changedAt", "바꾼 시각. 회의 승인 원문이면 승인 시각"),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `결정을 만들고 고치고 끝내고 대체한다`() {
        every { createDecision(CreateProjectDecisionCommand(member, workspace, project, CONTENT)) } returns open()
        every { updateDecision(UpdateProjectDecisionCommand(ref, CONTENT)) } returns open()
        every { endDecision(EndProjectDecisionCommand(ref, REASON)) } returns ended()
        every { supersedeDecision(SupersedeProjectDecisionCommand(ref, CONTENT)) } returns open()

        send(CREATE).andExpect(status().isCreated)
            .andDocument(CREATE, "Success", response = decisionFields("data", open = true))
        send(UPDATE).andExpect(status().isOk)
            .andDocument(UPDATE, "Success", response = decisionFields("data", open = true))
        send(END).andExpect(status().isOk).andDocument(END, "Success", response = decisionFields("data"))
        send(SUPERSEDE).andExpect(status().isCreated)
            .andDocument(SUPERSEDE, "Success", response = decisionFields("data", open = true))
    }

    @Test
    @WithMockMember
    fun `없는 결정은 404 이고 판이 낡았거나 이미 끝난 결정은 409 다`() {
        every { getDecision(any(), any(), any(), any()) } throws ProjectKnowledgeItemNotFoundException()
        every { getRevisions(any(), any(), any(), any()) } throws ProjectKnowledgeItemNotFoundException()
        mockMvc.perform(get(decision, workspace, project, id)).andError(DETAIL, 404, "NOT_FOUND")
        mockMvc.perform(get("$decision/revisions", workspace, project, id)).andError(REVISIONS, 404, "NOT_FOUND")

        listOf(
            ProjectKnowledgeItemNotFoundException() to (404 to "NOT_FOUND"),
            ProjectKnowledgeConflictException() to (409 to "PROJECT_KNOWLEDGE_CONFLICT"),
        ).forEach { (thrown, expected) ->
            every { updateDecision(any()) } throws thrown
            every { endDecision(any()) } throws thrown
            every { supersedeDecision(any()) } throws thrown
            listOf(UPDATE, END, SUPERSEDE).forEach { send(it).andError(it, expected.first, expected.second) }
        }
    }

    @Test
    @WithMockMember
    fun `본문이 비었거나 판이 없거나 쪽 크기가 틀리면 잘못된 요청을 응답한다`() {
        send(CREATE, """{"content":" "}""").andError(CREATE, 400, "BAD_REQUEST")
        send(UPDATE, """{"revision":0,"content":"내용"}""").andError(UPDATE, 400, "BAD_REQUEST")
        send(END, """{"revision":2,"reason":" "}""").andError(END, 400, "BAD_REQUEST")
        send(SUPERSEDE, """{"revision":2,"content":" "}""").andError(SUPERSEDE, 400, "BAD_REQUEST")
        mockMvc.perform(get(decisions, workspace, project).param("limit", "101")).andExpect(status().isBadRequest)
    }

    private fun send(operation: Operation, body: String = requireNotNull(operation.body)): ResultActions {
        val builder: MockHttpServletRequestBuilder = when (operation) {
            CREATE -> post(decisions, workspace, project)
            UPDATE -> put(decision, workspace, project, id)
            else -> post("$decision/${operation.suffix}", workspace, project, id)
        }
        return mockMvc.perform(
            builder.contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(body),
        )
    }

    private fun ResultActions.andError(operation: Operation, status: Int, code: String): ResultActions =
        andExpect(status().`is`(status)).andExpect(jsonPath("$.error.code").value(code))
            .andDocument(operation, code, schema = "AppErrorResponse")

    private fun ResultActions.andDocument(
        operation: Operation,
        case: String,
        query: Boolean = false,
        schema: String = operation.response,
        response: List<FieldDescriptor>? = null,
    ): ResultActions = andDo(
        document(
            identifier = "${operation.id}_$case",
            resourceDetails = resourceDetails().tag("Projects").summary(operation.summary)
                .description(operation.description)
                .apply { operation.request?.let { requestSchema(Schema(it)) } }
                .responseSchema(Schema(schema)),
            snippets = buildList<Snippet> {
                add(
                    pathParameters(
                        *listOfNotNull(
                            tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", workspace),
                            tsidParameter("projectId", "프로젝트의 13자리 TSID", project),
                            tsidParameter("decisionId", "결정의 13자리 TSID", id)
                                .takeIf { operation != LIST && operation != CREATE },
                        ).toTypedArray(),
                    ),
                )
                if (query) add(queryParameters(*listParameters().toTypedArray()))
                requestDescriptors(operation)?.let { add(requestFields(*it.toTypedArray())) }
                val fields = response?.let { AppResponseDocumentation.successResponseFields(*it.toTypedArray()) }
                    ?: AppResponseDocumentation.errorResponseFields()
                add(responseFields(*fields.toTypedArray()))
            }.toTypedArray(),
        ),
    )

    private fun listParameters() = listOf(
        parameterWithName("currentOnly").description("유효한 결정만 준다. false 면 끝난 결정도 함께 준다. 기본 true")
            .docsParameter(optional = true, example = false),
        parameterWithName("afterId").description("이 결정 다음부터 준다. 앞쪽 응답의 nextId")
            .docsParameter(optional = true, example = id, pattern = DocsFixtures.TSID_PATTERN),
        parameterWithName("limit").description("한 쪽 크기. 기본 50")
            .docsParameter(optional = true, example = 20, minimum = 1, maximum = 100),
    )

    private fun requestDescriptors(operation: Operation): List<FieldDescriptor>? {
        if (operation.request == null) return null
        val revision = fieldWithPath("revision").description("읽은 판")
            .docsField(JsonFieldType.NUMBER, example = 2, minimum = 1)
        val content = fieldWithPath("content").description("결정 내용")
            .docsField(JsonFieldType.STRING, example = CONTENT, minLength = 1)
        val reason = fieldWithPath("reason").description("끝내는 사유")
            .docsField(JsonFieldType.STRING, example = REASON, minLength = 1)
        return when (operation) {
            CREATE -> listOf(content)
            END -> listOf(revision, reason)
            else -> listOf(revision, content)
        }
    }

    private fun text(path: String, description: String, example: String, nullable: Boolean = false) =
        fieldWithPath(path).description(description)
            .docsField(JsonFieldType.STRING, example = example, nullable = nullable)

    private fun number(path: String, description: String, example: Number, nullable: Boolean = false) =
        fieldWithPath(path).description(description)
            .docsField(JsonFieldType.NUMBER, example = example, nullable = nullable)

    private fun flag(path: String, description: String, example: Boolean) =
        fieldWithPath(path).description(description).docsField(JsonFieldType.BOOLEAN, example = example)

    private fun decisionFields(prefix: String, open: Boolean = false): List<FieldDescriptor> = listOf(
        tsidField("$prefix.decisionId", "결정 식별자", id),
        number("$prefix.revision", "판. 고칠 때마다 1씩 오른다", 2),
        text("$prefix.content", "결정 내용", CONTENT),
        flag("$prefix.current", "유효한가. 끝났거나 대체됐으면 false", open),
        flag("$prefix.edited", "프로젝트에서 내용을 고쳤는가. true 면 회의 근거 발화와 다를 수 있다", true),
        tsidField("$prefix.createdBy", "직접 만든 사용자. 회의에서 나온 결정이면 null", member, nullable = true),
        instantField("$prefix.decidedAt", "회의 승인 시각. 직접 만든 결정이면 만든 시각"),
        fieldWithPath("$prefix.note").description("출처 회의. 직접 만든 결정이거나 노트를 지웠으면 null")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        tsidField("$prefix.note.noteId", "출처 회의의 노트 식별자", DocsFixtures.NOTE_ID),
        text("$prefix.note.title", "노트 제목. 없으면 null", "결제 회의", nullable = true),
        fieldWithPath("$prefix.end").description("종료 정보. 유효하면 null")
            .docsField(if (open) JsonFieldType.NULL else JsonFieldType.OBJECT, nullable = true),
    ) + endFields("$prefix.end").onEach {
        if (open) it.optional().attributes(key(DocsAttribute.CONTRACT_REQUIRED).value(true))
    }

    private fun endFields(prefix: String): List<FieldDescriptor> = listOf(
        instantField("$prefix.endedAt", "끝난 시각"),
        tsidField("$prefix.endedBy", "직접 끝낸 사용자. 회의 승인으로 끝났으면 null", member, nullable = true),
        text("$prefix.reason", "직접 끝낸 사유. 회의 승인이나 대체로 끝났으면 null", REASON, nullable = true),
        fieldWithPath("$prefix.note").description("이 결정을 끝낸 회의. 직접 끝냈거나 노트를 지웠으면 null")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        tsidField("$prefix.note.noteId", "끝낸 회의의 노트 식별자", DocsFixtures.NOTE_ID),
        text("$prefix.note.title", "노트 제목. 없으면 null", "결제 회의", nullable = true),
        fieldWithPath("$prefix.supersededBy").description("이 결정을 대체한 새 결정. 대체가 아니면 null")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        tsidField("$prefix.supersededBy.decisionId", "새 결정 식별자", nextId),
        text("$prefix.supersededBy.content", "새 결정 내용", CONTENT),
    )

    private fun detailFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.decision").description("결정").docsField(JsonFieldType.OBJECT),
        fieldWithPath("data.supersedes").description("이 결정이 대체한 이전 결정").docsField(JsonFieldType.ARRAY),
        tsidField("data.supersedes[].decisionId", "이전 결정 식별자", nextId),
        text("data.supersedes[].content", "이전 결정 내용", CONTENT),
        fieldWithPath("data.relations").description("회의 분석이 찾은 관계. 최대 100건").docsField(JsonFieldType.ARRAY),
        tsidField("data.relations[].relationId", "관계 식별자", id),
        text("data.relations[].kind", "관계 종류", "DEPENDS_ON"),
        text("data.relations[].label", "관계 이름", "의존"),
        text("data.relations[].reason", "관계의 이유", "결제 방식이 정해져야 한다", nullable = true),
        flag("data.relations[].current", "유효한가. 어느 한쪽이 끝났으면 false", false),
        flag("data.relations[].outgoing", "이 결정에서 나가는 관계인가", true),
        tsidField("data.relations[].itemId", "상대 항목 식별자", nextId),
        fieldWithPath("data.relations[].itemKind").description("상대 항목의 종류").docsField(
            JsonFieldType.STRING,
            example = "ISSUE",
            enumValues = ProposalKind.entries.map { it.name },
        ),
        text("data.relations[].itemContent", "상대 항목 내용", "환불 기준이 없다"),
        fieldWithPath("data.evidence").description("회의의 근거 발화. 최대 100건").docsField(JsonFieldType.ARRAY),
        tsidField("data.evidence[].segmentId", "전사 문장 식별자", id),
        tsidField("data.evidence[].noteId", "발화가 있는 노트 식별자", DocsFixtures.NOTE_ID),
        text("data.evidence[].text", "발화", "월 결제만 먼저 열죠"),
        number("data.evidence[].atMs", "녹음 시작부터의 시각(ms)", 61000, nullable = true),
    ) + decisionFields("data.decision")

    private fun open() = ended().copy(current = true, end = null)

    private fun ended() = ProjectDecisionResult(
        id,
        2,
        CONTENT,
        current = false,
        edited = true,
        createdBy = member,
        decidedAt = at,
        note = ProjectDecisionNote(DocsFixtures.NOTE_ID, "결제 회의"),
        end = ProjectDecisionEnd(
            at,
            member,
            REASON,
            ProjectDecisionNote(DocsFixtures.NOTE_ID, "결제 회의"),
            ProjectDecisionLink(nextId, "연간 결제는 다음 분기에 연다"),
        ),
    )

    private data class Operation(
        val id: String,
        val summary: String,
        val description: String,
        val response: String,
        val request: String? = null,
        val body: String? = null,
        val suffix: String? = null,
    )

    private companion object {
        const val CONTENT = "월 결제만 먼저 연다"
        const val REASON = "요금제를 다시 정하기로 했다"
        const val WRITE_BODY = """{"revision":2,"content":"$CONTENT"}"""
        val LIST = Operation(
            "getProjectDecisions",
            "결정 목록 조회",
            "프로젝트의 결정을 ID 오름차순으로 조회한다. 회의에서 승인한 결정과 직접 만든 결정이 함께 나온다.",
            "ProjectDecisionListResponse",
        )
        val DETAIL = Operation(
            "getProjectDecision",
            "결정 상세 조회",
            "결정 하나와 근거 발화, 관계, 이 결정이 대체한 이전 결정을 조회한다.",
            "ProjectDecisionDetailResponse",
        )
        val REVISIONS = Operation(
            "getProjectDecisionRevisions",
            "결정 이력 조회",
            "결정 내용의 판 이력을 판 오름차순으로 조회한다.",
            "ProjectDecisionRevisionListResponse",
        )
        val CREATE = Operation(
            "createProjectDecision",
            "결정 생성",
            "워크스페이스 멤버가 회의 없이 프로젝트에 결정을 만든다. 프로젝트 승인 판이 오른다.",
            "ProjectDecisionResponse",
            "CreateProjectDecisionRequest",
            """{"content":"$CONTENT"}""",
        )
        val UPDATE = Operation(
            "updateProjectDecision",
            "결정 수정",
            "결정 내용을 바꾼다. 읽은 판이 낡았거나 이미 끝난 결정이면 409 이고, 내용이 같으면 판이 오르지 않는다. 회의 기록은 바뀌지 않는다.",
            "ProjectDecisionResponse",
            "UpdateProjectDecisionRequest",
            WRITE_BODY,
        )
        val END = Operation(
            "endProjectDecision",
            "결정 종료",
            "결정을 지우지 않고 끝낸다. 읽은 판이 낡았거나 이미 끝난 결정이면 409 다. 판은 오르지 않는다.",
            "ProjectDecisionResponse",
            "EndProjectDecisionRequest",
            """{"revision":2,"reason":"$REASON"}""",
            "end",
        )
        val SUPERSEDE = Operation(
            "supersedeProjectDecision",
            "결정 대체",
            "새 결정을 만들고 이전 결정을 끝낸다. 새 결정을 응답한다. 읽은 판이 낡았거나 이미 끝난 결정이면 409 다.",
            "ProjectDecisionResponse",
            "SupersedeProjectDecisionRequest",
            WRITE_BODY,
            "supersede",
        )
    }
}
