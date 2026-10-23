package com.heymoa.auth.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.auth.application.WithdrawAccountService
import com.heymoa.auth.application.exception.WithdrawalConfirmationMismatchException
import com.heymoa.shared.application.exception.ReauthRequiredException
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.workspace.application.GetAccountDeletionPlanService
import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.mockk.every
import io.mockk.slot
import io.mockk.verify
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AccountControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getAccountDeletionPlanService: GetAccountDeletionPlanService

    @Autowired
    private lateinit var withdrawAccountService: WithdrawAccountService

    @Test
    @WithMockMember
    fun `탈퇴 처리 목록을 조회한다`() {
        every { getAccountDeletionPlanService(DocsFixtures.MEMBER_ID) } returns listOf(
            AccountDeletionPlanItem(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.WORKSPACE_NAME,
                AccountDeletionAction.TRANSFER_OR_DELETE,
                listOf(
                    WorkspaceMemberProjection(
                        userId = DocsFixtures.OTHER_MEMBER_ID,
                        name = DocsFixtures.MEMBER_NAME,
                        email = DocsFixtures.MEMBER_EMAIL,
                        image = null,
                        role = WorkspaceMemberRole.MEMBER,
                        joinedAt = DocsFixtures.OCCURRED_AT,
                    ),
                ),
            ),
        )

        mockMvc.perform(get("/v1/users/me/deletion-plan").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.workspaces[0].action").value("TRANSFER_OR_DELETE"))
            .andExpect(jsonPath("$.data.workspaces[0].defaultSuccessorUserId").value(DocsFixtures.OTHER_MEMBER_ID))
            .andDo(
                document(
                    identifier = "getDeletionPlan_Success",
                    resourceDetails = planResource().responseSchema(Schema("AccountDeletionPlanResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.workspaces").description("내가 속한 워크스페이스, id 순")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.workspaces[].workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                                fieldWithPath("data.workspaces[].name").description("워크스페이스 이름")
                                    .docsField(JsonFieldType.STRING),
                                fieldWithPath("data.workspaces[].action").description(
                                    "탈퇴하면 하는 일. DELETE 나 혼자라 지운다, LEAVE 다른 관리자가 있거나 멤버라 나간다, " +
                                        "TRANSFER_OR_DELETE 내가 유일한 관리자이고 다른 멤버가 있어 넘기거나 지운다(요청에서 고른다)",
                                ).docsField(
                                    JsonFieldType.STRING,
                                    enumValues = AccountDeletionAction.entries.map {
                                        it.name
                                    },
                                ),
                                fieldWithPath("data.workspaces[].successorCandidates")
                                    .description("TRANSFER_OR_DELETE 일 때 넘겨받을 수 있는 멤버, 가입순. 아니면 빈 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.workspaces[].successorCandidates[].userId",
                                    "멤버 사용자 식별자",
                                    DocsFixtures.OTHER_MEMBER_ID,
                                ),
                                fieldWithPath("data.workspaces[].successorCandidates[].name")
                                    .description("워크스페이스에서 보이는 이름").docsField(JsonFieldType.STRING),
                                fieldWithPath("data.workspaces[].successorCandidates[].email")
                                    .description("이메일").docsField(JsonFieldType.STRING),
                                tsidField(
                                    "data.workspaces[].defaultSuccessorUserId",
                                    "기본으로 고를 사람(가장 오래된 멤버). TRANSFER_OR_DELETE 가 아니면 null",
                                    DocsFixtures.OTHER_MEMBER_ID,
                                    nullable = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `회원 탈퇴를 요청한다`() {
        val command = slot<WithdrawAccountService.Command>()
        every { withdrawAccountService(capture(command)) } returns Unit

        mockMvc.perform(withdrawRequest(BODY))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteAccount_Success",
                    resourceDetails = withdrawResource(),
                    snippets = arrayOf(requestFields(*withdrawFields())),
                ),
            )

        assertThat(command.captured.reauthProof).isEqualTo(PROOF)
        assertThat(command.captured.decisions.getValue(DocsFixtures.WORKSPACE_ID).decision)
            .isEqualTo(WorkspaceWithdrawalDecision.TRANSFER)
        assertThat(command.captured.reasonCode).isEqualTo(AccountDeletionReasonCode.OTHER)
    }

    @Test
    @WithMockMember
    fun `자유 입력이 500자를 넘으면 400 이고 탈퇴하지 않는다`() {
        val body = """{"confirmation":"회원 탈퇴","workspaces":[],"reason":{"code":"OTHER","detail":"${"가".repeat(
            501,
        )}"}}"""

        mockMvc.perform(withdrawRequest(body))
            .andExpect(status().isBadRequest)
            .andDo(withdrawError("deleteAccount_BadRequest"))

        verify(exactly = 0) { withdrawAccountService(any()) }
    }

    @Test
    @WithMockMember
    fun `회원 탈퇴의 핵심 예외`() {
        listOf(
            Triple(WithdrawalConfirmationMismatchException(), 400, "WITHDRAWAL_CONFIRMATION_MISMATCH"),
            Triple(ReauthRequiredException(), 403, "REAUTH_REQUIRED"),
            Triple(DeletionPlanChangedException(), 409, "DELETION_PLAN_CHANGED"),
            Triple(RecordingInProgressException(), 409, "RECORDING_IN_PROGRESS"),
        ).forEach { (exception, code, errorCode) ->
            every { withdrawAccountService(any()) } throws exception

            mockMvc.perform(withdrawRequest(BODY))
                .andExpect(status().`is`(code))
                .andExpect(jsonPath("$.error.code").value(errorCode))
                .andDo(withdrawError("deleteAccount_${exception.javaClass.simpleName}"))
        }
    }

    private fun withdrawRequest(body: String) = delete("/v1/users/me")
        .cookie(Cookie("reauth_proof", PROOF))
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .content(body)

    private fun withdrawError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = withdrawResource().responseSchema(Schema("AppErrorResponse")),
        snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
    )

    private fun withdrawFields() = arrayOf(
        fieldWithPath("confirmation").description("확인 문구. 「회원 탈퇴」와 앞뒤 공백만 걷고 정확히 같아야 한다")
            .docsField(JsonFieldType.STRING, maxLength = 50),
        fieldWithPath("workspaces").description("처리 목록에서 TRANSFER_OR_DELETE 인 워크스페이스마다 하나. 나머지는 서버가 정한 대로 한다")
            .docsField(JsonFieldType.ARRAY, optional = true),
        tsidField("workspaces[].workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("workspaces[].decision").description("TRANSFER 관리자를 넘기고 나간다, DELETE 워크스페이스를 지운다")
            .docsField(JsonFieldType.STRING, enumValues = WorkspaceWithdrawalDecision.entries.map { it.name }),
        tsidField(
            "workspaces[].successorUserId",
            "TRANSFER 일 때 넘겨받을 멤버. 처리 목록의 후보여야 한다",
            DocsFixtures.OTHER_MEMBER_ID,
            optional = true,
            nullable = true,
        ),
        fieldWithPath("reason").description("탈퇴 사유(선택). 사용자와 떼어 통계로만 남는다")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true),
        fieldWithPath("reason.code").description("사유 코드")
            .docsField(JsonFieldType.STRING, enumValues = AccountDeletionReasonCode.entries.map { it.name }),
        fieldWithPath("reason.detail").description("기타 자유 입력(선택, 500자 이하). 로그·분석 도구에 남기지 않는다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                maxLength = AccountDeletionReasonCode.MAX_DETAIL_LENGTH,
            ),
    )

    private fun planResource() = resourceDetails()
        .tag("Account")
        .summary("탈퇴 처리 목록 조회")
        .description("내가 속한 워크스페이스마다 탈퇴하면 무엇을 하는지 지금 상태로 계산해 돌려준다(PRO-69).")

    private fun withdrawResource() = resourceDetails()
        .tag("Account")
        .summary("회원 탈퇴")
        .description(
            "유예 없이 즉시 탈퇴한다(PRO-69). HttpOnly 쿠키 reauth_proof 에 ACCOUNT_DELETION 재로그인 증명(5분·1회)이 있어야 한다. " +
                "서버가 처리 목록을 다시 계산해 보낸 선택과 다르면 409 DELETION_PLAN_CHANGED, 녹음 중이면 409. 성공하면 " +
                "모든 기기의 접근이 끊기고 로그인·증명 쿠키를 지운다.",
        )
        .requestSchema(Schema("DeleteAccountRequest"))

    private companion object {
        const val PROOF = "reauth-proof-example"
        val BODY = """
            {"confirmation":"회원 탈퇴",
             "workspaces":[{"workspaceId":"${DocsFixtures.WORKSPACE_ID}","decision":"TRANSFER","successorUserId":"${DocsFixtures.OTHER_MEMBER_ID}"}],
             "reason":{"code":"OTHER","detail":"직접 적은 사유"}}
        """.trimIndent()
    }
}
