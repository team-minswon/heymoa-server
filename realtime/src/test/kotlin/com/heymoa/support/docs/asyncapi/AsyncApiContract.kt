package com.heymoa.support.docs.asyncapi

import com.heymoa.support.RepoLayout
import org.assertj.core.api.Assertions.assertThat
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.kotlinModule
import java.nio.file.Path
import kotlin.io.path.readText

class AsyncApiContract private constructor(private val root: JsonNode) {
    private val objectMapper = JsonMapper()
    private val schemaAssertion = JsonSchemaAssertion(root)

    fun messageExample(messageName: String): JsonNode = message(messageName)
        .path("examples")
        .path(0)
        .path("payload")
        .also { assertThat(it.isMissingNode).isFalse() }

    fun assertJsonMessage(messageName: String, payload: String) {
        val actual = objectMapper.readTree(payload)
        val schema = message(messageName).path("payload")
        schemaAssertion.assertMatches(actual, schema)
    }

    /**
     * binary message의 크기 제약을 **계약에서 읽어** 검사한다.
     *
     * 상한을 인자로 받던 시절에는 DocsTest가 넘긴 리터럴과 `asyncapi.yml`의 `maxLength`가 갈려도
     * 아무것도 깨지지 않았다. 같은 숫자가 두 곳에 있으면 반드시 갈린다.
     */
    fun assertBinaryFrame(messageName: String, frame: ByteArray) {
        val payload = message(messageName).path("payload")
        val minLength = payload.path("minLength").also {
            assertThat(it.isIntegralNumber).describedAs("%s minLength", messageName).isTrue()
        }.asInt()
        val maxLength = payload.path("maxLength").also {
            assertThat(it.isIntegralNumber).describedAs("%s maxLength", messageName).isTrue()
        }.asInt()

        require(frame.size >= minLength) { "$messageName frame은 ${minLength}byte 이상이어야 합니다." }
        require(frame.size % PCM_SAMPLE_BYTES == 0) { "$messageName frame은 짝수 byte여야 합니다." }
        require(frame.size <= maxLength) { "$messageName frame이 최대 크기를 초과했습니다." }
    }

    /** 계약이 선언한 binary 상한. 런타임 상한과 대조하는 쪽에서 쓴다. */
    fun binaryMaxLength(messageName: String): Int = message(messageName).path("payload").path("maxLength").asInt()

    fun assertChannelAddress(channelName: String, expected: String) {
        assertThat(root.at("/channels/$channelName/address").asString()).isEqualTo(expected)
    }

    private fun message(messageName: String): JsonNode = root.at("/components/messages/$messageName")
        .also { assertThat(it.isMissingNode).describedAs("message %s", messageName).isFalse() }

    companion object {
        /** PCM16 한 샘플의 byte 수. 짝수 제약의 근거다. */
        const val PCM_SAMPLE_BYTES = 2

        fun load(path: Path = RepoLayout.current.file("asyncapi.yml").toPath()): AsyncApiContract = AsyncApiContract(
            YAMLMapper.builder().addModule(kotlinModule()).build().readTree(path.readText()),
        )
    }
}
