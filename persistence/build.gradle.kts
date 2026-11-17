plugins {
    id("heymoa.kotlin-conventions")
    `java-test-fixtures`
    id("heymoa.persistence-conventions")
}

dependencies {
    implementation(project(":core"))
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api(libs.hypersistence.utils)
    implementation(libs.hypersistence.tsid)
    implementation("tools.jackson.core:jackson-databind")
}

dependencies {
    testFixturesImplementation(project(":core"))
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-test")
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-data-redis")
    testFixturesImplementation("org.testcontainers:testcontainers-postgresql")
}
