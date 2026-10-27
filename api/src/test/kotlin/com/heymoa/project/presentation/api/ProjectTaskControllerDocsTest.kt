package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.project.application.CreateProjectTaskService
import com.heymoa.project.application.GetProjectTaskRevisionsService
import com.heymoa.project.application.GetProjectTasksService
import com.heymoa.project.application.GetWorkspaceTasksService
import com.heymoa.project.application.UpdateProjectTaskService
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.application.dto.TaskChangeConnection
import com.heymoa.project.application.dto.TaskStatusCounts
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.support.docs.ASSIGNEE_IMAGE
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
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
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate

class ProjectTaskControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var getTasks: GetProjectTasksService

    @Autowired private lateinit var getAllTasks: GetWorkspaceTasksService

    @Autowired private lateinit var createTask: CreateProjectTaskService

    @Autowired private lateinit var updateTask: UpdateProjectTaskService

    @Autowired private lateinit var getRevisions: GetProjectTaskRevisionsService

    private val workspace = DocsFixtures.WORKSPACE_ID
    private val project = DocsFixtures.PROJECT_ID
    private val member = DocsFixtures.MEMBER_ID
    private val taskId = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    private val tasks = "/v1/workspaces/{workspaceId}/projects/{projectId}/tasks"
    private val task = "$tasks/{taskId}"
    private val listDescription = "프로젝트의 할 일 전체를 ID 오름차순으로 조회한다."
    private val createDescription = "워크스페이스 멤버가 프로젝트에 할 일을 만든다. 판 1 이력이 남고 프로젝트 승인 판이 오른다."
    private val updateDescription = "할 일의 값을 통째로 바꾼다. 읽은 판이 낡았으면 409 이고, 값이 같으면 판이 오르지 않는다. " +
        "바뀌면 이력이 남고 프로젝트 승인 판이 오른다."
    private val revisionsDescription = "할 일의 판 이력을 판 오름차순으로 조회한다."
    private val due = LocalDate.parse("2026-09-18")

    /**
     * 전에는 web 이 프로젝트마다 요청을 보내고 결과를 `flatMap` 한 뒤 **`useQueries` 결과
     * 배열의 인덱스로** 프로젝트를 대조해 이름을 붙였다.
     */
    @Test
    @WithMockMember
    fun `워크스페이스의 할 일 목록을 조회한다`() {
        val filter = WorkspaceTaskFilter(KnowledgeTaskStatus.OPEN, member, project)
        every { getAllTasks(member, workspace, filter, 20, due, taskId) } returns WorkspaceTaskPage(
            listOf(taskResult()),
            totalCount = 57,
            counts = TaskStatusCounts(57, 12, 3),
            hasMore = true,
            nextCursor = WorkspaceTaskCursor(due, taskId),
        )

        mockMvc.perform(
            get("/v1/workspaces/{workspaceId}/tasks", workspace)
                .param("status", "OPEN").param("assigneeUserId", member).param("projectId", project)
                .param("limit", "20").param("afterDue", "2026-09-18").param("afterTaskId", taskId)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andExpect(jsonPath("$.data.tasks[0].projectName").value(DocsFixtures.PROJECT_NAME))
            .andExpect(jsonPath("$.data.totalCount").value(57))
            .andExpect(jsonPath("$.data.counts.completed").value(12))
            .andExpect(jsonPath("$.data.hasMore").value(true))
            .andExpect(jsonPath("$.data.nextDue").value("2026-09-18"))
            .andExpect(jsonPath("$.data.nextTaskId").value(taskId))
            .andDo(
                document(
                    identifier = "getWorkspaceTasks_Success",
                    resourceDetails = taskResource(
                        "워크스페이스 할 일 목록 조회",
                        "워크스페이스의 모든 프로젝트를 가로지르는 할 일 목록. 기한 오름차순(기한 없음이 뒤), 같은 기한은 taskId 오름차순. " +
                            "limit 을 보내지 않으면 거르기 안의 전건이다.",
                        responseSchema = "WorkspaceTaskListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", workspace)),
                        queryParameters(*workspaceTaskParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.tasks").description("할 일 목록").docsField(JsonFieldType.ARRAY),
                                *workspaceTaskPagingFields().toTypedArray(),
                                *taskResponseFields("data.tasks[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    /** 새 파라미터를 하나도 안 보내는 옛 호출은 지금과 같은 전건이다. */
    @Test
    @WithMockMember
    fun `파라미터 없이 부르면 거르기 없는 전건을 돌려준다`() {
        every { getAllTasks(member, workspace, WorkspaceTaskFilter(), null, null, null) } returns
            WorkspaceTaskPage(listOf(taskResult()), 1, TaskStatusCounts(1, 0, 0), false, null)

        mockMvc.perform(get("/v1/workspaces/{workspaceId}/tasks", workspace).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andExpect(jsonPath("$.data.hasMore").value(false))
            .andExpect(jsonPath("$.data.nextDue").doesNotExist())
            .andExpect(jsonPath("$.data.nextTaskId").doesNotExist())
    }

    @Test
    @WithMockMember
    fun `할 일 목록의 쪽 크기가 범위를 벗어나거나 상태가 틀리면 잘못된 요청을 응답한다`() {
        listOf("limit" to "0", "limit" to "101", "status" to "DONE").forEach { (name, value) ->
            mockMvc.perform(
                get("/v1/workspaces/{workspaceId}/tasks", workspace).param(name, value)
                    .accept(MediaType.APPLICATION_JSON),
            ).andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getAllTasks(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `할 일 목록을 조회한다`() {
        every { getTasks(member, workspace, project) } returns listOf(taskResult())

        mockMvc.perform(get(tasks, workspace, project).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.tasks[0].taskId").value(taskId))
            .andDo(
                document(
                    identifier = "getProjectTasks_Success",
                    resourceDetails = taskResource(
                        "할 일 목록 조회",
                        listDescription,
                        responseSchema = "ProjectTaskListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*projectPathParameters().toTypedArray()),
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
    @WithMockMember
    fun `할 일을 만든다`() {
        every { createTask(createCommand()) } returns taskResult()

        performCreate(validCreateRequest())
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.revision").value(1))
            .andDo(
                document(
                    identifier = "createProjectTask_Success",
                    resourceDetails = taskResource(
                        "할 일 생성",
                        createDescription,
                        "CreateProjectTaskRequest",
                        "ProjectTaskResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*projectPathParameters().toTypedArray()),
                        requestFields(*createRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *taskResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `할 일을 고친다`() {
        every { updateTask(updateCommand()) } returns
            taskResult().copy(revision = 2, taskStatus = KnowledgeTaskStatus.COMPLETED)

        performUpdate(validUpdateRequest())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.revision").value(2))
            .andDo(
                document(
                    identifier = "updateProjectTask_Success",
                    resourceDetails = taskResource(
                        "할 일 수정",
                        updateDescription,
                        "UpdateProjectTaskRequest",
                        "ProjectTaskResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*taskPathParameters().toTypedArray()),
                        requestFields(*updateRequestFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *taskResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `할 일 이력을 조회한다`() {
        every { getRevisions(member, workspace, project, taskId) } returns listOf(
            ProjectTaskRevisionResult(
                1,
                "배포 체크리스트를 만든다",
                KnowledgeTaskStatus.OPEN,
                ResolvedAssignee.Person(AssigneeType.USER, member, "민수", ASSIGNEE_IMAGE),
                due,
                null,
                member,
                ProjectTaskChangeSource.EXTERNAL_AGENT,
                Instant.parse(DocsFixtures.OCCURRED_AT.toString()),
                TaskChangeConnection(DELEGATION_ID, CONNECTION_NAME),
            ),
        )

        mockMvc.perform(get("$task/revisions", workspace, project, taskId).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.revisions[0].changedBy").value(member))
            .andExpect(jsonPath("$.data.revisions[0].connection.name").value(CONNECTION_NAME))
            .andDo(
                document(
                    identifier = "getProjectTaskRevisions_Success",
                    resourceDetails = taskResource(
                        "할 일 이력 조회",
                        revisionsDescription,
                        responseSchema = "ProjectTaskRevisionListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*taskPathParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.revisions").description("판 오름차순 이력").docsField(JsonFieldType.ARRAY),
                                *revisionResponseFields("data.revisions[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `할 일 수정의 충돌과 없음을 구분해 응답한다`() {
        every { updateTask(any()) } throws ProjectKnowledgeConflictException()
        performUpdate(validUpdateRequest()).andDocumentError(
            409,
            "PROJECT_KNOWLEDGE_CONFLICT",
            "updateProjectTask_ProjectKnowledgeConflictException",
            "할 일 수정",
            updateDescription,
            "UpdateProjectTaskRequest",
            taskPathParameters(),
            updateRequestFields(),
        )

        every { updateTask(any()) } throws ProjectKnowledgeItemNotFoundException()
        performUpdate(validUpdateRequest()).andDocumentError(
            404,
            "NOT_FOUND",
            "updateProjectTask_ProjectKnowledgeItemNotFoundException",
            "할 일 수정",
            updateDescription,
            "UpdateProjectTaskRequest",
            taskPathParameters(),
            updateRequestFields(),
        )

        every { getRevisions(any(), any(), any(), any()) } throws ProjectKnowledgeItemNotFoundException()
        mockMvc.perform(get("$task/revisions", workspace, project, taskId).accept(MediaType.APPLICATION_JSON))
            .andDocumentError(
                404,
                "NOT_FOUND",
                "getProjectTaskRevisions_ProjectKnowledgeItemNotFoundException",
                "할 일 이력 조회",
                revisionsDescription,
                pathParameters = taskPathParameters(),
            )
    }

    @Test
    @WithMockMember
    fun `할 일 본문이 유효하지 않으면 잘못된 요청을 응답한다`() {
        performCreate("""{"content":" ","assignee":null,"due":null}""").andDocumentError(
            400,
            "BAD_REQUEST",
            "createProjectTask_BadRequest",
            "할 일 생성",
            createDescription,
            "CreateProjectTaskRequest",
            projectPathParameters(),
            createRequestFields(),
        )

        performUpdate(
            """{"revision":1,"content":"배포 체크리스트를 만든다","taskStatus":"OPEN",""" +
                """"assignee":{"type":"SPEAKER_LABEL","label":"S1"},"due":null}""",
        ).andDocumentError(
            400,
            "BAD_REQUEST",
            "updateProjectTask_BadRequest",
            "할 일 수정",
            updateDescription,
            "UpdateProjectTaskRequest",
            taskPathParameters(),
            updateRequestFields(),
        )
    }

    private fun performCreate(content: String): ResultActions = mockMvc.perform(
        post(tasks, workspace, project)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun performUpdate(content: String): ResultActions = mockMvc.perform(
        put(task, workspace, project, taskId)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(content),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        description: String,
        requestSchema: String? = null,
        pathParameters: List<ParameterDescriptor> = emptyList(),
        requestFields: List<FieldDescriptor> = emptyList(),
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = taskResource(summary, description, requestSchema, "AppErrorResponse"),
                snippets = buildList<Snippet> {
                    if (pathParameters.isNotEmpty()) add(pathParameters(*pathParameters.toTypedArray()))
                    if (requestFields.isNotEmpty()) add(requestFields(*requestFields.toTypedArray()))
                    add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
                }.toTypedArray(),
            ),
        )

    private fun taskResource(
        summary: String,
        description: String,
        requestSchema: String? = null,
        responseSchema: String? = null,
    ) = resourceDetails()
        .tag("Projects")
        .summary(summary)
        .description(description)
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema?.let { responseSchema(Schema(it)) }
        }

    private fun createRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("content")
            .description("할 일 내용")
            .docsField(JsonFieldType.STRING, example = "배포 체크리스트를 만든다", minLength = 1),
        *assigneeFields(
            "assignee",
            "할 일 담당. 사람 {type: USER|GUEST, id} 만 고릅니다. 없으면 null",
            request = true,
            keys = listOf("id"),
        ),
        dueField("due", request = true),
    )

    private fun updateRequestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("revision")
            .description("읽은 할 일 판. 그 사이 판이 올랐으면 409")
            .docsField(JsonFieldType.NUMBER, example = 1, format = "int64", minimum = 1),
        fieldWithPath("content")
            .description("할 일 내용")
            .docsField(JsonFieldType.STRING, example = "배포 체크리스트를 만든다", minLength = 1),
        taskStatusField("taskStatus"),
        *assigneeFields(
            "assignee",
            "할 일 담당. 사람은 {type, id}, 읽은 회의 라벨을 유지하려면 {type: SPEAKER_LABEL, noteId, label}. 없으면 null",
            request = true,
            keys = listOf("id", "noteId", "label"),
        ),
        dueField("due", request = true),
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
            member,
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
        fieldWithPath("$prefix.connection")
            .description("외부 에이전트(EXTERNAL_AGENT)가 바꾼 판이면 그 연결. 그 밖의 판이거나 연결 행이 없으면 null")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        tsidField(
            "$prefix.connection.delegationId",
            "연결의 13자리 TSID",
            DELEGATION_ID,
            optional = true,
            contractRequired = true,
        ),
        connectionNameField("$prefix.connection.name"),
    )

    /** 연결 이름은 연결을 만든 사람이 붙인다(OAuth 는 등록 클라이언트 이름). 회수된 연결도 이름이 나온다. */
    private fun connectionNameField(path: String): FieldDescriptor = fieldWithPath(path)
        .description("연결을 만든 사람이 붙인 이름. 회수된 연결도 나온다")
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
            example = CONNECTION_NAME,
            minLength = 1,
            maxLength = 50,
        )

    private fun workspaceTaskParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("status").description("이 상태만. 보내지 않으면 모든 상태")
            .docsParameter(
                optional = true,
                example = "OPEN",
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
            ),
        parameterWithName("assigneeUserId")
            .description("조회 시점에 푼 담당이 이 계정인 할 일만(저장된 계정 담당과, 이 계정으로 풀리는 회의 라벨 담당). 보내지 않으면 모두")
            .docsParameter(optional = true, example = member, pattern = DocsFixtures.TSID_PATTERN),
        parameterWithName("projectId").description("이 프로젝트의 할 일만. 보내지 않으면 모든 프로젝트")
            .docsParameter(optional = true, example = project, pattern = DocsFixtures.TSID_PATTERN),
        parameterWithName("limit")
            .description("한 쪽 크기. 보내지 않으면 쪽으로 끊지 않고 커서 뒤(커서도 없으면 처음부터)의 전건을 돌려준다")
            .docsParameter(optional = true, example = 20, minimum = 1, maximum = 100),
        parameterWithName("afterDue")
            .description(
                "이어 읽기 커서의 기한. 응답의 nextDue 를 그대로 보낸다. 커서 행에 기한이 없었으면(nextDue 가 null) " +
                    "보내지 않는다. afterTaskId 없이 보내면 무시한다",
            )
            .docsParameter(optional = true, example = "2026-09-18", format = "date"),
        parameterWithName("afterTaskId")
            .description("커서의 짝. 정렬 축에서 이 행보다 뒤부터. 응답의 nextTaskId 를 그대로 보낸다")
            .docsParameter(optional = true, example = taskId, pattern = DocsFixtures.TSID_PATTERN),
    )

    private fun workspaceTaskPagingFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.totalCount")
            .description("쪽·커서와 무관한 현재 거르기(status 포함)의 전체 수")
            .docsField(JsonFieldType.NUMBER, example = 57, format = "int64", minimum = 0),
        fieldWithPath("data.counts").description("status 만 뺀 거르기의 상태별 전체 수")
            .docsField(JsonFieldType.OBJECT),
        fieldWithPath("data.counts.open").description("진행 중인 할 일 수")
            .docsField(JsonFieldType.NUMBER, example = 57, format = "int64", minimum = 0),
        fieldWithPath("data.counts.completed").description("완료한 할 일 수")
            .docsField(JsonFieldType.NUMBER, example = 12, format = "int64", minimum = 0),
        fieldWithPath("data.counts.cancelled").description("취소한 할 일 수")
            .docsField(JsonFieldType.NUMBER, example = 3, format = "int64", minimum = 0),
        fieldWithPath("data.hasMore").description("뒤에 더 있는지. limit 을 보내지 않았으면 항상 false")
            .docsField(JsonFieldType.BOOLEAN, example = false),
        dueField("data.nextDue", "다음 요청의 afterDue. 마지막 행에 기한이 없거나 hasMore 가 false 면 null"),
        tsidField(
            "data.nextTaskId",
            "다음 요청의 afterTaskId. hasMore 가 false 면 null",
            taskId,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
    )

    private fun taskStatusField(path: String) = fieldWithPath(path)
        .description("할 일 상태. 삭제 대신 CANCELLED 로 둔다")
        .docsField(
            JsonFieldType.STRING,
            example = "OPEN",
            enumValues = KnowledgeTaskStatus.entries.map { it.name },
        )

    private fun projectPathParameters() = listOf(
        tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", workspace),
        tsidParameter("projectId", "프로젝트의 13자리 TSID", project),
    )

    private fun taskPathParameters() = projectPathParameters() +
        tsidParameter("taskId", "할 일의 13자리 TSID", taskId)

    private fun taskResult() = ProjectTaskResult(
        taskId,
        DocsFixtures.PROJECT_ID,
        DocsFixtures.PROJECT_NAME,
        1,
        "배포 체크리스트를 만든다",
        KnowledgeTaskStatus.OPEN,
        ResolvedAssignee.Person(AssigneeType.USER, member, "민수", ASSIGNEE_IMAGE),
        due,
    )

    private fun createCommand() =
        CreateProjectTaskCommand(member, workspace, project, "배포 체크리스트를 만든다", Assignee.user(member), due)

    private fun updateCommand() = UpdateProjectTaskCommand(
        member,
        workspace,
        project,
        taskId,
        1,
        "배포 체크리스트를 만든다",
        KnowledgeTaskStatus.COMPLETED,
        Assignee.user(member),
        due,
    )

    private fun validCreateRequest() =
        """{"content":"배포 체크리스트를 만든다","assignee":{"type":"USER","id":"$member"},"due":"2026-09-18"}"""

    private fun validUpdateRequest() = """{"revision":1,"content":"배포 체크리스트를 만든다","taskStatus":"COMPLETED",""" +
        """"assignee":{"type":"USER","id":"$member"},"due":"2026-09-18"}"""

    private companion object {
        const val DELEGATION_ID = "0HZX2K7M9Q4BD"
        const val CONNECTION_NAME = "노트북의 Claude Code"
    }
}
