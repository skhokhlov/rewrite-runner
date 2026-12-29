package io.github.skhokhlov.rewriterunner

import io.github.skhokhlov.rewriterunner.execution.JvmConfigurationSource
import io.github.skhokhlov.rewriterunner.plugin.PluginRunResult
import io.kotest.core.spec.style.FunSpec
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Proves ADR 0012's returned-failure contract (closing #271 and #272) at the [RunCoordinator]
 * level: a terminal failure in the full-fallback LST stage is reported as a failed [RunResult]
 * — identically classified in both [ExecutionMode.IN_PROCESS] and [ExecutionMode.FORKED] — rather
 * than thrown, no diagnostics are discarded, and any changes a partially-successful Stage 0 run
 * already applied to disk are preserved in the returned result.
 */
class RunCoordinatorFailureReportingTest :
    FunSpec({
        var projectDir: Path = Path.of("")
        var cacheDir: Path = Path.of("")

        beforeEach {
            projectDir = Files.createTempDirectory("run-coordinator-failure-project-")
            cacheDir = Files.createTempDirectory("run-coordinator-failure-cache-")
        }

        afterEach {
            projectDir.toFile().deleteRecursively()
            cacheDir.toFile().deleteRecursively()
        }

        fun builder(mode: ExecutionMode): RewriteRunner.Builder = RewriteRunner.builder()
            .projectDir(projectDir)
            .activeRecipe("com.example.RunCoordinatorFailureReportingTest.DoesNotExist")
            .cacheDir(cacheDir)
            .skipPluginRun(true)
            .executionMode(mode)

        test(
            "unresolved recipe is a returned failure, not a thrown exception, in IN_PROCESS mode"
        ) {
            val result = builder(ExecutionMode.IN_PROCESS).build().run()

            assertTrue(result.failed)
            assertEquals(
                ExecutorOutcome.RECIPE_UNRESOLVED,
                result.executionDiagnostics.executionFailure?.outcome
            )
            assertTrue(result.executionDiagnostics.executorAttempts.isNotEmpty())
        }

        test("unresolved recipe is a returned failure, not a thrown exception, in FORKED mode") {
            val result = builder(ExecutionMode.FORKED).build().run()

            assertTrue(result.failed)
            assertEquals(
                ExecutorOutcome.RECIPE_UNRESOLVED,
                result.executionDiagnostics.executionFailure?.outcome
            )
            assertTrue(result.executionDiagnostics.executorAttempts.isNotEmpty())
        }

        test(
            "a Partial Stage 0 run whose LST fallback also fails keeps the diagnostics and " +
                "already-applied changes from every stage"
        ) {
            val coordinator = RunCoordinator(builder(ExecutionMode.IN_PROCESS))
            val effective = coordinator.resolve()
            val stage0Attempt = ExecutorAttempt(
                executor = LogicalExecutor.GRADLE_PLUGIN,
                phase = ExecutorPhase.PLUGIN_APPLY,
                jvmConfigurationSource = JvmConfigurationSource.RUNNER,
                durationMillis = 10,
                outcome = ExecutorOutcome.FAILED,
                message = "maven blew up"
            )
            val partial = PluginRunResult.Partial(
                changedFiles = listOf(Path.of("svc-a/Foo.java")),
                diffs = mapOf(
                    Path.of("svc-a/Foo.java") to "--- a/svc-a/Foo.java\n+++ b/svc-a/Foo.java\n"
                ),
                estimatedTimeSaved = null,
                failures = listOf("maven blew up")
            )
            val attempts = mutableListOf(stage0Attempt)

            val result = coordinator.runFullFallback(effective, partial, attempts)

            assertTrue(
                result.failed,
                "LST fallback also failing an unresolved recipe must fail the run"
            )
            assertEquals(
                ExecutorOutcome.RECIPE_UNRESOLVED,
                result.executionDiagnostics.executionFailure?.outcome
            )
            assertEquals(
                listOf(Path.of("svc-a/Foo.java")),
                result.changedFiles,
                "Stage 0's already-applied change must survive a subsequent terminal failure"
            )
            assertTrue(
                Path.of("svc-a/Foo.java") in result.rawDiffs,
                "Stage 0's diff must survive a subsequent terminal failure"
            )
            assertEquals(
                2,
                result.executionDiagnostics.executorAttempts.size,
                "Both Stage 0's attempt and the fallback's attempt must be preserved"
            )
            assertTrue(stage0Attempt in result.executionDiagnostics.executorAttempts)
        }
    })
