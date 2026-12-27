plugins {
    kotlin("jvm")
    application
}

repositories {
    mavenCentral()
}

dependencies {
    // jvm-only sql backend; the android app excludes it and supplies android.database.sqlite instead.
    implementation("org.xerial:sqlite-jdbc:3.46.1.3")
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
    // the android app consumes this module, so keep the bytecode at java 17.
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass.set("org.openpagesync.matcher.MainKt")
}

tasks.test {
    useJUnitPlatform()
}
