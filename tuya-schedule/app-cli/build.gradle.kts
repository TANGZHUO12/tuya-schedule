plugins {
    kotlin("jvm")
    application
}

dependencies {
    implementation(project(":scheduler"))
    implementation(project(":data"))
    implementation(project(":ai"))
    implementation(project(":timeline"))
}

application {
    mainClass.set("com.tuya.cli.MainKt")
    applicationName = "app-cli"
}
