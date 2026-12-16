package io.github.skhokhlov.rewriterunner.lst

import io.github.skhokhlov.rewriterunner.AetherContext
import io.github.skhokhlov.rewriterunner.NoOpRunnerLogger
import io.github.skhokhlov.rewriterunner.RunnerLogger
import io.github.skhokhlov.rewriterunner.config.ToolConfig
import io.github.skhokhlov.rewriterunner.lst.utils.ClasspathResolutionResult
import io.kotest.core.spec.style.FunSpec
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests for [LstBuilder.gatherDeclaredCoordinates].
 *
 * Verifies that Stage 3 receives proper Maven coordinate strings (groupId:artifactId:version)
 * and NOT file-system paths (which would cause [LocalRepositoryStage.parseCoord] to fail).
 */
class GatherDeclaredCoordinatesTest :
    FunSpec({
        var projectDir: Path = Path.of("")

        beforeEach { projectDir = Files.createTempDirectory("gdct-") }

        afterEach { projectDir.toFile().deleteRecursively() }

        fun failingBuildTool() = object : ProjectBuildStage(NoOpRunnerLogger) {
            override fun extractClasspath(projectDir: Path): List<Path>? = null
        }

        fun lstBuilder(depStage: DependencyResolutionStage): LstBuilder = LstBuilder(
            cacheDir = projectDir.resolve("cache"),
            toolConfig = ToolConfig(logger = NoOpRunnerLogger),
            projectBuildStage = failingBuildTool(),
            depResolutionStage = depStage,
            logger = NoOpRunnerLogger
        )

        test("returns Maven coordinate strings for Maven project") {
            projectDir.resolve("pom.xml").writeText(
                """
                <project>
                  <dependencies>
                    <dependency>
                      <groupId>org.apache.commons</groupId>
                      <artifactId>commons-lang3</artifactId>
                      <version>3.12.0</version>
                    </dependency>
                    <dependency>
                      <groupId>com.google.guava</groupId>
                      <artifactId>guava</artifactId>
                      <version>33.0.0-jre</version>
                    </dependency>
                  </dependencies>
                </project>
                """.trimIndent()
            )

            val noOpDepStage =
                object :
                    DependencyResolutionStage(
                        AetherContext.build(
                            projectDir.resolve("cache").resolve("repository"),
                            logger = NoOpRunnerLogger
                        ),
                        NoOpRunnerLogger
                    ) {
                    override fun resolve(
                        projectDir: Path,
                        parseFailures: MutableList<io.github.skhokhlov.rewriterunner.ParseFailure>
                    ): ClasspathResolutionResult? = null
                }

            val coords = lstBuilder(noOpDepStage).gatherDeclaredCoordinates(projectDir)

            assertTrue(
                coords.isNotEmpty(),
                "Should return coordinates for project with dependencies"
            )
            coords.forEach { coord ->
                val parts = coord.split(":")
                assertEquals(
                    3,
                    parts.size,
                    "Coordinate must be groupId:artifactId:version, got: $coord"
                )
                assertFalse(
                    coord.startsWith("/"),
                    "Coordinate must not be a file path, got: $coord"
                )
                assertFalse(
                    coord.endsWith(".jar"),
                    "Coordinate must not end with .jar, got: $coord"
                )
                assertTrue(parts[0].isNotBlank(), "groupId must not be blank in: $coord")
                assertTrue(parts[1].isNotBlank(), "artifactId must not be blank in: $coord")
                assertTrue(parts[2].isNotBlank(), "version must not be blank in: $coord")
            }
        }

        test("includes child module Maven coordinates for Stage 4 cache scan") {
            projectDir.resolve("pom.xml").writeText(
                """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                    <module>api</module>
                  </modules>
                </project>
                """.trimIndent()
            )
            val moduleDir = projectDir.resolve("api").also { it.createDirectories() }
            moduleDir.resolve("pom.xml").writeText(
                """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.example</groupId>
                  <artifactId>api</artifactId>
                  <version>1.0</version>
                  <dependencies>
                    <dependency>
                      <groupId>com.example.stage4</groupId>
                      <artifactId>child-only-lib</artifactId>
                      <version>1.0.0</version>
                    </dependency>
                  </dependencies>
                </project>
                """.trimIndent()
            )
            val localJarDir = projectDir
                .resolve(".m2/repository/com/example/stage4/child-only-lib/1.0.0")
                .also { it.createDirectories() }
            val localJar = localJarDir.resolve("child-only-lib-1.0.0.jar")
                .also { it.writeText("") }

            val noOpDepStage =
                object :
                    DependencyResolutionStage(
                        AetherContext.build(
                            projectDir.resolve("cache").resolve("repository"),
                            logger = NoOpRunnerLogger
                        ),
                        NoOpRunnerLogger
                    ) {
                    override fun resolve(
                        projectDir: Path,
                        parseFailures: MutableList<io.github.skhokhlov.rewriterunner.ParseFailure>
                    ): ClasspathResolutionResult? = null
                }

            val coords = lstBuilder(noOpDepStage).gatherDeclaredCoordinates(projectDir)
            val jars = LocalRepositoryStage(projectDir, NoOpRunnerLogger).findAvailableJars(coords)

            assertTrue(
                "com.example.stage4:child-only-lib:1.0.0" in coords,
                "Stage 4 coordinates should include dependencies declared only in child modules"
            )
            assertTrue(
                localJar in jars,
                "Stage 4 should find child module dependencies already cached locally"
            )
        }

        test("returns Maven coordinate strings for Gradle project") {
            projectDir.resolve("build.gradle.kts").writeText(
                """
                dependencies {
                    implementation("org.apache.commons:commons-lang3:3.12.0")
                    api("com.fasterxml.jackson.core:jackson-databind:2.18.2")
                }
                """.trimIndent()
            )

            val noOpDepStage =
                object :
                    DependencyResolutionStage(
                        AetherContext.build(
                            projectDir.resolve("cache").resolve("repository"),
                            logger = NoOpRunnerLogger
                        ),
                        NoOpRunnerLogger
                    ) {
                    override fun resolve(
                        projectDir: Path,
                        parseFailures: MutableList<io.github.skhokhlov.rewriterunner.ParseFailure>
                    ): ClasspathResolutionResult? = null
                }

            val coords = lstBuilder(noOpDepStage).gatherDeclaredCoordinates(projectDir)

            assertTrue(
                coords.isNotEmpty(),
                "Should return coordinates for Gradle project with dependencies"
            )
            coords.forEach { coord ->
                val parts = coord.split(":")
                assertEquals(
                    3,
                    parts.size,
                    "Coordinate must be groupId:artifactId:version, got: $coord"
                )
                assertFalse(
                    coord.startsWith("/"),
                    "Coordinate must not be a file path, got: $coord"
                )
                assertFalse(
                    coord.endsWith(".jar"),
                    "Coordinate must not end with .jar, got: $coord"
                )
            }
        }

        test("dependency-free projects return no coordinates without a failure warning") {
            val logger = CoordinateGatheringLogger()
            val context = AetherContext.build(projectDir.resolve("repository"), logger = logger)
            val builder = LstBuilder(
                logger = logger,
                cacheDir = projectDir.resolve("cache"),
                toolConfig = ToolConfig(logger = logger),
                aetherContext = context
            )

            assertTrue(builder.gatherDeclaredCoordinates(projectDir).isEmpty())
            projectDir.resolve("pom.xml").writeText("<project><dependencies/></project>")
            assertTrue(builder.gatherDeclaredCoordinates(projectDir).isEmpty())
            assertTrue(logger.warnings.isEmpty(), logger.warnings.toString())
        }

        test("warns about coordinate gathering failure and recovers with no coordinates") {
            val logger = CoordinateGatheringLogger()
            val context = AetherContext.build(projectDir.resolve("repository"), logger = logger)
            val throwingBuildStage = object : BuildFileParseStage(context, logger) {
                override fun gatherAllCoordinates(projectDir: Path): List<String> =
                    throw IllegalStateException("descriptor read failed")
            }
            val builder = LstBuilder(
                logger = logger,
                cacheDir = projectDir.resolve("cache"),
                toolConfig = ToolConfig(logger = logger),
                aetherContext = context,
                buildFileParseStage = throwingBuildStage
            )

            assertTrue(builder.gatherDeclaredCoordinates(projectDir).isEmpty())
            val warning = logger.warnings.single()
            assertTrue(warning.contains("Stage 4"), warning)
            assertTrue(warning.contains("IllegalStateException"), warning)
            assertTrue(warning.contains("descriptor read failed"), warning)
        }

        test("fatal JVM errors while gathering coordinates propagate unchanged") {
            val context = AetherContext.build(
                projectDir.resolve("repository"),
                logger = NoOpRunnerLogger
            )
            val failure = OutOfMemoryError("simulated fatal error")
            val throwingBuildStage = object : BuildFileParseStage(context, NoOpRunnerLogger) {
                override fun gatherAllCoordinates(projectDir: Path): List<String> = throw failure
            }
            val builder = LstBuilder(
                logger = NoOpRunnerLogger,
                cacheDir = projectDir.resolve("cache"),
                toolConfig = ToolConfig(logger = NoOpRunnerLogger),
                aetherContext = context,
                buildFileParseStage = throwingBuildStage
            )

            assertSame(
                failure,
                assertFailsWith<OutOfMemoryError> { builder.gatherDeclaredCoordinates(projectDir) }
            )
        }

        test("coordinates do not contain file-path separators") {
            projectDir.resolve("pom.xml").writeText(
                """
                <project>
                  <dependencies>
                    <dependency>
                      <groupId>junit</groupId>
                      <artifactId>junit</artifactId>
                      <version>4.13.2</version>
                    </dependency>
                  </dependencies>
                </project>
                """.trimIndent()
            )

            val noOpDepStage =
                object :
                    DependencyResolutionStage(
                        AetherContext.build(
                            projectDir.resolve("cache").resolve("repository"),
                            logger = NoOpRunnerLogger
                        ),
                        NoOpRunnerLogger
                    ) {
                    override fun resolve(
                        projectDir: Path,
                        parseFailures: MutableList<io.github.skhokhlov.rewriterunner.ParseFailure>
                    ): ClasspathResolutionResult? = null
                }

            val coords = lstBuilder(noOpDepStage).gatherDeclaredCoordinates(projectDir)
            coords.forEach { coord ->
                assertFalse(
                    coord.contains("/") || coord.contains("\\"),
                    "Coordinate '$coord' must not contain file-path separators"
                )
            }
        }
    })

private class CoordinateGatheringLogger : RunnerLogger by NoOpRunnerLogger {
    val warnings = mutableListOf<String>()

    override fun warn(message: String) {
        warnings += message
    }
}
