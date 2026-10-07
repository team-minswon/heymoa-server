package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.ResolveAgentScreenService
import com.heymoa.agentdelegation.application.dto.AgentScreen
import com.heymoa.agentdelegation.application.dto.AgentScreenRequest
import com.heymoa.agentdelegation.application.dto.AgentScreenResult
import com.heymoa.note.domain.MeetingStatus
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.util.UriComponentsBuilder

/**
 * 사람을 HeyMoa 화면 앞으로 데려오는 도구. **주소만 돌려주고 아무것도 열거나 바꾸지 않는다** — 회의 시작도 노트를 만들지
 * 않는다. 화면에 도착한 뒤의 행동은 사람이 화면에서 한다.
 *
 * 주소 모양은 web 이 받는 것과 맞춘다(APP-802). 새 회의와 근거 발화 주소는 그 이슈가 받기 시작한다.
 */
@Configuration
class ScreenTools(private val tools: McpToolFactory, @Value("\${app.web.base-url}") private val webBaseUrl: String) {
    @Bean
    fun openScreenTool(resolveScreen: ResolveAgentScreenService): SyncToolSpecification = tools.readTool(
        name = "open_screen",
        title = "HeyMoa 화면 주소",
        description = "사용자를 HeyMoa 화면으로 데려갈 주소를 돌려줍니다. 아무것도 열거나 바꾸지 않습니다 — 받은 주소를 사용자에게 " +
            "보여 주면 사용자가 열고 화면에서 직접 시작합니다. screen 은 NEW_MEETING(projectId: 회의 준비·녹음 동의, 노트는 " +
            "사용자가 시작해야 생김) · LIVE_MEETING(meetingId: 진행 중인 회의) · EVIDENCE(meetingId·evidenceId: 근거 발화 위치) · " +
            "REVIEW(meetingId: 끝난 회의의 최종 검토). 지금 열 수 없는 화면이면 이유를 돌려줍니다.",
        inputSchema = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "screen" to mapOf("type" to "string", "enum" to AgentScreen.entries.map { it.name }),
                "projectId" to ID,
                "meetingId" to ID,
                "evidenceId" to ID,
            ),
            "required" to listOf("screen"),
            "additionalProperties" to false,
        ),
    ) { delegation, args ->
        val screen = AgentScreen.valueOf(args["screen"] as String)
        val missing = REQUIRED.getValue(screen).filter { args[it] == null }
        if (missing.isNotEmpty()) {
            return@readTool ToolOutput.refused(
                "screen=$screen 에는 ${missing.joinToString("·")} 가 필요합니다.",
            )
        }
        val request = AgentScreenRequest(
            screen,
            args["projectId"] as String?,
            args["meetingId"] as String?,
            args["evidenceId"] as String?,
        )
        when (val result = resolveScreen(delegation.userId, delegation.workspaceId, request)) {
            is AgentScreenResult.Unavailable -> ToolOutput.refused(unavailable(screen, result.meetingStatus))

            is AgentScreenResult.Ready -> ToolOutput(
                mapOf(
                    "screen" to screen.name,
                    "url" to url(delegation.workspaceId, screen, result),
                    "notice" to "이 주소를 사용자에게 보여 주세요. 이 도구는 아무것도 열거나 바꾸지 않았습니다.",
                ),
                resultCount = 1,
            )
        }
    }

    private fun url(workspaceId: String, screen: AgentScreen, target: AgentScreenResult.Ready): String {
        val builder = UriComponentsBuilder.fromUriString(webBaseUrl).pathSegment("w", workspaceId, "notes")
        when (screen) {
            AgentScreen.NEW_MEETING -> builder.pathSegment("new").queryParam("projectId", target.projectId)

            AgentScreen.LIVE_MEETING -> builder.pathSegment(requireNotNull(target.meetingId))

            AgentScreen.EVIDENCE ->
                builder.pathSegment(requireNotNull(target.meetingId)).queryParam("tab", "transcript")
                    .queryParam("segment", target.evidenceId)

            AgentScreen.REVIEW -> builder.pathSegment(requireNotNull(target.meetingId)).queryParam("tab", "summary")
        }
        return builder.encode().toUriString()
    }

    private fun unavailable(screen: AgentScreen, status: MeetingStatus): String = when (screen) {
        AgentScreen.LIVE_MEETING ->
            if (status == MeetingStatus.ENDED) {
                "이 회의는 끝났습니다. 진행 중인 회의 화면은 열 수 없고, 최종 검토(REVIEW)는 열 수 있습니다."
            } else {
                "이 회의는 아직 시작하지 않았습니다. 시작은 사용자가 회의 화면에서 합니다."
            }

        else -> "이 회의는 아직 끝나지 않았습니다. 최종 검토는 회의가 끝난 뒤에 열 수 있습니다."
    }

    private companion object {
        val ID = mapOf("type" to "string", "minLength" to 13, "maxLength" to 13)

        val REQUIRED = mapOf(
            AgentScreen.NEW_MEETING to listOf("projectId"),
            AgentScreen.LIVE_MEETING to listOf("meetingId"),
            AgentScreen.EVIDENCE to listOf("meetingId", "evidenceId"),
            AgentScreen.REVIEW to listOf("meetingId"),
        )
    }
}
