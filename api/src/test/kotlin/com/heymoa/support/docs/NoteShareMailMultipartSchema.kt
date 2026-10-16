package com.heymoa.support.docs

import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.support.docs.OpenApiSchemaBuilders.jsonMapper
import com.heymoa.support.docs.OpenApiSchemaBuilders.refSchema
import tools.jackson.databind.node.ObjectNode

/**
 * 회의록 공유 메일의 `multipart/form-data` 요청 본문을 심습니다.
 *
 * `restdocs-api-spec` 은 multipart 부분(`requestParts`)과 폼 값을 요청 본문 스키마로 옮기지 않아, 그대로 두면 이 operation 에
 * `requestBody` 가 없습니다 — web 이 생성 클라이언트로 부를 수 없습니다. 이 계약에 multipart 경로는 이것 하나라 일반 변환기를
 * 만들지 않고 이 경로만 채웁니다. 상한 숫자는 도메인 상수에서 읽어 서버 검증과 갈리지 않게 합니다.
 */
internal object NoteShareMailMultipartSchema {
    private const val PATH = "/v1/notes/{noteId}/share-mails"
    private const val SCHEMA = "SendNoteShareMailRequest"

    fun normalize(root: ObjectNode) {
        val operation = root.path("paths").path(PATH).path("post") as? ObjectNode ?: return
        (root.path("components").path("schemas") as ObjectNode).set(SCHEMA, schema())
        operation.putObject("requestBody").apply {
            put("required", true)
            putObject("content").putObject("multipart/form-data").apply {
                set("schema", refSchema(SCHEMA))
                putObject("encoding").putObject("file").put("contentType", NoteShareMail.PDF_CONTENT_TYPE)
            }
        }
    }

    private fun schema(): ObjectNode = jsonMapper.createObjectNode().put("type", "object").apply {
        putArray("required").add("file").add("recipients")
        putObject("properties").apply {
            putObject("file").put("type", "string").put("format", "binary").put(
                "description",
                "회의록 PDF. 앞부분이 %PDF- 여야 한다. ${NoteShareMail.MAX_FILE_BYTES}바이트 이하. 파일 이름과 Content-Type 은 읽지 않는다",
            )
            putObject("recipients").put("type", "array").put("minItems", 1).put(
                "description",
                "받는 사람 주소. 값마다 같은 이름으로 반복한다. 워크스페이스 밖 주소도 된다. 대소문자를 가리지 않고 합친 뒤 " +
                    "${NoteShareMail.MAX_RECIPIENTS}명까지",
            ).putObject("items").put("type", "string").put("format", "email")
                .put("maxLength", NoteShareMail.MAX_EMAIL_LENGTH)
            putObject("message").put("type", "string").put("maxLength", NoteShareMail.MAX_MESSAGE_LENGTH)
                .put("description", "보낸 사람이 남기는 말. 본문 틀에 이스케이프돼 들어간다. 앞뒤 공백을 걷고 비면 없는 것으로 본다")
            putObject("include").put("type", "array")
                .put("description", "PDF 에 넣은 붙임. 발송 기록용이며 서버는 PDF 내용을 해석하지 않는다. 값마다 반복한다")
                .putObject("items").put("type", "string").putArray("enum").apply {
                    NoteShareMailInclude.entries.forEach { add(it.name) }
                }
        }
    }
}
