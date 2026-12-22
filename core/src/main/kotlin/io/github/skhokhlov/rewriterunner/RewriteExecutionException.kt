package io.github.skhokhlov.rewriterunner

/**
 * Thrown by [RunResult.orThrow] when [RunResult.failed] is `true`. Carries the full [result] so a
 * caller that prefers fail-fast can still recover every diagnostic a caller checking [RunResult.failed]
 * directly would have seen (ADR 0012).
 */
class RewriteExecutionException(message: String, val result: RunResult) : RuntimeException(message)
