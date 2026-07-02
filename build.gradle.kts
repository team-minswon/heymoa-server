plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"

    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.epages.restdocs-api-spec") version "0.19.4"

    id("com.google.devtools.ksp") version "2.3.9"
    id("com.diffplug.spotless") version "8.7.0"
}

group = "com.realillust"
version = "0.0.1-SNAPSHOT"
description = "realillust"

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
val restdocsApiSpecVersion = "0.19.4"
val kotestVersion = "6.1.3"
val mockkVersion = "1.14.9"
val springMockkVersion = "4.0.2"
val ktlintVersion = "1.8.0"

dependencies {
    // spring
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // db
    runtimeOnly("com.h2database:h2")
    runtimeOnly("org.postgresql:postgresql")

    // metrics
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    // cache
    implementation("com.github.ben-manes.caffeine:caffeine")

    // querydsl
    implementation("io.github.openfeign.querydsl:querydsl-jpa:$querydslVersion")
    ksp("io.github.openfeign.querydsl:querydsl-ksp-codegen:$querydslVersion")

    // security
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // flyway
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")

    // testcontainers
    testImplementation("org.testcontainers:testcontainers-postgresql:$testcontainersVersion")

    // restassured
    testImplementation("io.rest-assured:rest-assured:$restassuredVersion")
    testImplementation("io.rest-assured:kotlin-extensions:$restassuredVersion")

    // restdocs
    testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
    testImplementation("com.epages:restdocs-api-spec-mockmvc:$restdocsApiSpecVersion")

    // kotest, mockk, springMockk
    testImplementation("io.kotest:kotest-runner-junit5:$kotestVersion")
    testImplementation("io.kotest:kotest-assertions-core:$kotestVersion")
    testImplementation("io.kotest:kotest-extensions-spring:$kotestVersion")
    testImplementation("io.mockk:mockk:$mockkVersion")
    testImplementation("com.ninja-squad:springmockk:$springMockkVersion")

    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("net.logstash.logback:logstash-logback-encoder:9.0")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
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

openapi3 {
    setServer("http://localhost:8080")
    title = "RealIllust API"
    description = "RealIllust API Documentation"
    version = project.version.toString()
    format = "yaml"
    outputDirectory = "build/api-spec"
    outputFileNamePrefix = "openapi3"
}

val copyOpenApiSpecToBuildResources by tasks.registering(Copy::class) {
    dependsOn(tasks.named("openapi3"))
    from(layout.buildDirectory.file("api-spec/openapi3.yaml"))
    into(layout.buildDirectory.dir("resources/main/static/api-docs"))
    filter { line ->
        if (line.contains("operationId:")) {
            val indent = line.takeWhile { it.isWhitespace() }
            val originalId = line.substringAfter("operationId:").trim()
            val resolvedId = originalId.substringBefore("--")
            "${indent}operationId: $resolvedId"
        } else {
            line
        }
    }
    doLast {
        val specFile = layout.buildDirectory.file("resources/main/static/api-docs/openapi3.yaml").get().asFile
        if (specFile.exists()) {
            val content = specFile.readText()
            var updated = content.replace(
                "components:",
                """
components:
  securitySchemes:
    ApiKeyAuth:
      type: apiKey
      name: Authorization
      in: header
    CookieAuth:
      type: apiKey
      name: access_token
      in: cookie
                """.trimIndent(),
            )

            val lines = updated.split("\n")
            val newLines = mutableListOf<String>()
            var currentPath = ""

            for (line in lines) {
                newLines.add(line)
                val trimmed = line.trim()
                if (trimmed.startsWith("/") && trimmed.endsWith(":")) {
                    currentPath = trimmed.substringBefore(":")
                }

                if ((trimmed == "get:" || trimmed == "post:" || trimmed == "patch:" || trimmed == "delete:") &&
                    currentPath.isNotEmpty()
                ) {
                    val indent = line.takeWhile { it.isWhitespace() }
                    val methodIndent = indent + "  "

                    if (!currentPath.contains("/v1/auth/oauth2")) {
                        newLines.add("$methodIndent" + "security:")
                        if (currentPath.contains("/v1/analyses")) {
                            newLines.add("$methodIndent" + "- ApiKeyAuth: []")
                        } else {
                            newLines.add("$methodIndent" + "- CookieAuth: []")
                        }
                    }
                }
            }
            specFile.writeText(newLines.joinToString("\n"))
        }
    }
}

tasks.bootJar {
    dependsOn(copyOpenApiSpecToBuildResources)
}

tasks.named("bootRun") {
    dependsOn(copyOpenApiSpecToBuildResources)
}

tasks.named("resolveMainClassName") {
    dependsOn(copyOpenApiSpecToBuildResources)
}

tasks.withType<Test> {
    useJUnitPlatform()
}
