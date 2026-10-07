// realtime 은 공용 계층만 의존한다. api 와 realtime 은 서로를 의존하지 않는다 — 어느 쪽이든 import 하면 컴파일이 실패해야 한다.
plugins {
    id("heymoa.kotlin-conventions")
}

dependencies {
    implementation(project(":core"))
}
