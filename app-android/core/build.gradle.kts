import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
}

// Pas de "toolchain" : on utilise le JDK avec lequel Gradle tourne
// (le JDK intégré à Android Studio convient). On vise Java 17.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    systemProperty("user.language", "fr"); systemProperty("user.country", "FR")   // les tests lisent les textes français
    testLogging { events("passed", "failed"); showStandardStreams = false }
}
