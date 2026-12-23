package me.filippov.gradle.jvm.wrapper

import org.gradle.api.provider.Property

abstract class PluginExtension {
    companion object {
        // https://learn.microsoft.com/en-us/java/openjdk/download#openjdk-25
        const val DEFAULT_WINDOWS_AARCH64_JVM_URL = "https://aka.ms/download-jdk/microsoft-jdk-25.0.5.1-windows-aarch64.zip"
        // https://www.oracle.com/java/technologies/javase/jdk25-archive-downloads.html
        const val DEFAULT_WINDOWS_X64_JVM_URL = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_windows-x64_bin.zip"
        const val DEFAULT_LINUX_AARCH64_JVM_URL = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_linux-aarch64_bin.tar.gz"
        const val DEFAULT_LINUX_X64_JVM_URL = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_linux-x64_bin.tar.gz"
        const val DEFAULT_MAC_AARCH64_JVM_URL = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_macos-aarch64_bin.tar.gz"
        const val DEFAULT_MAC_X64_JVM_URL = "https://download.oracle.com/java/25/archive/jdk-25.0.5.1_macos-x64_bin.tar.gz"

        // Vendor-published SHA-256 checksums of the default JVM archives above.
        // Used automatically when the corresponding URL is left at its default;
        // an explicitly configured *JvmSha256 value always wins.
        internal val defaultJvmSha256 = mapOf(
            DEFAULT_WINDOWS_AARCH64_JVM_URL to "a0fc659c6770e2c1a59329ae7dc5d080d4cc83230a62d78f7ffc77502ac3bba8",
            DEFAULT_WINDOWS_X64_JVM_URL to "163cf56d2920ac14fe1d1f503f14ea1b60a1866dd4113bb785d62a9a5585e733",
            DEFAULT_LINUX_AARCH64_JVM_URL to "2c30d5fe69796452732d32e746c5f4b4031e4991e2be9a3313f76e51fe5196ee",
            DEFAULT_LINUX_X64_JVM_URL to "3d40d69461200594380ac84c17be6224539022028730cffe043ac70c41ffd1d5",
            DEFAULT_MAC_AARCH64_JVM_URL to "0c7dc2dc4534bd6e4a24fc79b050cf05e43370ea0f777ed99ebe01c00cab8fa6",
            DEFAULT_MAC_X64_JVM_URL to "6828f032603f2858a05da8ca02221509649ee2b4d06ca12fd5ec75b04f5f4f0d",
        )
    }

    abstract val winJvmInstallDir: Property<String>
    abstract val keepRosetta2: Property<Boolean>
    // Fail the build instead of warning when the generated wrapper scripts are out of
    // sync with this configuration (the wrapper task itself is always allowed to run)
    abstract val failOnOutdatedWrapper: Property<Boolean>
    abstract val unixJvmInstallDir: Property<String>
    abstract val windowsAarch64JvmUrl: Property<String>
    abstract val windowsX64JvmUrl: Property<String>
    abstract val linuxAarch64JvmUrl: Property<String>
    abstract val linuxX64JvmUrl: Property<String>
    abstract val macAarch64JvmUrl: Property<String>
    abstract val macX64JvmUrl: Property<String>
    // Optional SHA-256 checksums of the archives above (an empty value falls back to the
    // built-in vendor checksum for a default URL and disables the check for a custom one)
    abstract val windowsAarch64JvmSha256: Property<String>
    abstract val windowsX64JvmSha256: Property<String>
    abstract val linuxAarch64JvmSha256: Property<String>
    abstract val linuxX64JvmSha256: Property<String>
    abstract val macAarch64JvmSha256: Property<String>
    abstract val macX64JvmSha256: Property<String>

    init {
        winJvmInstallDir.convention("%LOCALAPPDATA%\\gradle-jvm")
        keepRosetta2.convention(false)
        failOnOutdatedWrapper.convention(false)
        unixJvmInstallDir.convention("${"$"}{HOME}/.local/share/gradle-jvm")
        windowsAarch64JvmUrl.convention(DEFAULT_WINDOWS_AARCH64_JVM_URL)
        windowsX64JvmUrl.convention(DEFAULT_WINDOWS_X64_JVM_URL)
        linuxAarch64JvmUrl.convention(DEFAULT_LINUX_AARCH64_JVM_URL)
        linuxX64JvmUrl.convention(DEFAULT_LINUX_X64_JVM_URL)
        macAarch64JvmUrl.convention(DEFAULT_MAC_AARCH64_JVM_URL)
        macX64JvmUrl.convention(DEFAULT_MAC_X64_JVM_URL)
        windowsAarch64JvmSha256.convention("")
        windowsX64JvmSha256.convention("")
        linuxAarch64JvmSha256.convention("")
        linuxX64JvmSha256.convention("")
        macAarch64JvmSha256.convention("")
        macX64JvmSha256.convention("")
    }
}
