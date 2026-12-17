package io.github.skhokhlov.rewriterunner

import java.nio.file.Path
import org.openrewrite.Result

/**
 * The result of a single [RewriteRunner] invocation.
 *
 * @property results The raw OpenRewrite [Result] list produced by an explicit in-process LST run.
 *   Forked execution deliberately leaves this empty so LST graphs never return to the coordinator.
 * @property changedFiles Paths of files that were written to disk during this run.
 *   Empty when [RewriteRunner.Builder.dryRun] is `true` or when [results] is empty.
 * @property projectDir The project directory that was analysed, for reference.
 * @property rawDiffs Unified diffs keyed by relative file path. Populated by the official plugin
 *   and by the default forked LST worker.
 * @property executionDiagnostics Diagnostic info about which execution path produced
 *   the run. See [ExecutionDiagnostics] and [UsedExecutionStage] for details.
 */
data class RunResult(
    val results: List<Result>,
    val changedFiles: List<Path>,
    val projectDir: Path,
    val rawDiffs: Map<Path, String> = emptyMap(),
    val executionDiagnostics: ExecutionDiagnostics
) {
    /** `true` when the recipe produced at least one change, regardless of whether
     *  changes were written to disk. */
    val hasChanges: Boolean get() = results.isNotEmpty() || rawDiffs.isNotEmpty()

    /** Number of source files changed by the recipe. */
    val changeCount: Int get() = results.size + rawDiffs.size

    /**
     * `true` when this run failed: either a terminal execution failure
     * ([ExecutionDiagnostics.executionFailure]) or a partial disk-apply failure
     * ([ExecutionDiagnostics.writeOutcome]). This is the single aggregate callers should check
     * (ADR 0012) instead of inspecting each failure kind separately.
     */
    val failed: Boolean
        get() = executionDiagnostics.executionFailure != null ||
            executionDiagnostics.writeOutcome.failed

    /**
     * Returns this [RunResult] unchanged when [failed] is `false`; otherwise throws
     * [RewriteExecutionException] carrying this result, for callers who prefer fail-fast over
     * checking [failed] themselves.
     */
    fun orThrow(): RunResult {
        if (!failed) return this
        val reasons = buildList {
            executionDiagnostics.executionFailure?.let {
                add(it.message ?: "LST execution failed: ${it.outcome}")
            }
            if (executionDiagnostics.writeOutcome.failed) {
                add(
                    "${executionDiagnostics.writeOutcome.failures.size} change(s) " +
                        "could not be applied to disk"
                )
            }
        }
        throw RewriteExecutionException(reasons.joinToString("; "), this)
    }
}
