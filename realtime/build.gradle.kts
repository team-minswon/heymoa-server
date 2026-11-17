plugins {
    id("heymoa.kotlin-conventions")
    `java-test-fixtures`
}

dependencies {
    implementation(project(":core"))
    implementation(libs.hypersistence.tsid)
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("tools.jackson.core:jackson-databind")
    implementation("io.micrometer:micrometer-core")
    implementation("com.fasterxml.jackson.core:jackson-annotations")
    implementation(platform(libs.aws.sdk.bom))
    implementation("software.amazon.awssdk:ecs")
    implementation("software.amazon.awssdk:elasticloadbalancingv2")
}

dependencies {
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-test")
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-websocket")
    testFixturesImplementation("tools.jackson.core:jackson-databind")
    testFixturesImplementation("tools.jackson.module:jackson-module-kotlin")
    testFixturesImplementation(libs.mockwebserver)
}

dependencies {
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testImplementation(libs.mockwebserver)
    testImplementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    testImplementation("software.amazon.awssdk:s3")
    testImplementation(testFixtures(project(":core")))
}

// 계약 시험이 루트 asyncapi.yml 을 읽는다. 입력으로 선언하지 않으면 계약만 고쳤을 때 :realtime:test 가 UP-TO-DATE 로 건너뛴다.
tasks.test {
    inputs.file(rootProject.file("asyncapi.yml")).withPropertyName("asyncApiContract")
}
