package com.heymoa.support

import com.heymoa.common.presentation.api.response.AppResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 검사 전용 엔드포인트. 소켓 송신 버퍼보다 큰 JSON 을 돌려줘서, 클라이언트가 먼저 닫으면
 * 서버 쪽 쓰기가 반드시 broken pipe 로 실패하게 만든다. 운영 코드에 시험용 경로를 두지 않으려고
 * test 스코프에 둔다 — `@SpringBootTest` 가 `com.heymoa` 를 훑으므로 그대로 뜬다.
 */
@RestController
class LargeJsonController {
    @GetMapping("/v1/test/large-json")
    fun largeJson(): ResponseEntity<AppResponse<List<Int>>> = ResponseEntity.ok(
        AppResponse.success(
            List(1_000_000) {
                it
            },
        ),
    )

    /** JSON 만 받는다. 다른 형식·망가진 multipart 가 어떤 응답이 되는지 보려고 둔다. */
    @PostMapping("/v1/test/echo", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun echo(@RequestBody body: Map<String, String>): ResponseEntity<AppResponse<Map<String, String>>> =
        ResponseEntity.ok(AppResponse.success(body))
}
