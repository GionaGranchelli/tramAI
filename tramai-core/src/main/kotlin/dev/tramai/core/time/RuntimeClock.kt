package dev.tramai.core.time

import dev.tramai.core.observation.secondary.ExperimentalTramaiInternalApi
import java.time.Clock

/** Shared UTC wall clock for runtime composition. Callers may inject a different clock. */
@ExperimentalTramaiInternalApi
fun defaultRuntimeClock(): Clock = Clock.systemUTC()
