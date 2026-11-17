plugins {
    id("heymoa.kotlin-conventions")
    `java-test-fixtures`
}

dependencies {
    implementation(libs.hypersistence.tsid)
    api("org.springframework:spring-tx")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("io.micrometer:micrometer-core")
    implementation("com.fasterxml.jackson.core:jackson-annotations")
    implementation("tools.jackson.core:jackson-databind")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.security:spring-security-oauth2-jose")
    implementation("org.springframework:spring-web")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation(libs.resilience4j.circuitbreaker)
    implementation("org.springframework.boot:spring-boot-restclient")
}

dependencies {
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.mockk)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

dependencies {
    testFixturesApi("io.micrometer:micrometer-core")
    testFixturesApi("org.springframework.boot:spring-boot-starter-logging")
}

dependencies {
    testFixturesImplementation("tools.jackson.core:jackson-databind")
    testFixturesImplementation(libs.hypersistence.tsid)
}
