package io.github.skhokhlov.rewriterunner.recipe

/**
 * The active recipe, a named sub-recipe, or a recipe artifact could not be resolved (ADR 0011).
 *
 * Deliberately a distinct type — rather than a bare [IllegalArgumentException] — so the
 * post-plugin execution seam can classify this failure as [io.github.skhokhlov.rewriterunner.ExecutorOutcome.RECIPE_UNRESOLVED]
 * without matching on message text (ADR 0012). It extends [IllegalArgumentException] so existing
 * "recipe not found" callers that check `is IllegalArgumentException` keep working unchanged.
 */
internal class RecipeResolutionException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)
