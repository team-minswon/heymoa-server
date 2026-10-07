// 계약 산출물(REST openapi3.yml)을 만드는 모듈과 집계 지점에 붙는 규약: 스니펫 → 생성 → 정규화.
// 경로와 이름은 바꾸지 않는다 — `build/api-spec/openapi3.yml`, 스니펫은 `build/generated-snippets`.
plugins {
    id("heymoa.kotlin-conventions")
    id("com.epages.restdocs-api-spec")
}

openapi3 {
    setServer("/")
    title = "Heymoa API"
    description = "Heymoa 서버 REST API"
    version = "1.0.0"
    format = "yaml"
    outputDirectory = "build/api-spec"
    outputFileNamePrefix = "openapi3"
    snippetsDirectory = "build/generated-snippets"
}

val normalizeOpenApi3 by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Normalize generated OpenAPI 3 YAML into the final contract"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.heymoa.support.docs.OpenApi3Normalizer"
    args(
        layout.buildDirectory.file("api-spec/openapi3.yaml").get().asFile.absolutePath,
        layout.buildDirectory.dir("generated-snippets").get().asFile.absolutePath,
        layout.buildDirectory.file("api-spec/openapi3.yml").get().asFile.absolutePath,
    )
}

tasks.matching { it.name == "openapi3" }.configureEach {
    finalizedBy(normalizeOpenApi3)
}
