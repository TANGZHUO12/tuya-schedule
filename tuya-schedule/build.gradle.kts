plugins {
    kotlin("jvm") version "2.0.21" apply false
    kotlin("plugin.compose") version "2.0.21" apply false
    id("com.android.application") version "8.7.3" apply false
}

subprojects {
    if (name != "app-android") {
        apply(plugin = "org.jetbrains.kotlin.jvm")
        repositories {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/public")
            mavenCentral()
        }
        configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(21)
        }
        tasks.withType<Test> {
            useJUnitPlatform()
        }
    }
}
