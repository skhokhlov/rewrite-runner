package io.github.skhokhlov.rewriterunner.execution

import io.github.skhokhlov.rewriterunner.ExecutorOutcome
import io.github.skhokhlov.rewriterunner.recipe.RecipeResolutionException

/**
 * Classifies an exception raised while executing [LstExecutionEngine] into a typed
 * [ExecutorOutcome], so both [InProcessLstExecutor] and the forked worker (see
 * `WorkerProtocol.kt`) agree on what kind of terminal failure occurred (ADR 0012) instead of
 * each mode presenting the same cause differently.
 */
internal fun classifyExecutionFailure(t: Throwable): ExecutorOutcome = when (t) {
    is RecipeResolutionException -> ExecutorOutcome.RECIPE_UNRESOLVED
    else -> ExecutorOutcome.FAILED
}
