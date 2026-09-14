plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"

    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"

    id("com.google.devtools.ksp") version "2.3.9"
    id("com.diffplug.spotless") version "8.7.0"
    id("com.epages.restdocs-api-spec") version "0.19.4"
    id("org.jetbrains.kotlinx.kover") version "0.9.9"
}

group = "com.heymoa"
version = "0.0.1-SNAPSHOT"
description = "heymoa"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

val querydslVersion = "7.3.0"
val testcontainersVersion = "2.0.5"
val restassuredVersion = "5.5.7"
val kotestVersion = "6.1.3"
val mockkVersion = "1.14.9"
val springMockkVersion = "4.0.2"
val ktlintVersion = "1.8.0"
val hypersistenceUtilsVersion = "3.15.4"
val restdocsApiSpecVersion = "0.19.4"
val mockWebServerVersion = "4.12.0"
val awsSdkVersion = "2.31.24"
val jsonCanonicalizationVersion = "1.1"

dependencies {
    // spring
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // db
    runtimeOnly("com.h2database:h2")
    runtimeOnly("org.postgresql:postgresql")
    implementation("io.hypersistence:hypersistence-utils-hibernate-63:$hypersistenceUtilsVersion")

    // querydsl
    implementation("io.github.openfeign.querydsl:querydsl-jpa:$querydslVersion")
    ksp("io.github.openfeign.querydsl:querydsl-ksp-codegen:$querydslVersion")

    // security
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // flyway
    implementation(platform("software.amazon.awssdk:bom:$awsSdkVersion"))
    implementation("software.amazon.awssdk:sesv2")
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sqs")

    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")

    // testcontainers
    testImplementation("org.testcontainers:testcontainers-postgresql:$testcontainersVersion")

    // restassured
    testImplementation("io.rest-assured:rest-assured:$restassuredVersion")
    testImplementation("io.rest-assured:kotlin-extensions:$restassuredVersion")

    // kotest, mockk, springMockk
    testImplementation("io.kotest:kotest-runner-junit5:$kotestVersion")
    testImplementation("io.kotest:kotest-assertions-core:$kotestVersion")
    testImplementation("io.kotest:kotest-extensions-spring:$kotestVersion")
    testImplementation("io.mockk:mockk:$mockkVersion")
    testImplementation("com.ninja-squad:springmockk:$springMockkVersion")

    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("io.github.erdtman:java-json-canonicalization:$jsonCanonicalizationVersion")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
    testImplementation("com.epages:restdocs-api-spec-mockmvc:$restdocsApiSpecVersion")
    testImplementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")
    testImplementation("com.squareup.okhttp3:mockwebserver:$mockWebServerVersion")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(ktlintVersion)
    }

    kotlinGradle {
        target("*.gradle.kts")
        ktlint(ktlintVersion)
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()

    // **기본값은 머신 메모리의 1/4 이다.** 이 스위트는 Spring 컨텍스트를 여러 벌 캐시하고
    // 그것들이 JVM 이 끝날 때까지 안 닫히므로, 클래스패스가 조금만 늘어도 컨텍스트를 하나 더
    // 만들다 OutOfMemoryError 로 죽는다. 러너마다 메모리가 달라 고정값 대신 비율로 준다.
    jvmArgs("-XX:MaxRAMPercentage=50")

    // WebSocket 계약 테스트가 루트 asyncapi.yml을 직접 읽는다. 입력으로 선언하지 않으면
    // 계약만 고쳤을 때 :test가 UP-TO-DATE로 건너뛰어, 정작 필요한 순간에 안 돈다.
    inputs.file(rootProject.file("asyncapi.yml")).withPropertyName("asyncApiContract")
}

kover {
    reports {
        filters {
            excludes {
                // 부트 진입점. 클래스 이름이 `HeymoaApplication*`으로 적혀 있었는데 실제 이름은
                // `com.heymoa.Application`이라 **아무것도 걸러지지 않고 있었다.**
                classes("com.heymoa.Application", "com.heymoa.ApplicationKt")

                // Querydsl KSP 생성물(QNote·QNoteProjection 등). 손으로 쓰지 않는 코드라
                // 커버리지 대상이 아니고, 실측상 미커버 348줄 중 104줄(30%)을 혼자 차지해
                // 숫자를 왜곡했다.
                //
                // `Q*` 글롭을 쓰지 않는다 — 손으로 쓴 `QuerydslConfig`가 같이 걸린다.
                // 생성기가 붙이는 애노테이션이 정확한 기준이다.
                annotatedBy("com.querydsl.core.annotations.Generated")
            }
        }
    }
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
