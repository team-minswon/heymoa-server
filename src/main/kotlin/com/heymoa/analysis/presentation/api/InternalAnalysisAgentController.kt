package com.heymoa.analysis.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.AgentRead
import com.heymoa.agentchat.presentation.api.ApprovedAgentWrite
import com.heymoa.agentchat.presentation.api.dto.AgentBatchPatchResponse
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.analysis.application.AddMeetingReviewItemHandler
import com.heymoa.analysis.application.BatchPatchMeetingReviewItemsService
import com.heymoa.analysis.application.GetMeetingAnalysisFlowService
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewSummaryService
import com.heymoa.analysis.application.GetNoteTidyStatusService
import com.heymoa.analysis.application.PatchMeetingReviewItemHandler
import com.heymoa.analysis.presentation.api.dto.AgentAddMeetingReviewItemRequest
import com.heymoa.analysis.presentation.api.dto.AgentPatchMeetingReviewItemsRequest
import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisFlowResponse
import com.heymoa.analysis.presentation.api.dto.MeetingReviewResponse
import com.heymoa.analysis.presentation.api.dto.MeetingReviewSummaryResponse
import com.heymoa.analysis.presentation.api.dto.NoteTidyStatusResponse
import com.heymoa.analysis.presentation.api.dto.PatchMeetingReviewItemRequest
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 앱 안 에이전트가 사용자 이름으로 읽는 회의 검토와 분석 흐름, 쓰는 검토 항목입니다. 공개 경로를 거울로 옮겼습니다.
 * 항목 추가는 판 없이 잠근 시점의 판으로 더하고, 항목 수정은 판 대신 바뀌기 전 값을 받아 바꾼 필드만 덮어씁니다.
 */
@AgentApi
@RestController
class InternalAnalysisAgentController(
    private val getReview: GetMeetingReviewService,
    private val getSummary: GetMeetingReviewSummaryService,
    private val getFlow: GetMeetingAnalysisFlowService,
    private val getTidyStatus: GetNoteTidyStatusService,
    private val assembler: MeetingReviewResponseAssembler,
    private val addItem: AddMeetingReviewItemHandler,
    private val patchItem: PatchMeetingReviewItemHandler,
    private val patchItems: BatchPatchMeetingReviewItemsService,
) {
    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/meeting-review")
    fun getMeetingReview(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> {
        val snapshot = getReview(requestedBy, noteId)
        return ResponseEntity.ok(AppResponse.success(assembler.assemble(noteId, snapshot)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/meeting-review/summary")
    fun getMeetingReviewSummary(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<MeetingReviewSummaryResponse>> {
        val summary = getSummary(requestedBy, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingReviewSummaryResponse.from(noteId, summary)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/analyses/flow")
    fun getAnalysisFlow(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<MeetingAnalysisFlowResponse>> {
        val flow = getFlow(requestedBy, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingAnalysisFlowResponse.from(noteId, flow)))
    }

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/notes/{noteId}/tidy-status")
    fun getNoteTidyStatus(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<NoteTidyStatusResponse>> {
        val status = getTidyStatus(requestedBy, noteId)
        return ResponseEntity.ok(AppResponse.success(NoteTidyStatusResponse.from(noteId, status)))
    }

    /** 판 없이 검토를 잠근 시점의 판으로 더합니다. 응답의 `target` 은 새 항목입니다. */
    @ApprovedAgentWrite(AgentWriteOperation.REVIEW_ITEM_CREATE, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @PostMapping("/internal/v1/notes/{noteId}/meeting-review/items")
    fun createMeetingReviewItem(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: AgentAddMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<MeetingReviewResponse>>> {
        val added = addItem(request.toCommand(requestedBy, noteId))
        val response = AgentWriteResponse.of(
            assembler.assemble(noteId, added.snapshot),
            AgentWriteTargetKind.REVIEW_ITEM,
            added.itemId,
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.REVIEW_ITEM_UPDATE, scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @PatchMapping("/internal/v1/notes/{noteId}/meeting-review/items/{itemId}")
    fun updateMeetingReviewItem(
        @PathVariable noteId: String,
        @PathVariable itemId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: PatchMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<MeetingReviewResponse>>> {
        val patched = patchItem(request.toCommand(requestedBy, noteId, itemId))
        val response = AgentWriteResponse.patched(
            assembler.assemble(noteId, patched.result),
            AgentWriteTargetKind.REVIEW_ITEM,
            itemId,
            patched.overwritten,
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    /**
     * 한 노트의 검토 항목 여럿을 한 트랜잭션에서 바꾼 필드만 덮는다. 한 항목이라도 거절되면 아무 항목도 바뀌지 않는다.
     * `target` 은 검토, `items` 는 항목마다 덮은 필드다.
     */
    @ApprovedAgentWrite(
        AgentWriteOperation.REVIEW_ITEMS_BATCH_UPDATE,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PatchMapping("/internal/v1/notes/{noteId}/meeting-review/items/batch")
    fun updateMeetingReviewItems(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: AgentPatchMeetingReviewItemsRequest,
    ): ResponseEntity<AppResponse<AgentBatchPatchResponse<MeetingReviewResponse>>> {
        val patched = patchItems(requestedBy, noteId, request.toCommands(requestedBy, noteId))
        val response = AgentBatchPatchResponse(
            assembler.assemble(noteId, patched.last().result),
            AgentWriteResponse.Target(AgentWriteTargetKind.MEETING_REVIEW, noteId),
            request.items.zip(patched) { item, result ->
                AgentBatchPatchResponse.PatchedItem(
                    AgentWriteResponse.Target(AgentWriteTargetKind.REVIEW_ITEM, item.itemId),
                    result.overwritten,
                )
            },
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
