// realtime 은 공용 계층만 의존한다. api 와 realtime 은 서로를 의존하지 않는다 — 어느 쪽이든 import 하면 컴파일이 실패해야 한다.
plugins {
    id("heymoa.kotlin-conventions")
}

dependencies {
    implementation(project(":core"))
    // 옮겨 온 노트 토픽 코드가 쓴다(APP-995). 전부 루트가 이미 같은 버전으로 선언하는 것이라 새 의존성이 아니다
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("tools.jackson.core:jackson-databind")
    implementation("io.micrometer:micrometer-core")
    implementation("com.fasterxml.jackson.core:jackson-annotations")
}
