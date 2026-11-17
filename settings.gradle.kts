pluginManagement {
    includeBuild("build-logic")
}

rootProject.name = "heymoa-server"

include("core", "persistence", "infra", "api", "realtime")
