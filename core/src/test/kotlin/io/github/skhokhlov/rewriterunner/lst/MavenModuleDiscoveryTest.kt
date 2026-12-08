package io.github.skhokhlov.rewriterunner.lst

import io.github.skhokhlov.rewriterunner.AetherContext
import io.github.skhokhlov.rewriterunner.NoOpRunnerLogger
import io.github.skhokhlov.rewriterunner.RunnerLogger
import io.kotest.core.spec.style.FunSpec
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies static Maven module discovery reports incomplete checkouts without losing valid dependencies. */
class MavenModuleDiscoveryTest :
    FunSpec({
        var projectDir: Path = Path.of("")

        beforeEach {
            projectDir = Files.createTempDirectory("maven-module-discovery-")
        }

        afterEach { projectDir.toFile().deleteRecursively() }

        fun stage(warnings: MutableList<String>): BuildFileParseStage = BuildFileParseStage(
            AetherContext.build(projectDir.resolve("cache"), logger = NoOpRunnerLogger),
            object : RunnerLogger by NoOpRunnerLogger {
                override fun warn(message: String) {
                    warnings += message
                }
            }
        )

        test("missing module warns with its aggregator while valid dependencies are retained") {
            projectDir.resolve("pom.xml").writeText(
                """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId><artifactId>root</artifactId><version>1.0</version>
                    <modules><module>missing</module><module>api</module></modules>
                    <dependencies><dependency>
                        <groupId>com.example</groupId><artifactId>root-lib</artifactId><version>1.0</version>
                    </dependency></dependencies>
                </project>
                """.trimIndent()
            )
            projectDir.resolve("api").createDirectories()
            projectDir.resolve("api/pom.xml").writeText(
                """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId><artifactId>api</artifactId><version>1.0</version>
                    <dependencies><dependency>
                        <groupId>com.example</groupId><artifactId>api-lib</artifactId><version>2.0</version>
                    </dependency></dependencies>
                </project>
                """.trimIndent()
            )
            val warnings = mutableListOf<String>()

            val coordinates = stage(warnings).gatherAllCoordinates(projectDir)

            assertEquals(listOf("com.example:root-lib:1.0", "com.example:api-lib:2.0"), coordinates)
            val warning = warnings.single()
            assertTrue(warning.contains("'missing'"), warning)
            assertTrue(warning.contains(projectDir.resolve("pom.xml").toString()), warning)
        }

        test("every missing module warns and discovery returns no coordinates") {
            projectDir.resolve("pom.xml").writeText(
                """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId><artifactId>root</artifactId><version>1.0</version>
                    <modules><module>missing-dir</module><module>missing-pom</module></modules>
                </project>
                """.trimIndent()
            )
            projectDir.resolve("missing-pom").createDirectories()
            val warnings = mutableListOf<String>()

            val coordinates = stage(warnings).gatherAllCoordinates(projectDir)

            assertTrue(coordinates.isEmpty(), coordinates.toString())
            assertEquals(2, warnings.size)
            for (module in listOf("missing-dir", "missing-pom")) {
                val warning = warnings.single { it.contains("'$module'") }
                assertTrue(warning.contains(projectDir.resolve("pom.xml").toString()), warning)
            }
        }

        test("valid module declarations do not emit a missing-module warning") {
            projectDir.resolve("pom.xml").writeText(
                """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId><artifactId>root</artifactId><version>1.0</version>
                    <modules><module>api</module></modules>
                </project>
                """.trimIndent()
            )
            projectDir.resolve("api").createDirectories()
            projectDir.resolve("api/pom.xml").writeText(
                """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId><artifactId>api</artifactId><version>1.0</version>
                </project>
                """.trimIndent()
            )
            val warnings = mutableListOf<String>()

            val coordinates = stage(warnings).gatherAllCoordinates(projectDir)

            assertTrue(coordinates.isEmpty(), coordinates.toString())
            assertTrue(warnings.isEmpty(), warnings.toString())
        }
    })
