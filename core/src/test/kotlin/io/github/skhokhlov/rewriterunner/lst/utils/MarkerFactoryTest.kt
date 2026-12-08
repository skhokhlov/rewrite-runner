package io.github.skhokhlov.rewriterunner.lst.utils

import io.github.skhokhlov.rewriterunner.NoOpRunnerLogger
import io.github.skhokhlov.rewriterunner.RunnerLogger
import io.kotest.core.spec.style.FunSpec
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.openrewrite.gradle.marker.GradleProject
import org.openrewrite.marker.BuildTool
import org.openrewrite.text.PlainText

class MarkerFactoryTest :
    FunSpec({
        var projectDir: Path = Path.of("")

        beforeEach { projectDir = Files.createTempDirectory("mft-") }

        afterEach { projectDir.toFile().deleteRecursively() }

        fun markerFactory(
            logger: RunnerLogger = NoOpRunnerLogger,
            processRunner: ProcessRunner = { _, _, output, _, _, _ ->
                output?.append("Apache Maven 3.9.9\n")
                0
            }
        ): MarkerFactory = MarkerFactory(
            logger = logger,
            staticParser = StaticBuildFileParser(logger),
            versionDetector = VersionDetector(logger),
            processRunner = processRunner
        )

        test("unknown Gradle project receives no root project marker") {
            val source = PlainText.builder()
                .sourcePath(Path.of("unknown", "build.gradle.kts"))
                .text("")
                .build()
            val logger = MarkerCapturingLogger()
            val resolution = ClasspathResolutionResult(
                emptyList(),
                mapOf(":" to GradleProjectData(emptyMap(), emptyList()))
            )

            val result = markerFactory(
                logger
            ).addGradleProjectMarker(source, projectDir, resolution)

            assertNull(result.markers.findFirst(GradleProject::class.java).orElse(null))
            assertSame(source, result)
            assertTrue(
                logger.debugs.any {
                    source.sourcePath.toString() in it
                },
                logger.debugs.toString()
            )
        }

        test("known root Gradle project retains its marker") {
            projectDir.resolve(
                "build.gradle.kts"
            ).writeText("group = \"com.example.root\"\nversion = \"1.0\"")
            val source = PlainText.builder()
                .sourcePath(Path.of("build.gradle.kts"))
                .text("")
                .build()
            val resolution = ClasspathResolutionResult(
                emptyList(),
                mapOf(":" to GradleProjectData(emptyMap(), emptyList()))
            )

            val result = markerFactory().addGradleProjectMarker(source, projectDir, resolution)

            val marker = result.markers.findFirst(GradleProject::class.java).orElse(null)
            assertNotNull(marker)
            assertEquals(":", marker.path)
            assertEquals("com.example.root", marker.group)
            assertEquals("1.0", marker.version)
        }

        test("known nested Gradle project retains its own marker instead of root metadata") {
            projectDir.resolve(
                "build.gradle.kts"
            ).writeText("group = \"com.example.root\"\nversion = \"1.0\"")
            val nested = projectDir.resolve("core/util").createDirectories()
            nested.resolve("build.gradle").writeText("group = 'com.example.util'\nversion = '2.0'")
            val source = PlainText.builder()
                .sourcePath(Path.of("core", "util", "build.gradle"))
                .text("")
                .build()
            val resolution = ClasspathResolutionResult(
                emptyList(),
                mapOf(
                    ":" to GradleProjectData(emptyMap(), emptyList()),
                    ":core:util" to GradleProjectData(emptyMap(), emptyList())
                )
            )

            val result = markerFactory().addGradleProjectMarker(source, projectDir, resolution)

            val marker = result.markers.findFirst(GradleProject::class.java).orElse(null)
            assertNotNull(marker)
            assertEquals(":core:util", marker.path)
            assertEquals("util", marker.name)
            assertEquals("com.example.util", marker.group)
            assertEquals("2.0", marker.version)
        }

        test("build-tool marker uses Gradle and warns when Maven and Gradle are both present") {
            projectDir.resolve("pom.xml").writeText("<project/>")
            projectDir.resolve("build.gradle.kts").writeText("")
            val logger = MarkerCapturingLogger()
            var mavenProbeCalled = false

            val marker = markerFactory(
                logger = logger,
                processRunner = { _, _, _, _, _, _ ->
                    mavenProbeCalled = true
                    0
                }
            ).detectBuildToolMarker(projectDir)

            assertEquals(BuildTool.Type.Gradle, marker?.type)
            assertEquals("unknown", marker?.version)
            assertTrue(
                logger.warns.any { "Both Gradle and Maven build files" in it },
                "Expected both-build-files warning, got ${logger.warns}"
            )
            assertFalse(mavenProbeCalled)
        }

        test("build-tool marker uses Maven for pom-only roots") {
            projectDir.resolve("pom.xml").writeText("<project/>")

            val marker = markerFactory().detectBuildToolMarker(projectDir)

            assertEquals(BuildTool.Type.Maven, marker?.type)
            assertEquals("3.9.9", marker?.version)
        }

        test("build-tool marker is absent when no root descriptor exists") {
            assertNull(markerFactory().detectBuildToolMarker(projectDir))
        }

        test("maven metadata probe uses a short timeout cap") {
            projectDir.resolve("pom.xml").writeText("<project/>")
            projectDir.resolve("mvnw").writeText("")
            var observedCommand: List<String>? = null
            var observedTimeout: Duration? = null

            val factory =
                MarkerFactory(
                    logger = NoOpRunnerLogger,
                    staticParser = StaticBuildFileParser(NoOpRunnerLogger),
                    versionDetector = VersionDetector(NoOpRunnerLogger),
                    processTimeout = Duration.ofSeconds(20),
                    processRunner = { workDir, command, _, timeout, _, _ ->
                        assertEquals(projectDir, workDir)
                        observedCommand = command
                        observedTimeout = timeout
                        null
                    }
                )

            val marker = factory.detectBuildToolMarker(projectDir)

            assertEquals(BuildTool.Type.Maven, marker?.type)
            assertEquals("unknown", marker?.version)
            assertEquals(listOf("./mvnw", "--version"), observedCommand)
            assertEquals(Duration.ofSeconds(5), observedTimeout)
        }
    })

private class MarkerCapturingLogger : RunnerLogger by NoOpRunnerLogger {
    val warns = mutableListOf<String>()
    val debugs = mutableListOf<String>()

    override fun debug(message: String) {
        debugs += message
    }

    override fun warn(message: String) {
        warns += message
    }
}
