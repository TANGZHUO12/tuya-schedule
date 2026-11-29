plugins {
    kotlin("jvm")
}

dependencies {
    api(project(":scheduler"))
    testImplementation(kotlin("test"))
}
