rootProject.name = "kotlin-springboot-example"

if (!providers.gradleProperty("tramaiUsePublished").map { it.toBoolean() }.getOrElse(false)) {
    includeBuild("../..")
}
