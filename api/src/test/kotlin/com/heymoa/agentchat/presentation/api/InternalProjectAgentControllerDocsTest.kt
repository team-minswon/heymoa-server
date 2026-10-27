package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.dto.AgentBatchWriteResponse
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.CreateProjectTaskService
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.GetAgentTasksService.AssigneeQuery
import com.heymoa.project.application.GetProjectMeetingLinksService
import com.heymoa.project.application.GetProjectService
import com.heymoa.project.application.GetProjectTaskRevisionsService
import com.heymoa.project.application.GetProjectTasksService
import com.heymoa.project.application.GetProjectsService
import com.heymoa.project.application.GetWorkspaceTasksService
import com.heymoa.project.application.PatchProjectTaskHandler
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.dto.TaskStatusCounts
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.presentation.api.ProjectMeetingLinkDocs
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.application.Patched
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.ASSIGNEE_IMAGE
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.agentBatchWriteFields
import com.heymoa.support.docs.agentReadQueryParameters
import com.heymoa.support.docs.agentReadResource
import com.heymoa.support.docs.agentWriteFields
import com.heymoa.support.docs.agentWriteQueryParameters
import com.heymoa.support.docs.agentWriteResource
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.externalAgentChangeFields
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.taskChangeConnectionFields
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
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
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate

class InternalProjectAgentControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var getProjectsService: GetProjectsService

    @Autowired private lateinit var getProjectService: GetProjectService

    @Autowired private lateinit var getAllTasks: GetWorkspaceTasksService

    @Autowired private lateinit var getTasks: GetProjectTasksService

    @Autowired private lateinit var getRevisions: GetProjectTaskRevisionsService

    @Autowired private lateinit var searchTasks: GetAgentTasksService

    @Autowired private lateinit var createTask: CreateProjectTaskService

    @Autowired private lateinit var patchTask: PatchProjectTaskHandler

    @Autowired private lateinit var runner: AgentWriteRunner

    @Autowired private lateinit var scopeHandler: AgentScopeHandler

    @Autowired private lateinit var getMeetingLinks: GetProjectMeetingLinksService

    /** 카드 없는 턴입니다 — 목록·검색을 좁히지 않습니다. 좁히는 것은 `InternalProjectAgentControllerApiTest` 가 봅니다. */
    @BeforeEach
    fun noCards() {
        every { scopeHandler.visibleProjects(DocsFixtures.AGENT_TURN_ID) } returns null
    }

    private val workspace = DocsFixtures.WORKSPACE_ID
    private val project = DocsFixtures.PROJECT_ID
    private val user = DocsFixtures.MEMBER_ID
    private val taskId = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    private val base = "/internal/v1/workspaces/{workspaceId}"
    private val due = LocalDate.parse("2026-09-18")
    private val createDescription =
        "프로젝트에 할 일을 만든다. 공개 경로와 같은 요청이고, 할 일 이력에 변경 경로 AGENT_CHAT 이 남는다."
    private val updateDescription =
        "할 일의 바꾼 필드만 덮어쓴다. 판 대신 승인 카드에 보인 바뀌기 전 값(`before`)을 필드마다 받는다. 프로젝트를 잠근 뒤 " +
            "최신 값에 보낸 필드만 얹어 그 시점의 판으로 저장하므로, 그사이 사람이 고친 다른 필드는 남는다. 같은 필드를 " +
            "사람도 고쳤으면 에이전트 값으로 덮고 그 필드 이름을 `overwritten` 에 싣는다. 이력의 변경 경로는 AGENT_CHAT 이다."
    private val patchBody =
        """{"content":{"value":"배포 체크리스트를 만든다","before":"체크리스트"},""" +
            """"taskStatus":{"value":"OPEN","before":"OPEN"},""" +
            """"assignee":{"value":{"type":"USER","id":"$user"},""" +
            """"before":{"type":"USER","id":"${DocsFixtures.OTHER_MEMBER_ID}"}},""" +
            """"due":{"value":"2026-09-18","before":null}}"""

    private val batchCreateDescription =
        "할 일 여럿을 승인 카드 한 장으로 만든다. 항목마다 단건 할 일 생성과 같은 요청이고 따로 반영하므로, 한 항목이 권한·" +
            "상태로 거절돼도 나머지는 만들어진다. 응답은 항목 순서대로 단건 생성과 같은 상태·본문이다. 같은 `approvalId` 로 " +
            "다시 오면 끝난 항목은 다시 만들지 않고 저장한 결과를 돌려준다. 항목 수가 설정한 상한(기본 50)을 넘으면 400 이다."
    private val batchUpdateDescription =
        "할 일 여럿의 바꾼 필드만 승인 카드 한 장으로 덮어쓴다. 항목마다 단건 할 일 수정과 같은 모양이고 따로 반영하므로, 한 " +
            "항목이 권한·상태·삭제로 거절돼도 나머지는 반영된다. 응답은 항목 순서대로 단건 수정과 같은 상태·본문이다. 같은 " +
            "`approvalId` 로 다시 오면 끝난 항목은 다시 반영하지 않는다. 항목 수가 설정한 상한(기본 50)을 넘으면 400 이다."

    /** 둘째 항목은 남의 워크스페이스 프로젝트입니다. 예시에서 거절된 항목을 보이려는 값입니다. */
    private val foreignProject = "0HZX2K7M9Q4AW"
    private val batchCreateBody =
        """{"items":[{"projectId":"$project","task":{"content":"배포 체크리스트를 만든다",""" +
            """"assignee":{"type":"USER","id":"$user"},"due":"2026-09-18"}},""" +
            """{"projectId":"$foreignProject","task":{"content":"남의 할 일"}}]}"""
    private val batchPatchBody =
        """{"items":[{"projectId":"$project","taskId":"$taskId",""" +
            """"changes":{"content":{"value":"배포 체크리스트를 만든다","before":"체크리스트"}}},""" +
            """{"projectId":"$foreignProject","taskId":"$taskId",""" +
            """"changes":{"content":{"value":"남의 할 일","before":"할 일"}}}]}"""

    @Test
    fun `에이전트가 프로젝트 목록을 읽는다`() {
        every { getProjectsService(user, workspace) } returns listOf(projectProjection())

        performRead("$base/projects", workspace)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.projects[0].projectId").value(project))
            .andDo(
                document(
                    identifier = "getAgentProjects_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 프로젝트 목록 조회",
                        "워크스페이스의 프로젝트 목록을 조회한다.",
                        "ProjectListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.projects").description("프로젝트 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                *projectResponseFields("data.projects[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 프로젝트를 읽는다`() {
        every { getProjectService(user, workspace, project) } returns projectProjection()

        performRead("$base/projects/{projectId}", workspace, project)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.projectId").value(project))
            .andDo(
                document(
                    identifier = "getAgentProject_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 프로젝트 조회",
                        "워크스페이스의 프로젝트를 조회한다.",
                        "ProjectResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *projectResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 프로젝트를 읽으면 찾을 수 없다`() {
        every { getProjectService(user, workspace, project) } throws ProjectNotFoundException()

        performRead("$base/projects/{projectId}", workspace, project)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("PROJECT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentProject_ProjectNotFoundException",
                    resourceDetails = agentReadResource(
                        "에이전트용 프로젝트 조회",
                        "워크스페이스의 프로젝트를 조회한다.",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 한 노트 둘레의 회의 간 연결을 읽는다`() {
        every { getMeetingLinks(user, project, DocsFixtures.NOTE_ID) } returns ProjectMeetingLinkDocs.result

        mockMvc.perform(
            get("/internal/v1/projects/{projectId}/meeting-links", project)
                .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
                .param("requestedBy", user)
                .param("turnId", DocsFixtures.AGENT_TURN_ID)
                .param("noteId", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agendaLinks[0].target.agendaId").value("0K9GVJT2C4A01"))
            .andDo(
                document(
                    identifier = "getAgentProjectMeetingLinks_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 회의 간 연결 조회",
                        "프로젝트의 회의 간 연결을 공개 경로와 같은 모양으로 읽는다.",
                        "ProjectMeetingLinksResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(projectIdParameter()),
                        queryParameters(
                            tsidParameter("requestedBy", "에이전트가 대신 읽는 사용자(채팅 소유자)의 13자리 TSID", user),
                            tsidParameter("turnId", "읽는 중인 살아 있는 채팅 턴의 13자리 TSID", DocsFixtures.AGENT_TURN_ID),
                            ProjectMeetingLinkDocs.noteIdQuery(),
                        ),
                        responseFields(*ProjectMeetingLinkDocs.response()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 워크스페이스의 할 일 목록을 읽는다`() {
        every { getAllTasks(user, workspace) } returns
            WorkspaceTaskPage(listOf(taskResult()), 1, TaskStatusCounts(1, 0, 0), false, null)

        performRead("$base/tasks", workspace)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andDo(
                document(
                    identifier = "getAgentWorkspaceTasks_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 워크스페이스 할 일 목록 조회",
                        "워크스페이스의 모든 프로젝트를 가로지르는 할 일 목록.",
                        "ProjectTaskListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.tasks").description("할 일 목록").docsField(JsonFieldType.ARRAY),
                                *taskResponseFields("data.tasks[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 조건으로 거른 할 일을 읽는다`() {
        val query = GetAgentTasksService.Query(project, KnowledgeTaskStatus.OPEN, AssigneeQuery.Me, due, false, true)
        every { searchTasks(user, workspace, query) } returns
            WorkspaceTaskPage(listOf(taskResult()), 1, TaskStatusCounts(1, 0, 0), false, null)

        mockMvc.perform(
            get("$base/tasks/search", workspace)
                .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
                .param("projectId", project)
                .param("status", "OPEN")
                .param("assignee", "me")
                .param("dueBefore", "2026-09-18")
                .param("overdue", "true")
                .param("requestedBy", user)
                .param("turnId", DocsFixtures.AGENT_TURN_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andDo(
                document(
                    identifier = "searchAgentWorkspaceTasks_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 조건별 할 일 조회",
                        "워크스페이스의 할 일을 조건(모두 선택, AND)으로 거른다. 담당은 none·me·계정 ID, overdue 는 " +
                            "미완료이고 기한이 오늘(Asia/Seoul)보다 앞인 것이다.",
                        "ProjectTaskListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        queryParameters(
                            tsidParameter("requestedBy", "에이전트가 대신 읽는 사용자(채팅 소유자)의 13자리 TSID", user),
                            tsidParameter("turnId", "읽는 중인 살아 있는 채팅 턴의 13자리 TSID", DocsFixtures.AGENT_TURN_ID),
                            tsidParameter("projectId", "이 프로젝트의 할 일만", project).docsParameter(optional = true),
                            parameterWithName("status").description("할 일 상태").docsParameter(
                                optional = true,
                                example = "OPEN",
                                enumValues = KnowledgeTaskStatus.entries.map { it.name },
                            ),
                            parameterWithName("assignee").description("none(담당 없음)·me(요청자)·계정 ID")
                                .docsParameter(optional = true, example = "me"),
                            parameterWithName("dueBefore").description("기한이 이 날짜보다 앞인 것(yyyy-MM-dd)")
                                .docsParameter(optional = true, example = "2026-09-18", format = "date"),
                            parameterWithName("dueMissing").description("true 면 기한 없는 것만. 기본 false")
                                .docsParameter(optional = true, example = "false"),
                            parameterWithName("overdue").description("true 면 미완료이고 기한이 지난 것. 기본 false")
                                .docsParameter(optional = true, example = "true"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.tasks").description("할 일 목록").docsField(JsonFieldType.ARRAY),
                                *taskResponseFields("data.tasks[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 프로젝트의 할 일 목록을 읽는다`() {
        every { getTasks(user, workspace, project) } returns listOf(taskResult())

        performRead("$base/projects/{projectId}/tasks", workspace, project)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andDo(
                document(
                    identifier = "getAgentProjectTasks_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 프로젝트 할 일 목록 조회",
                        "프로젝트의 할 일 전체를 ID 오름차순으로 조회한다.",
                        "ProjectTaskListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.tasks").description("할 일 목록").docsField(JsonFieldType.ARRAY),
                                *taskResponseFields("data.tasks[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 할 일 이력을 읽는다`() {
        every { getRevisions(user, workspace, project, taskId) } returns listOf(
            ProjectTaskRevisionResult(
                1,
                "배포 체크리스트를 만든다",
                KnowledgeTaskStatus.OPEN,
                ResolvedAssignee.Person(AssigneeType.USER, user, "민수", ASSIGNEE_IMAGE),
                due,
                null,
                user,
                ProjectTaskChangeSource.EXTERNAL_AGENT,
                Instant.parse(DocsFixtures.OCCURRED_AT.toString()),
            ),
        )

        performRead("$base/projects/{projectId}/tasks/{taskId}/revisions", workspace, project, taskId)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.revisions[0].changedBy").value(user))
            .andDo(
                document(
                    identifier = "getAgentProjectTaskRevisions_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 할 일 이력 조회",
                        "할 일의 판 이력을 판 오름차순으로 조회한다.",
                        "ProjectTaskRevisionListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(
                            workspaceIdParameter(),
                            projectIdParameter(),
                            tsidParameter("taskId", "할 일의 13자리 TSID", taskId),
                        ),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.revisions").description("판 오름차순 이력")
                                    .docsField(JsonFieldType.ARRAY),
                                *revisionResponseFields("data.revisions[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `읽기 쿼리 파라미터가 빠지면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            get("$base/tasks", workspace)
                .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
                .param("turnId", DocsFixtures.AGENT_TURN_ID),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { getAllTasks(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `에이전트가 승인받은 할 일을 만든다`() {
        val command = CreateProjectTaskCommand(
            user,
            workspace,
            project,
            "배포 체크리스트를 만든다",
            Assignee.user(user),
            due,
            ProjectTaskChangeSource.AGENT_CHAT,
        )
        every { createTask(command) } returns taskResult()

        performWrite(post("$base/projects/{projectId}/tasks", workspace, project), createBody())
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.data.taskId").value(taskId))
            .andExpect(jsonPath("$.data.target.kind").value("TASK"))
            .andDo(
                document(
                    identifier = "createAgentProjectTask_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 생성",
                        createDescription,
                        "AgentWriteProjectTaskResponse",
                        "CreateProjectTaskRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        agentWriteQueryParameters(),
                        requestFields(createRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *taskResponseFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.TASK, taskId).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `담당으로 지정할 수 없는 사람이면 에이전트의 할 일 생성을 거절한다`() {
        every { createTask(any()) } throws ProjectKnowledgeItemInvalidException()

        performWrite(post("$base/projects/{projectId}/tasks", workspace, project), createBody())
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "createAgentProjectTask_ProjectKnowledgeItemInvalidException",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 생성",
                        createDescription,
                        "AppErrorResponse",
                        "CreateProjectTaskRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter()),
                        agentWriteQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 바꾼 할 일은 바꾼 필드만 덮고 덮은 필드를 알린다`() {
        val command = PatchProjectTaskCommand(
            user,
            workspace,
            project,
            taskId,
            FieldPatch("content", "배포 체크리스트를 만든다", "체크리스트"),
            FieldPatch("taskStatus", KnowledgeTaskStatus.OPEN, KnowledgeTaskStatus.OPEN),
            FieldPatch("assignee", Assignee.user(user), Assignee.user(DocsFixtures.OTHER_MEMBER_ID)),
            FieldPatch("due", due, null),
        )
        every { patchTask(command) } returns Patched(taskResult(), listOf("assignee"))

        performWrite(put("$base/projects/{projectId}/tasks/{taskId}", workspace, project, taskId), patchBody)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.overwritten[0]").value("assignee"))
            .andDo(
                document(
                    identifier = "updateAgentProjectTask_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 수정",
                        updateDescription,
                        "AgentPatchProjectTaskResponse",
                        "PatchProjectTaskRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter(), taskIdParameter()),
                        agentWriteQueryParameters(),
                        requestFields(patchRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *taskResponseFields("data.data").toTypedArray(),
                                *agentWriteFields(AgentWriteTargetKind.TASK, taskId, patch = true).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 없는 할 일을 바꾸면 찾을 수 없다`() {
        every { patchTask(any()) } throws ProjectKnowledgeItemNotFoundException()

        performWrite(put("$base/projects/{projectId}/tasks/{taskId}", workspace, project, taskId), patchBody)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(
                document(
                    identifier = "updateAgentProjectTask_ProjectKnowledgeItemNotFoundException",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 수정",
                        updateDescription,
                        "AppErrorResponse",
                        "PatchProjectTaskRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter(), taskIdParameter()),
                        agentWriteQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 바꿀 필드 없이 보내면 서비스를 부르지 않고 잘못된 요청이다`() {
        performWrite(put("$base/projects/{projectId}/tasks/{taskId}", workspace, project, taskId), "{}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "updateAgentProjectTask_BadRequest",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 수정",
                        updateDescription,
                        "AppErrorResponse",
                        "PatchProjectTaskRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), projectIdParameter(), taskIdParameter()),
                        agentWriteQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { patchTask(any()) }
    }

    @Test
    fun `에이전트가 할 일 여럿을 항목마다 따로 만들고 항목별 결과를 돌려준다`() {
        val command = CreateProjectTaskCommand(
            user,
            workspace,
            project,
            "배포 체크리스트를 만든다",
            Assignee.user(user),
            due,
            ProjectTaskChangeSource.AGENT_CHAT,
        )
        every { createTask(command) } returns taskResult()
        stubEachWithForeignFailure()

        performWrite(post("$base/tasks/batch", workspace), batchCreateBody)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].status").value(201))
            .andExpect(jsonPath("$.data.items[0].body.data.target.id").value(taskId))
            .andExpect(jsonPath("$.data.items[1].status").value(404))
            .andExpect(jsonPath("$.data.items[1].body.error.code").value("PROJECT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createAgentProjectTasks_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 일괄 생성",
                        batchCreateDescription,
                        "AgentBatchWriteResponse",
                        "AgentCreateProjectTasksRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            batchItemsField("만들 할 일들"),
                            projectIdField("items[].projectId", "할 일을 만들 프로젝트의 13자리 TSID"),
                            fieldWithPath("items[].task")
                                .description("만들 할 일. 단건 할 일 생성과 같은 요청이다")
                                .docsField(JsonFieldType.OBJECT),
                            *createRequestFields("items[].task.").toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agentBatchWriteFields("createAgentProjectTask").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { createTask(command) }
    }

    @Test
    fun `에이전트가 할 일 여럿을 항목마다 따로 바꾸고 항목별 결과를 돌려준다`() {
        val command = PatchProjectTaskCommand(
            user,
            workspace,
            project,
            taskId,
            FieldPatch("content", "배포 체크리스트를 만든다", "체크리스트"),
        )
        every { patchTask(command) } returns Patched(taskResult(), emptyList())
        stubEachWithForeignFailure()

        performWrite(patch("$base/tasks/batch", workspace), batchPatchBody)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].status").value(200))
            .andExpect(jsonPath("$.data.items[0].body.data.target.id").value(taskId))
            .andExpect(jsonPath("$.data.items[1].body.error.code").value("PROJECT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "updateAgentProjectTasks_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 일괄 수정",
                        batchUpdateDescription,
                        "AgentBatchWriteResponse",
                        "AgentPatchProjectTasksRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            batchItemsField("바꿀 할 일들"),
                            projectIdField("items[].projectId", "그 할 일이 속한 프로젝트의 13자리 TSID"),
                            tsidField("items[].taskId", "바꿀 할 일의 13자리 TSID", taskId),
                            fieldWithPath("items[].changes")
                                .description("그 할 일에서 바꾼 필드. 단건 할 일 수정과 같은 모양이다")
                                .docsField(JsonFieldType.OBJECT),
                            *patchRequestFields("items[].changes.").toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *agentBatchWriteFields("updateAgentProjectTask").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { patchTask(command) }
    }

    @Test
    fun `에이전트가 일괄 생성 항목 안의 값을 비워 보내면 항목 단위로 검증해 잘못된 요청이다`() {
        val body = """{"items":[{"projectId":"$project","task":{"content":" "}}]}"""

        performWrite(post("$base/tasks/batch", workspace), body)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.details[0].field").value("items[0].task.content"))

        verify(exactly = 0) { runner.each<Any>(any(), any(), any()) }
    }

    @Test
    fun `에이전트가 상한을 넘는 항목으로 일괄 생성을 보내면 아무것도 만들지 않고 잘못된 요청이다`() {
        val items = List(51) { """{"projectId":"$project","task":{"content":"할 일 $it"}}""" }
        val body = items.joinToString(prefix = """{"items":[""", postfix = "]}")

        performWrite(post("$base/tasks/batch", workspace), body)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.details[0].field").value("items"))
            .andDo(
                document(
                    identifier = "createAgentProjectTasks_BadRequest",
                    resourceDetails = agentWriteResource(
                        "에이전트용 할 일 일괄 생성",
                        batchCreateDescription,
                        "AppErrorResponse",
                        "AgentCreateProjectTasksRequest",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentWriteQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { runner.each<Any>(any(), any(), any()) }
    }

    /**
     * 실행 기록은 가드 쪽이라 이 슬라이스에 없습니다. 첫 항목은 컨트롤러가 넘긴 동작을 그대로 돌리고, 둘째 항목은 남의 워크스페이스
     * 프로젝트라 거절된 결과로 둡니다 — 응답 예시가 성공과 거절을 함께 보이게 합니다.
     */
    private fun stubEachWithForeignFailure() {
        every { runner.each<Any>(any(), any(), any()) } answers {
            val action = thirdArg<(Any) -> ResponseEntity<*>>()
            val rejected = AppResponse.error(AppErrorType.PROJECT_NOT_FOUND)
            AgentBatchWriteResponse(
                listOf(
                    AgentBatchWriteResponse.Item.of(action(firstArg<List<Any>>().first())),
                    AgentBatchWriteResponse.Item(HttpStatus.NOT_FOUND.value(), rejected),
                ),
            )
        }
    }

    private fun batchItemsField(description: String): FieldDescriptor = fieldWithPath("items")
        .description("$description. 1개 이상, 설정한 상한(기본 50) 이하. 항목마다 따로 반영한다")
        .docsField(JsonFieldType.ARRAY)

    private fun projectIdField(path: String, description: String) = tsidField(path, description, project)

    private fun performWrite(builder: MockHttpServletRequestBuilder, body: String): ResultActions = mockMvc.perform(
        builder.header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .queryParam("approvalId", DocsFixtures.AGENT_APPROVAL_ID)
            .queryParam("requestedBy", user)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun createBody() =
        """{"content":"배포 체크리스트를 만든다","assignee":{"type":"USER","id":"$user"},"due":"2026-09-18"}"""

    private fun taskIdParameter() = tsidParameter("taskId", "할 일의 13자리 TSID", taskId)

    private fun createRequestFields(prefix: String = ""): List<FieldDescriptor> = listOf(
        fieldWithPath("${prefix}content")
            .description("할 일 내용")
            .docsField(JsonFieldType.STRING, example = "배포 체크리스트를 만든다", minLength = 1),
        *assigneeFields(
            "${prefix}assignee",
            "할 일 담당. 사람 {type: USER|GUEST, id} 만 고릅니다. 없으면 null",
            request = true,
            keys = listOf("id"),
        ),
        dueField("${prefix}due", request = true),
    )

    private fun patchRequestFields(prefix: String = ""): List<FieldDescriptor> = listOf(
        changeField("${prefix}content", "할 일 내용"),
        fieldWithPath("${prefix}content.value").description("바꿀 할 일 내용")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, minLength = 1),
        fieldWithPath("${prefix}content.before").description("승인 카드에 보인 바뀌기 전 내용")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true),
        changeField("${prefix}taskStatus", "할 일 상태"),
        taskStatusField("${prefix}taskStatus.value").optional(),
        taskStatusField("${prefix}taskStatus.before").optional(),
        changeField("${prefix}assignee", "할 일 담당. `value: null` 이면 담당을 해제한다"),
        *assigneeFields(
            "${prefix}assignee.value",
            "바꿀 담당. 사람은 {type, id}, 읽은 회의 라벨을 유지하려면 {type: SPEAKER_LABEL, noteId, label}. 해제면 null",
            keys = listOf("id", "noteId", "label"),
        ),
        *assigneeFields(
            "${prefix}assignee.before",
            "승인 카드에 보인 바뀌기 전 담당. 조회 응답의 모양이고, 담당이 없었으면 null",
            keys = listOf("id", "noteId", "label"),
        ),
        changeField("${prefix}due", "기한. `value: null` 이면 기한을 지운다"),
        dueField("${prefix}due.value", "바꿀 기한. 지우면 null"),
        dueField("${prefix}due.before", "승인 카드에 보인 바뀌기 전 기한. 없었으면 null"),
    )

    private fun changeField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
        .description("$description. 바꾸지 않으면 뺀다. 넣으면 `value` 와 `before` 를 둘 다 싣는다")
        .docsField(JsonFieldType.OBJECT, optional = true)

    private fun performRead(template: String, vararg variables: String): ResultActions = mockMvc.perform(
        get(template, *variables)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .param("requestedBy", user)
            .param("turnId", DocsFixtures.AGENT_TURN_ID)
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", workspace)

    private fun projectIdParameter() = tsidParameter("projectId", "프로젝트의 13자리 TSID", project)

    private fun projectProjection() = ProjectProjection(
        project,
        workspace,
        DocsFixtures.PROJECT_NAME,
        DocsFixtures.PROJECT_DESCRIPTION,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
    )

    private fun taskResult() = ProjectTaskResult(
        taskId,
        project,
        DocsFixtures.PROJECT_NAME,
        1,
        "배포 체크리스트를 만든다",
        KnowledgeTaskStatus.OPEN,
        ResolvedAssignee.Person(AssigneeType.USER, user, "민수", ASSIGNEE_IMAGE),
        due,
    )

    private fun projectResponseFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.projectId", "프로젝트의 13자리 TSID", project),
        tsidField("$prefix.workspaceId", "워크스페이스의 13자리 TSID", workspace),
        fieldWithPath("$prefix.name")
            .description("프로젝트 이름")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, maxLength = 100),
        fieldWithPath("$prefix.description")
            .description("프로젝트 설명")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                example = DocsFixtures.PROJECT_DESCRIPTION,
                maxLength = 1_000,
            ),
        instantField("$prefix.createdAt", "프로젝트 생성 시각"),
        instantField("$prefix.updatedAt", "프로젝트 수정 시각"),
    )

    private fun taskResponseFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.taskId", "할 일의 13자리 TSID", taskId),
        tsidField("$prefix.projectId", "그 할 일이 속한 프로젝트의 13자리 TSID", project),
        fieldWithPath("$prefix.projectName")
            .description("그 프로젝트의 이름. 워크스페이스 단위 조회에서 할 일마다 다르다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, minLength = 1, maxLength = 100),
        fieldWithPath("$prefix.revision")
            .description("할 일 판")
            .docsField(JsonFieldType.NUMBER, example = 1, format = "int64", minimum = 1),
        fieldWithPath("$prefix.content")
            .description("할 일 내용")
            .docsField(JsonFieldType.STRING, example = "배포 체크리스트를 만든다"),
        taskStatusField("$prefix.taskStatus"),
        *assigneeFields("$prefix.assignee", "할 일 담당. 회의 라벨은 조회 시점 화자 지정으로 풉니다. 없으면 null"),
        dueField("$prefix.due"),
        *externalAgentChangeFields("$prefix.externalAgentChange"),
    )

    private fun revisionResponseFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.revision")
            .description("이 이력의 판")
            .docsField(JsonFieldType.NUMBER, example = 1, format = "int64", minimum = 1),
        fieldWithPath("$prefix.content")
            .description("그 판의 할 일 내용")
            .docsField(JsonFieldType.STRING, example = "배포 체크리스트를 만든다"),
        taskStatusField("$prefix.taskStatus"),
        *assigneeFields("$prefix.assignee", "할 일 담당. 회의 라벨은 조회 시점 화자 지정으로 풉니다. 없으면 null"),
        dueField("$prefix.due"),
        tsidField(
            "$prefix.approvalId",
            "이 판을 만든 회의 확정 기록. 사람이 바꾼 판이면 null",
            DocsFixtures.ANALYSIS_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        tsidField(
            "$prefix.changedBy",
            "이 판을 만든 사람의 사용자 ID. 회의 확정이 만든 판이면 null",
            user,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.changeSource")
            .description(
                "이 판을 누가 바꿨나. MEMBER 는 멤버가 화면에서, AGENT_CHAT 은 앱 안 에이전트가 멤버의 승인을 받아, " +
                    "EXTERNAL_AGENT 는 외부 에이전트 연결이 changedBy 의 이름으로. 회의 확정이 만든 판이면 null",
            )
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = ProjectTaskChangeSource.EXTERNAL_AGENT.name,
                enumValues = ProjectTaskChangeSource.entries.map { it.name },
                contractRequired = true,
            ),
        instantField("$prefix.changedAt", "이 판을 저장한 시각"),
        *taskChangeConnectionFields("$prefix.connection", "0HZX2K7M9Q4BD", "노트북의 Claude Code"),
    )

    private fun taskStatusField(path: String) = fieldWithPath(path)
        .description("할 일 상태. 삭제 대신 CANCELLED 로 둔다")
        .docsField(
            JsonFieldType.STRING,
            example = "OPEN",
            enumValues = KnowledgeTaskStatus.entries.map { it.name },
        )
}
