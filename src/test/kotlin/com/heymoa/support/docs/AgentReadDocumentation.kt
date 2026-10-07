package com.heymoa.support.docs

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.restdocs.snippet.Snippet

/** 에이전트용 내부 읽기 경로가 공통으로 받는 쿼리 파라미터 `requestedBy`·`turnId`. */
fun agentReadQueryParameters(): Snippet = queryParameters(
    tsidParameter("requestedBy", "에이전트가 대신 읽는 사용자(채팅 소유자)의 13자리 TSID", DocsFixtures.MEMBER_ID),
    tsidParameter("turnId", "읽는 중인 살아 있는 채팅 턴의 13자리 TSID", DocsFixtures.AGENT_TURN_ID),
)

fun agentReadResource(summary: String, description: String, responseSchema: String): ResourceSnippetDetails =
    resourceDetails()
        .tag("AgentRead")
        .summary(summary)
        .description(
            "$description 앱 안 에이전트(heymoa-ai)가 부르며 X-Internal-Token 이 필요하다. " +
                "`turnId` 의 턴이 살아 있고 소유자가 `requestedBy` 이며 그 사람이 워크스페이스 멤버일 때만 읽는다. " +
                "그 턴에 노트·프로젝트 카드를 붙였으면 대상이 카드 범위 밖일 때 403 AGENT_SCOPE_DENIED 다(목록·검색은 범위로 좁힌다).",
        )
        .responseSchema(Schema(responseSchema))

const val AGENT_TOKEN_HEADER = "X-Internal-Token"

/** application-test.yml 의 internal-api.token — 필터가 실제로 대조한다. */
const val AGENT_TOKEN = "test-internal-token"
