package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectAnalysisRequestNotFoundException
import com.heymoa.project.application.exception.ProjectAnalysisRequestSupersededException
import org.springframework.stereotype.Service

/**
 * heymoa-ai 가 큐에서 받은 요청 ID 로 보관한 본문을 되받는다. 프로젝트를 지우면 요청 행이 CASCADE 로 같이 사라지므로
 * 요청이 없는 것과 프로젝트가 없는 것이 같은 404 다.
 *
 * 같은 프로젝트·같은 목적에 더 새 요청이 있으면(밀림) 옛 요청도 404 다. 응답은 같고 로그에서 갈리도록 예외만 따로 둔다(APP-832). 요약은 최신 요청의 결과만 인정하므로 옛 요청을
 * 돌리면 LLM 만 한 번 더 돌고 결과는 버려진다. ai 는 이 404 에서 메시지를 버린다.
 */
@Service
class GetProjectAnalysisRequestBodyService(private val requests: ProjectAnalysisRequestRepository) {
    operator fun invoke(requestId: String): String {
        val request = requests.findById(requestId) ?: throw ProjectAnalysisRequestNotFoundException()
        // ponytail: 최신은 앱이 매긴 created_at 순이다. 인스턴스 시계가 요청 간격보다 크게 어긋나면 새 요청이 밀린 것으로
        // 보여 버려진다. 필요해지면 DB 가 매기는 순서로 바꾼다
        if (requests.findLatestByProjectIdAndPurpose(request.projectId, request.purpose)?.id != requestId) {
            throw ProjectAnalysisRequestSupersededException()
        }
        return request.requestBody
    }
}
