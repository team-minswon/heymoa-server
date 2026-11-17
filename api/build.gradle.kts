plugins {
    id("heymoa.kotlin-conventions")
    `java-test-fixtures`
    id("heymoa.contract-conventions")
}

dependencies {
    implementation(project(":core"))
    implementation("org.springframework:spring-jdbc")
    implementation(libs.hypersistence.tsid)
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("tools.jackson.core:jackson-databind")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation(libs.mcp)
    implementation(libs.resilience4j.spring.boot4)
    implementation(platform(libs.aws.sdk.bom))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sesv2")
    implementation(platform(libs.spring.cloud.aws.bom))
    implementation("io.awspring.cloud:spring-cloud-aws-starter-sqs")
    implementation("io.opentelemetry:opentelemetry-api")
}

dependencies {
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.springframework.boot:spring-boot-starter-actuator")
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testImplementation(libs.springmockk)
    testImplementation(libs.mockwebserver)
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation(testFixtures(project(":core")))
    testImplementation("org.springframework.restdocs:spring-restdocs-mockmvc")
    testImplementation(libs.restdocs.api.spec.mockmvc) {
        // 폐기된 `spring-boot-starter-web` 을 버전 없이 물고 온다. 내용물이 `-webmvc` 의 부분집합이라 뺀다고 빠지는 jar 는 없다
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-web")
    }
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
}

tasks.named<ProcessResources>("processTestResources") {
    from(rootProject.layout.projectDirectory.dir("src/main/resources")) {
        include("application.yml", "ValidationMessages*.properties")
    }
}

dependencies {
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-webmvc")
}
