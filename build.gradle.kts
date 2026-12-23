import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.gradle.plugin-publish") version "1.3.1"
    id("me.filippov.gradle.jvm.wrapper") version("0.17.0")
    kotlin("jvm") version "2.3.20"
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

jvmWrapper {
    winJvmInstallDir = "build\\gradle-jvm"
    unixJvmInstallDir = "build/gradle-jvm"
    // Overrides the JDK 25.0.2 defaults of the released plugin 0.17.0;
    // remove after switching to a release that defaults to 25.0.5.1 or newer
    windowsAarch64JvmUrl = "https://aka.ms/download-jdk/microsoft-jdk-25.0.5.1-windows-aarch64.zip"
    windowsAarch64JvmSha256 = "a0fc659c6770e2c1a59329ae7dc5d080d4cc83230a62d78f7ffc77502ac3bba8"
    windowsX64JvmUrl = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_windows-x64_bin.zip"
    windowsX64JvmSha256 = "163cf56d2920ac14fe1d1f503f14ea1b60a1866dd4113bb785d62a9a5585e733"
    linuxAarch64JvmUrl = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_linux-aarch64_bin.tar.gz"
    linuxAarch64JvmSha256 = "2c30d5fe69796452732d32e746c5f4b4031e4991e2be9a3313f76e51fe5196ee"
    linuxX64JvmUrl = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_linux-x64_bin.tar.gz"
    linuxX64JvmSha256 = "3d40d69461200594380ac84c17be6224539022028730cffe043ac70c41ffd1d5"
    macAarch64JvmUrl = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_macos-aarch64_bin.tar.gz"
    macAarch64JvmSha256 = "0c7dc2dc4534bd6e4a24fc79b050cf05e43370ea0f777ed99ebe01c00cab8fa6"
    macX64JvmUrl = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_macos-x64_bin.tar.gz"
    macX64JvmSha256 = "6828f032603f2858a05da8ca02221509649ee2b4d06ca12fd5ec75b04f5f4f0d"
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        allWarningsAsErrors.set(true)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_3)
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_3)
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

version = "0.17.0"
group = "me.filippov.gradle.jvm.wrapper"

gradlePlugin {
    website.set("https://github.com/mfilippov/gradle-jvm-wrapper")
    vcsUrl.set("https://github.com/mfilippov/gradle-jvm-wrapper")
    plugins {
        create("jvmWrapperPlugin") {
            id = "me.filippov.gradle.jvm.wrapper"
            implementationClass = "me.filippov.gradle.jvm.wrapper.Plugin"
            displayName = "Embedded JVM in gradle wrapper plugin"
            description = "Allows using gradle wrapper with embedded Java"
            tags.set(listOf("wrapper", "jvm", "embedded"))
        }
    }
}
