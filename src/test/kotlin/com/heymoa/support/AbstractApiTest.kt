package com.heymoa.support

import com.heymoa.auth.application.TokenProvider
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.support.mockserver.MockServerInitializer
import com.heymoa.support.mockserver.MockServerResetExtension
import com.heymoa.support.postgres.PostgresContainerInitializer
import com.heymoa.support.postgres.PostgresDataCleanupExtension
import com.heymoa.support.postgres.TranscriptAnalysisPublishDrainExtension
import com.heymoa.support.soniox.MockSonioxInitializer
import com.heymoa.support.soniox.MockSonioxResetExtension
import com.heymoa.support.sqs.DirectMessageProducerConfig
import com.heymoa.support.valkey.ValkeyContainerInitializer
import com.heymoa.support.valkey.ValkeyDataCleanupExtension
import com.heymoa.user.domain.User
import io.restassured.RestAssured
import io.restassured.builder.RequestSpecBuilder
import io.restassured.builder.ResponseSpecBuilder
import io.restassured.filter.log.LogDetail
import io.restassured.http.ContentType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.TestConstructor

/** 애노테이션은 [AbstractIntegrationTest] 에만 둔다 — 여기 하나라도 더하면 컨텍스트가 갈라진다. */
abstract class AbstractApiTest : AbstractIntegrationTest() {
    @LocalServerPort
    var port: Int = 0

    /**
     * 인증은 여기 한 벌만 둔다. 예전에는 API 5개가 `accessToken`/`cookieName`을 각자 정의해 열 벌이
     * 흩어져 있었고(`TranscriptionSessionControllerApiTest`만 이름이 `token`이었다), 인증이 필요한
     * 새 테스트마다 생성자에 `TokenProvider`·`AuthProperties`를 다시 받아야 했다.
     *
     * 생성자가 아니라 `@Autowired` 필드인 이유는 **애노테이션을 건드리지 않기 위해서**다 —
     * 이 클래스의 애노테이션이 바뀌면 Spring 컨텍스트 캐시 키가 갈라져 컨텍스트가 한 벌 더 뜬다.
     */
    @Autowired
    private lateinit var tokenProvider: TokenProvider

    @Autowired
    private lateinit var authProperties: AuthProperties

    protected fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    protected fun cookieName(): String = authProperties.accessToken.cookie.name

    @BeforeEach
    fun beforeEach() {
        // RequestSpecBuilder가 이전 전역 spec의 로그 필터를 물려받지 않도록 초기화합니다.
        RestAssured.reset()
        RestAssured.requestSpecification = RequestSpecBuilder()
            .setContentType(ContentType.JSON)
            .setPort(port)
            .log(LogDetail.ALL)
            .build()
        RestAssured.responseSpecification = ResponseSpecBuilder()
            .log(LogDetail.ALL)
            .build()
    }
}
