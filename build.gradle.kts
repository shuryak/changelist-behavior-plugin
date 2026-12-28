import java.time.Duration
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask.FailureLevel

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
}

kotlin {
    jvmToolchain(21)
}

val platformVersion = providers.gradleProperty("platformVersion")
val platformLocalPath = providers.gradleProperty("platformLocalPath")

dependencies {
    testImplementation("junit:junit:4.13.2")

    intellijPlatform {
        if (platformLocalPath.isPresent) {
            local(platformLocalPath)
        } else {
            intellijIdea(platformVersion)
        }
        // Declare the VCS modules explicitly for SDKs both before and after the 263 split.
        bundledModule("intellij.platform.vcs.core")
        bundledModule("intellij.platform.vcs.shared")
        bundledModule("intellij.platform.vcs")
        bundledModule("intellij.platform.vcs.impl")
        bundledModule("intellij.platform.vcs.impl.shared")
        bundledModule("intellij.platform.vcs.dvcs")
        bundledModule("intellij.platform.vcs.dvcs.impl")
        bundledPlugin("Git4Idea")
    }
}

intellijPlatform {
    // Local SDK builds can run offline without downloading the instrumentation compiler.
    instrumentCode = !platformLocalPath.isPresent
    buildSearchableOptions = false

    pluginConfiguration {
        version = providers.gradleProperty("version")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        failureLevel = listOf(
            FailureLevel.COMPATIBILITY_PROBLEMS,
            FailureLevel.INTERNAL_API_USAGES,
            FailureLevel.OVERRIDE_ONLY_API_USAGES,
            FailureLevel.EXPERIMENTAL_API_USAGES,
        )
        providers.gradleProperty("verifierCli").orNull?.let { cliPath.set(file(it)) }
        ides {
            current()
            if (!platformLocalPath.isPresent) {
                create(IntelliJPlatformType.GoLand, platformVersion)
                create(IntelliJPlatformType.IntellijIdea, "2026.2.3")
                latest {
                    channels = listOf(ProductRelease.Channel.RELEASE)
                    sinceBuild = "263"
                }
            }
        }
    }
}

tasks.processResources {
    from("LICENSE") { into("META-INF") }
}

val ideTestPlugin = tasks.register<Jar>("ideTestPlugin") {
    archiveFileName = "ide-tests.jar"
    destinationDirectory = layout.buildDirectory.dir("ideTest")
    from(sourceSets.test.get().output.classesDirs) { include("**/changelistbehavior/ide/**") }
    from("src/ideTest/META-INF") { into("META-INF") }
}

val fixture = layout.buildDirectory.dir("ideTest/fixture")
val prepareFixture = tasks.register<Exec>("prepareFixture") {
    commandLine("python3", "src/ideTest/fixture.py", fixture.get().asFile)
}

intellijPlatformTesting.runIde.register("ideTest") {
    sandboxDirectory = layout.buildDirectory.dir("ideTest/sandbox")
    prepareSandboxTask {
        from(ideTestPlugin) { into("ide-tests/lib") }
    }
    task {
        // The sandbox has no Compose UI and can run with an offline SDK.
        composeHotReloadAgentConfiguration.setFrom(emptyList<File>())
        dependsOn(prepareFixture)
        args(fixture.get().asFile.absolutePath)
        systemProperty("changelist.test.project", fixture.get().asFile.absolutePath)
        systemProperty("idea.is.internal", "false")
        systemProperty("ide.experimental.ui.onboarding", "false")
        // Suppress both first-run dialogs in the isolated UI test IDE.
        systemProperty("jb.privacy.policy.text", "<!--999.999-->")
        systemProperty("jb.consents.confirmation.enabled", "false")
        timeout = Duration.ofMinutes(5)
        val result = fixture.get().asFile.parentFile.resolve("passed")
        doLast {
            check(result.isFile) { "IDE exited before all regression scenarios passed" }
        }
    }
}
