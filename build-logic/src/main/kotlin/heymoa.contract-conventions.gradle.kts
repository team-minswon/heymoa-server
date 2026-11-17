// 모듈의 build/api-spec/openapi3.yml 과 build/generated-snippets 경로를 루트 복사가 읽으니 바꾸지 않는다.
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
    // `openapi3` 의 finalizer 이지만, 이 산출물을 읽는 다른 모듈(루트 복사)이 둘을 함께 의존해도 순서가 뒤집히지 않게 한다
    mustRunAfter(tasks.matching { it.name == "openapi3" })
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
