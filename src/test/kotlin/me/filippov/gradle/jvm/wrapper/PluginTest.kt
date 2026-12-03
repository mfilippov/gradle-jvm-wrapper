package me.filippov.gradle.jvm.wrapper

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URI
import java.nio.file.Path
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginTest {
    // Allows platform-specific CI (e.g. Alpine/musl) to point the tests at a compatible JDK build.
    private fun jvmUrlOverrides(): String {
        val linuxX64Url = System.getenv("TEST_LINUX_X64_JVM_URL") ?: return ""
        return """linuxX64JvmUrl = "$linuxX64Url""""
    }

    @Test
    fun smoke(@TempDir tempDir: Path) {
        doSmoke(tempDir, "https://download.oracle.com/java/18/archive/jdk-18.0.1.1_windows-x64_bin.zip")
    }

    @Test
    fun smokeWindowsTarGz(@TempDir tempDir: Path) {
        doSmoke(tempDir, "https://cache-redirector.jetbrains.com/intellij-jbr/jbr-17.0.3-windows-x64-b469.37.tar.gz")
    }

    @Test
    fun smokeParallelRun(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val jvmInstallDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm")
        val absJvmDir = jvmInstallDir.absolutePath.replace("\\", "\\\\")

        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                ${jvmUrlOverrides()}
            }
            tasks.register("hello") {
                doLast {
                    println("Hello world!")
                }
            }
        """}

        prepareWrapper(projectRoot)

        // Warm up Gradle caches, then drop the downloaded JVM so both parallel
        // runs start with an empty install dir and race for the download.
        val warmUp = gradlew(projectRoot, "hello")
        warmUp.exitCode.shouldBe(0, "Warm-up run failed:\nSTDOUT:\n${warmUp.stdout}\nSTDERR:\n${warmUp.stderr}\n")
        jvmInstallDir.deleteRecursively()

        val results = gradlewParallel(projectRoot, "hello", 2)
        results.forEach { result ->
            result.stdout.shouldContain("Hello world!",
                "'Hello world!' not found in output:\nSTDOUT:\n${result.stdout}\nSTDERR:\n${result.stderr}\n")
            result.exitCode.shouldBe(0, "Non zero exit code:\nSTDOUT:\n${result.stdout}\nSTDERR:\n${result.stderr}\n")
        }
        results.count { it.stdout.contains("Down") }.shouldBe(1,
            "Expected exactly one process to download the JVM:\n" +
                    results.joinToString("\n") { "STDOUT:\n${it.stdout}\nSTDERR:\n${it.stderr}\n" })
        jvmInstallDir.list()!!.size.shouldBe(1)

        repeat((0..30).count()) {
            if (!projectRoot.exists()) {
                return@repeat
            }
            Thread.sleep(1000)
            projectRoot.deleteRecursively()
        }
    }

    @Test
    fun smokeSelfHealAfterBrokenInstall(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val jvmInstallDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm")
        val absJvmDir = jvmInstallDir.absolutePath.replace("\\", "\\\\")

        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                ${jvmUrlOverrides()}
            }
            tasks.register("hello") {
                doLast {
                    println("Hello world!")
                }
            }
        """}

        prepareWrapper(projectRoot)

        val firstRun = gradlew(projectRoot, "hello")
        firstRun.exitCode.shouldBe(0, "First run failed:\nSTDOUT:\n${firstRun.stdout}\nSTDERR:\n${firstRun.stderr}\n")

        // Simulate a broken installation: the JDK content is gone, but the .flag survived.
        // Retry the removal: on Windows the JDK files may be briefly locked after the first run.
        val jvmTargetDir = jvmInstallDir.listFiles()!!.single()
        for (attempt in 0..30) {
            jvmTargetDir.listFiles()!!.filter { it.name != ".flag" }.forEach { it.deleteRecursively() }
            if (jvmTargetDir.listFiles()!!.all { it.name == ".flag" }) break
            Thread.sleep(1000)
        }
        jvmTargetDir.listFiles()!!.all { it.name == ".flag" }
            .shouldBeTrue("Failed to remove the JDK content from $jvmTargetDir")

        val secondRun = gradlew(projectRoot, "hello")
        secondRun.stdout.shouldContain("Down",
            "Expected the JVM to be re-downloaded:\nSTDOUT:\n${secondRun.stdout}\nSTDERR:\n${secondRun.stderr}\n")
        secondRun.stdout.shouldContain("Hello world!",
            "'Hello world!' not found in output:\nSTDOUT:\n${secondRun.stdout}\nSTDERR:\n${secondRun.stderr}\n")
        secondRun.exitCode.shouldBe(0, "Non zero exit code:\nSTDOUT:\n${secondRun.stdout}\nSTDERR:\n${secondRun.stderr}\n")

        repeat((0..30).count()) {
            if (!projectRoot.exists()) {
                return@repeat
            }
            Thread.sleep(1000)
            projectRoot.deleteRecursively()
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun staleLockReportsClearError(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val jvmInstallDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm")
        val absJvmDir = jvmInstallDir.absolutePath.replace("\\", "\\\\")

        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                ${jvmUrlOverrides()}
            }
            tasks.register("hello") {
                doLast {
                    println("Hello world!")
                }
            }
        """}

        prepareWrapper(projectRoot)

        // A lock file whose owner is long dead: the wrapper must fail with a clear error
        // instead of corrupting the installation or waiting forever.
        jvmInstallDir.mkdirs()
        jvmInstallDir.resolve(".gradle-jvm-lock.pid").writeText("99999999")

        val result = gradlew(projectRoot, "hello")
        (result.exitCode != 0).shouldBeTrue(
            "Expected a failure, got exit code 0:\nSTDOUT:\n${result.stdout}\nSTDERR:\n${result.stderr}\n")
        (result.stdout + result.stderr).shouldContain("The lock file",
            "Expected a stale lock error:\nSTDOUT:\n${result.stdout}\nSTDERR:\n${result.stderr}\n")

        repeat((0..30).count()) {
            if (!projectRoot.exists()) {
                return@repeat
            }
            Thread.sleep(1000)
            projectRoot.deleteRecursively()
        }
    }

    @Test
    fun outdatedWrapperReportsWarning(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("project").toFile()
        projectRoot.mkdirs()
        val outdatedMessage = "does not match the generated wrapper scripts"
        fun buildScriptWithUrl(url: String) = withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                linuxX64JvmUrl = "$url"
            }
        """}

        // No wrapper scripts generated yet: nothing to compare, no warning.
        buildScriptWithUrl(PluginExtension.DEFAULT_LINUX_X64_JVM_URL)
        prepareWrapperWithArguments(projectRoot, "help")
            .shouldNotContain(outdatedMessage, "No warning expected before the wrapper is generated")

        prepareWrapper(projectRoot)
        prepareWrapperWithArguments(projectRoot, "help")
            .shouldNotContain(outdatedMessage, "No warning expected for an up-to-date wrapper")

        // The configuration changed: every build warns until the wrapper is regenerated.
        buildScriptWithUrl("https://example.com/custom-jdk-linux-x64.tar.gz")
        prepareWrapperWithArguments(projectRoot, "help")
            .shouldContain(outdatedMessage, "Expected a warning for an outdated wrapper")

        prepareWrapper(projectRoot)
        prepareWrapperWithArguments(projectRoot, "help")
            .shouldNotContain(outdatedMessage, "No warning expected after regeneration")
    }

    @Test
    fun outdatedWrapperFailsInStrictMode(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("project").toFile()
        projectRoot.mkdirs()
        fun buildScriptWithUrl(url: String) = withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                failOnOutdatedWrapper = true
                linuxX64JvmUrl = "$url"
            }
        """}

        buildScriptWithUrl(PluginExtension.DEFAULT_LINUX_X64_JVM_URL)
        prepareWrapper(projectRoot)

        buildScriptWithUrl("https://example.com/custom-jdk-linux-x64.tar.gz")
        runGradleExpectingFailure(projectRoot, "help")
            .shouldContain("does not match the generated wrapper scripts")

        // The wrapper task itself must stay runnable to fix the situation.
        prepareWrapper(projectRoot)
        prepareWrapperWithArguments(projectRoot, "help")
            .shouldNotContain("does not match the generated wrapper scripts")
    }

    @Test
    fun outdatedWrapperCheckIsConfigurationCacheCompatible(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("project").toFile()
        projectRoot.mkdirs()
        val outdatedMessage = "does not match the generated wrapper scripts"
        fun buildScriptWithUrl(url: String) = withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                linuxX64JvmUrl = "$url"
            }
        """}

        buildScriptWithUrl(PluginExtension.DEFAULT_LINUX_X64_JVM_URL)
        prepareWrapper(projectRoot)

        val stored = prepareWrapperWithArguments(projectRoot, "help", "--configuration-cache")
        stored.shouldContain("Configuration cache entry stored",
            "Expected the check to be configuration cache compatible:\n$stored")
        stored.shouldNotContain(outdatedMessage, "No warning expected for an up-to-date wrapper:\n$stored")

        val reused = prepareWrapperWithArguments(projectRoot, "help", "--configuration-cache")
        reused.shouldContain("Reusing configuration cache", "Expected cache reuse:\n$reused")

        // A configuration change invalidates the entry and surfaces the warning.
        buildScriptWithUrl("https://example.com/custom-jdk-linux-x64.tar.gz")
        val invalidated = prepareWrapperWithArguments(projectRoot, "help", "--configuration-cache")
        invalidated.shouldContain(outdatedMessage, "Expected a warning after a config change:\n$invalidated")

        // Regenerating the wrapper changes the scripts; the file reads of the check are
        // build configuration inputs, so the entry is invalidated and the check goes silent.
        prepareWrapperWithArguments(projectRoot, "wrapper", "--configuration-cache")
        val fixed = prepareWrapperWithArguments(projectRoot, "help", "--configuration-cache")
        fixed.shouldContain("Configuration cache entry stored",
            "Expected the entry to be invalidated by the regenerated scripts:\n$fixed")
        fixed.shouldNotContain(outdatedMessage, "No warning expected after regeneration:\n$fixed")
    }

    @Test
    fun wrapperTaskSupportsConfigurationCache(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("project").toFile()
        projectRoot.mkdirs()
        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "build\\test-temp-dir\\gradle-jvm"
                unixJvmInstallDir = "build/test-temp-dir/gradle-jvm"
            }
        """}

        val firstRun = prepareWrapperWithArguments(projectRoot, ":wrapper", "--configuration-cache")
        firstRun.shouldContain("Configuration cache entry stored",
            "Expected the first run to store a configuration cache entry:\n$firstRun")

        val secondRun = prepareWrapperWithArguments(projectRoot, ":wrapper", "--configuration-cache")
        secondRun.shouldContain("Reusing configuration cache",
            "Expected the second run to reuse the configuration cache:\n$secondRun")
    }

    @Test
    fun invalidSha256FailsAtConfigurationTime(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("project").toFile()
        projectRoot.mkdirs()
        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                linuxX64JvmSha256 = "not-a-checksum"
            }
        """}

        val output = prepareWrapperExpectingFailure(projectRoot)
        output.shouldContain("linuxX64JvmSha256",
            "Expected a configuration error mentioning the property:\n$output")
    }

    @Test
    fun smokeSha256Validation(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val jvmInstallDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm")
        val absJvmDir = jvmInstallDir.absolutePath.replace("\\", "\\\\")

        // The JVM URL the wrapper will pick on this platform (the plugin defaults) and
        // its published checksum from the vendor's sidecar file.
        val arch = System.getProperty("os.arch").lowercase(Locale.ENGLISH)
        val isArm = arch == "aarch64" || arch == "arm64"
        val (platform, jvmUrl) = when {
            isWindows && isArm -> "windowsAarch64" to PluginExtension.DEFAULT_WINDOWS_AARCH64_JVM_URL
            isWindows -> "windowsX64" to PluginExtension.DEFAULT_WINDOWS_X64_JVM_URL
            isMac && isArm -> "macAarch64" to PluginExtension.DEFAULT_MAC_AARCH64_JVM_URL
            isMac -> "macX64" to PluginExtension.DEFAULT_MAC_X64_JVM_URL
            isArm -> "linuxAarch64" to PluginExtension.DEFAULT_LINUX_AARCH64_JVM_URL
            else -> "linuxX64" to PluginExtension.DEFAULT_LINUX_X64_JVM_URL
        }
        // Oracle publishes "<url>.sha256", Microsoft "<url>.sha256sum.txt". A missing
        // aka.ms suffix redirects to a search page, hence the size cutoff; if no sidecar
        // yields a checksum, fall back to hashing the archive itself.
        val sidecarSha256 = sequenceOf("$jvmUrl.sha256", "$jvmUrl.sha256sum.txt")
            .firstNotNullOfOrNull { sidecarUrl ->
                runCatching {
                    URI(sidecarUrl).toURL().readText().takeIf { it.length <= 1024 }
                        ?.trim()?.split(Regex("\\s+"))?.firstOrNull { it.matches(Regex("[0-9a-fA-F]{64}")) }
                }.getOrNull()
            }
        val publishedSha256 = sidecarSha256 ?: run {
            val digest = MessageDigest.getInstance("SHA-256")
            URI(jvmUrl).toURL().openStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun buildScriptWithSha256(sha256: String) = withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                ${platform}JvmSha256 = "$sha256"
            }
            tasks.register("hello") {
                doLast {
                    println("Hello world!")
                }
            }
        """}

        // A wrong checksum must fail the build with a clear error before extraction.
        buildScriptWithSha256("0".repeat(64))
        prepareWrapper(projectRoot)
        val badRun = gradlew(projectRoot, "hello")
        (badRun.exitCode != 0).shouldBeTrue(
            "Expected a failure, got exit code 0:\nSTDOUT:\n${badRun.stdout}\nSTDERR:\n${badRun.stderr}\n")
        (badRun.stdout + badRun.stderr).shouldContain("SHA-256 mismatch",
            "Expected a checksum error:\nSTDOUT:\n${badRun.stdout}\nSTDERR:\n${badRun.stderr}\n")

        // After the failure nothing must be extracted or marked as installed,
        // and the rejected archive must be removed.
        val leftoverFiles = jvmInstallDir.walkTopDown().filter { it.isFile }.map { it.name }.toList()
        leftoverFiles.none { it == ".flag" }
            .shouldBeTrue("A .flag file survived a failed validation: $leftoverFiles")
        leftoverFiles.none { it.startsWith("gradle-jvm") }
            .shouldBeTrue("The rejected archive was not removed: $leftoverFiles")
        leftoverFiles.none { it.endsWith("java") || it.endsWith("java.exe") }
            .shouldBeTrue("The JDK was extracted despite a failed validation: $leftoverFiles")

        // The correct checksum must pass; uppercase input checks normalization.
        buildScriptWithSha256(publishedSha256.uppercase())
        prepareWrapper(projectRoot)
        val goodRun = gradlew(projectRoot, "hello")
        goodRun.stdout.shouldContain("Hello world!",
            "'Hello world!' not found in output:\nSTDOUT:\n${goodRun.stdout}\nSTDERR:\n${goodRun.stderr}\n")
        goodRun.exitCode.shouldBe(0, "Non zero exit code:\nSTDOUT:\n${goodRun.stdout}\nSTDERR:\n${goodRun.stderr}\n")

        repeat((0..30).count()) {
            if (!projectRoot.exists()) {
                return@repeat
            }
            Thread.sleep(1000)
            projectRoot.deleteRecursively()
        }
    }

    @Test
    fun gradle97WrapperBlockIsSelfContained(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("project").toFile()
        projectRoot.mkdirs()
        val outdatedMessage = "does not match the generated wrapper scripts"
        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
        """}

        prepareWrapper(projectRoot, gradleVersion = "9.7.1")

        val batchScript = projectRoot.resolve("gradlew.bat")
        val content = batchScript.readText(Charsets.UTF_8)
        content.shouldContain("GRADLE JVM WRAPPER START MARKER")
        content.shouldContain("GRADLE JVM WRAPPER END MARKER")
        content.shouldContain("endlocal & set \"JAVA_HOME=%JAVA_HOME%\" & setlocal")
        content.shouldNotContain(
            "goto fail",
            "Did not expect references to removed :fail label:\n$content"
        )
        content.shouldContain(":jvmWrapperFail")
        content.shouldContain(":jvmWrapperEnd")

        prepareWrapperWithArguments(projectRoot, "help", gradleVersion = "9.7.1")
            .shouldNotContain(outdatedMessage, "No warning expected for a freshly generated Gradle 9.7 wrapper")
    }

    @Test
    fun smokeGradle97PreservesJavaHomeAndIsolatesCaller(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val jvmInstallDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm")
        val absJvmDir = jvmInstallDir.absolutePath.replace("\\", "\\\\")

        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                ${jvmUrlOverrides()}
            }
            tasks.register("checkEnv") {
                doLast {
                    println("ENV_JAVA_HOME=" + System.getenv("JAVA_HOME"))
                    println("SYS_JAVA_HOME=" + System.getProperty("java.home"))
                    println("ENV_JAVA_EXE=" + System.getenv("JAVA_EXE"))
                    println("ENV_JVM_URL=" + System.getenv("JVM_URL"))
                }
            }
        """}

        prepareWrapper(projectRoot, gradleVersion = "9.7.1")

        val presetJavaHome = if (isWindows) "C:\\FakePreinstalledJdk" else "/fake/preinstalled/jdk"
        val workingDirectory = File(System.getProperty("user.dir")).absolutePath
        val wrapperPath = projectRoot.resolve(wrapperScriptFileName).absolutePath
        val command = if (isWindows) {
            val callerScript = tempDir.resolve("call-gradlew.bat").toFile()
            callerScript.writeText(
                """
                @echo off
                set "JAVA_HOME=$presetJavaHome"
                set "JAVA_EXE="
                call "$wrapperPath" --include-build "$workingDirectory" -Pkotlin.compiler.execution.strategy=in-process --no-daemon :checkEnv
                set "GRADLE_EXIT=%ERRORLEVEL%"
                echo CALLER_JAVA_HOME=%JAVA_HOME%
                exit /b %GRADLE_EXIT%
                """.trimIndent().replace("\n", "\r\n"),
                Charsets.UTF_8
            )
            listOf("cmd.exe", "/c", callerScript.absolutePath)
        } else {
            val callerScript = tempDir.resolve("call-gradlew.sh").toFile()
            callerScript.writeText(
                """
                #!/bin/sh
                export JAVA_HOME="$presetJavaHome"
                unset JAVA_EXE
                "$wrapperPath" --include-build "$workingDirectory" -Pkotlin.compiler.execution.strategy=in-process --no-daemon :checkEnv
                GRADLE_EXIT=${'$'}?
                echo "CALLER_JAVA_HOME=${'$'}JAVA_HOME"
                exit ${'$'}GRADLE_EXIT
                """.trimIndent(),
                Charsets.UTF_8
            )
            listOf("sh", callerScript.absolutePath)
        }

        try {
            val process = ProcessBuilder(command)
                .directory(projectRoot)
                .start()
            val stdout = process.inputStream.bufferedReader().readText()
            val stderr = process.errorStream.bufferedReader().readText()
            if (!process.waitFor(5, TimeUnit.MINUTES)) error("Process timeout error")
            val exitCode = process.exitValue()

            exitCode.shouldBe(0, "Non zero exit code:\nSTDOUT:\n$stdout\nSTDERR:\n$stderr\n")
            val envJavaHome = stdout.lineSequence()
                .firstOrNull { it.startsWith("ENV_JAVA_HOME=") }
                ?.removePrefix("ENV_JAVA_HOME=")
                ?.trim()
                ?: error("ENV_JAVA_HOME not found in output:\nSTDOUT:\n$stdout\nSTDERR:\n$stderr\n")
            val sysJavaHome = stdout.lineSequence()
                .firstOrNull { it.startsWith("SYS_JAVA_HOME=") }
                ?.removePrefix("SYS_JAVA_HOME=")
                ?.trim()
                ?: error("SYS_JAVA_HOME not found in output:\nSTDOUT:\n$stdout\nSTDERR:\n$stderr\n")

            File(envJavaHome).canonicalPath.shouldBe(
                File(sysJavaHome).canonicalPath,
                "Expected JAVA_HOME inside Gradle to match downloaded JDK:\nSTDOUT:\n$stdout\nSTDERR:\n$stderr\n"
            )
            File(envJavaHome).canonicalPath.startsWith(jvmInstallDir.canonicalPath)
                .shouldBeTrue("Expected JAVA_HOME under $jvmInstallDir, got $envJavaHome")
            stdout.shouldContain(
                "ENV_JAVA_EXE=null",
                "Expected JAVA_EXE not to leak into the JVM environment:\nSTDOUT:\n$stdout\n"
            )
            stdout.shouldContain(
                "ENV_JVM_URL=null",
                "Expected jvm-wrapper temp vars to be cleared from the JVM environment:\nSTDOUT:\n$stdout\n"
            )
            stdout.shouldContain(
                "CALLER_JAVA_HOME=$presetJavaHome",
                "Expected wrapper script not to leak JAVA_HOME into caller shell:\nSTDOUT:\n$stdout\n"
            )
        } finally {
            repeat((0..30).count()) {
                if (!projectRoot.exists()) {
                    return@repeat
                }
                Thread.sleep(1000)
                projectRoot.deleteRecursively()
            }
        }
    }

    @Test
    fun gradle97FailurePathsReportClearErrors(@TempDir tempDir: Path) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val jvmInstallDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm")
        val absJvmDir = jvmInstallDir.absolutePath.replace("\\", "\\\\")

        fun buildScriptWithUrls(winUrl: String, unixUrl: String) = withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                windowsX64JvmUrl = "$winUrl"
                windowsAarch64JvmUrl = "$winUrl"
                linuxX64JvmUrl = "$unixUrl"
                linuxAarch64JvmUrl = "$unixUrl"
                macX64JvmUrl = "$unixUrl"
                macAarch64JvmUrl = "$unixUrl"
            }
        """}

        // Case 1: download failure.
        val missingZipUrl = tempDir.resolve("missing-jdk.zip").toUri().toString()
        val missingTarGzUrl = tempDir.resolve("missing-jdk.tar.gz").toUri().toString()
        buildScriptWithUrls(missingZipUrl, missingTarGzUrl)
        prepareWrapper(projectRoot, gradleVersion = "9.7.1")

        val downloadFail = gradlew(projectRoot, "help")
        val downloadFailOutput = downloadFail.stdout + downloadFail.stderr
        (downloadFail.exitCode != 0).shouldBeTrue(
            "Expected non-zero exit code on download failure:\n$downloadFailOutput"
        )
        downloadFailOutput.shouldNotContain(
            "The system cannot find the batch label specified",
            "Expected wrapper failure handler instead of missing :fail label error:\n$downloadFailOutput"
        )

        // Case 2: archive extracts cleanly but contains no java binary (on Windows ERRORLEVEL is 0 before goto).
        val notAJdkZip = tempDir.resolve("not-a-jdk.zip").toFile()
        ZipOutputStream(notAJdkZip.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("not-a-jdk/README.txt"))
            zip.write("not a jdk".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        val notAJdkTarGz = tempDir.resolve("not-a-jdk.tar.gz").toFile()
        writeSingleFileTarGz(notAJdkTarGz, "not-a-jdk/README.txt", "not a jdk".toByteArray(Charsets.UTF_8))

        buildScriptWithUrls(notAJdkZip.toURI().toString(), notAJdkTarGz.toURI().toString())
        prepareWrapper(projectRoot, gradleVersion = "9.7.1")

        val missingJavaFail = gradlew(projectRoot, "help")
        val missingJavaOutput = missingJavaFail.stdout + missingJavaFail.stderr
        (missingJavaFail.exitCode != 0).shouldBeTrue(
            "Expected non-zero exit code when java binary is missing:\n$missingJavaOutput"
        )
        missingJavaOutput.shouldContain(
            "Unable to find ",
            "Expected clear missing java error:\n$missingJavaOutput"
        )
        missingJavaOutput.shouldNotContain(
            "The system cannot find the batch label specified",
            "Expected wrapper failure handler instead of missing :fail label error:\n$missingJavaOutput"
        )
    }

    private fun writeSingleFileTarGz(target: File, entryName: String, content: ByteArray) {
        val header = ByteArray(512)
        fun putAscii(offset: Int, text: String) {
            val bytes = text.toByteArray(Charsets.US_ASCII)
            System.arraycopy(bytes, 0, header, offset, bytes.size)
        }
        putAscii(0, entryName)
        putAscii(100, "0000644\u0000")
        putAscii(108, "0000000\u0000")
        putAscii(116, "0000000\u0000")
        putAscii(124, "%011o\u0000".format(Locale.US, content.size))
        putAscii(136, "00000000000\u0000")
        header.fill(' '.code.toByte(), 148, 156)
        header[156] = '0'.code.toByte()
        putAscii(257, "ustar\u0000")
        putAscii(263, "00")
        val checksum = header.sumOf { it.toInt() and 0xFF }
        putAscii(148, "%06o\u0000 ".format(Locale.US, checksum))

        val dataBlock = ByteArray(((content.size + 511) / 512) * 512)
        System.arraycopy(content, 0, dataBlock, 0, content.size)

        GZIPOutputStream(target.outputStream()).use { gz ->
            gz.write(header)
            gz.write(dataBlock)
            gz.write(ByteArray(1024))
        }
    }

    private fun doSmoke(tempDir: Path, windowsX64Url: String) {
        val projectRoot = tempDir.resolve("folder with space").toFile()
        projectRoot.mkdirs()
        val absJvmDir = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm").absolutePath.replace("\\", "\\\\")

        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }
            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
            }
            tasks.register("hello") {
                doLast {
                    println("Hello world!")
                }
            }
        """}

        prepareWrapper(projectRoot)
        val resultWhenJavaNotExists = gradlew(projectRoot, "hello")

        resultWhenJavaNotExists.stdout.shouldContain("Down",
            "'Down' not found in output:\nSTDOUT:\n${resultWhenJavaNotExists.stdout}\nSTDERR:\n${resultWhenJavaNotExists.stderr}\n"
        )

        resultWhenJavaNotExists.stdout.shouldContain("Hello world!",
            "'Hello world!' not found in output:\nSTDOUT:\n${resultWhenJavaNotExists.stdout}\nSTDERR:\n${resultWhenJavaNotExists.stderr}\n"
        )
        resultWhenJavaNotExists.stderr.shouldBeEmpty("Non empty stderr:\n" + resultWhenJavaNotExists.stderr)
        resultWhenJavaNotExists.exitCode.shouldBe(0)

        projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm").exists().shouldBeTrue()

        val resultWhenJavaExists = gradlew(projectRoot, "hello")

        resultWhenJavaExists.stdout.shouldContain("Hello world!",
            "'Hello world!' not found in output:\nSTDOUT:\n${resultWhenJavaExists.stdout}\nSTDERR:\n${resultWhenJavaExists.stderr}\n")
        resultWhenJavaExists.stdout.shouldNotContain("Down",
            "'Down' not found in output:\nSTDOUT:\n${resultWhenJavaExists.stdout}\nSTDERR:\n${resultWhenJavaExists.stderr}\n")
        resultWhenJavaExists.stderr.shouldBeEmpty("Non empty stderr:\n" + resultWhenJavaExists.stderr)
        resultWhenJavaExists.exitCode.shouldBe(0)

        withBuildScript(projectRoot) { """
            plugins {
              id("me.filippov.gradle.jvm.wrapper")
            }

            jvmWrapper {
                winJvmInstallDir = "$absJvmDir"
                unixJvmInstallDir = "$absJvmDir"
                linuxAarch64JvmUrl = "https://aka.ms/download-jdk/microsoft-jdk-25.0.2-linux-aarch64.tar.gz"
                linuxX64JvmUrl = "https://aka.ms/download-jdk/microsoft-jdk-25.0.2-linux-x64.tar.gz"
                macAarch64JvmUrl = "https://aka.ms/download-jdk/microsoft-jdk-25.0.2-macos-aarch64.tar.gz"
                macX64JvmUrl = "https://aka.ms/download-jdk/microsoft-jdk-25.0.2-macos-x64.tar.gz"
                windowsAarch64JvmUrl = "https://aka.ms/download-jdk/microsoft-jdk-25.0.4-windows-aarch64.zip"
                windowsX64JvmUrl ="$windowsX64Url"
            }
            
            tasks.register("newHello") {
                doLast {
                    println("Hello new world!")
                }
            }
        """}
        prepareWrapper(projectRoot)

        val resultAfterJavaUpdate = gradlew(projectRoot, "newHello")
        resultAfterJavaUpdate.stdout.shouldContain("Hello new world!",
            "'Hello new world!' not found in output:\nSTDOUT:\n${resultAfterJavaUpdate.stdout}\nSTDERR:\n${resultAfterJavaUpdate.stderr}\n")
        resultAfterJavaUpdate.stdout.shouldContain("Down",
            "'Down' not found in output:\nSTDOUT:\n${resultAfterJavaUpdate.stdout}\nSTDERR:\n${resultAfterJavaUpdate.stderr}\n")
        resultAfterJavaUpdate.stderr.shouldBeEmpty("Non empty stderr:\n" + resultAfterJavaUpdate.stderr)
        resultAfterJavaUpdate.exitCode.shouldBe(0)

        val jdkDirs = projectRoot.resolve("build").resolve("test-temp-dir").resolve("gradle-jvm").list()!!
        jdkDirs.size.shouldBe(2)
        repeat((0..30).count()) {
            if (!projectRoot.exists()) {
                return@repeat
            }
            Thread.sleep(1000)
            projectRoot.deleteRecursively()
        }
    }
}
