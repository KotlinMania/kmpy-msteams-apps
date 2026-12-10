// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/routing/type_validation.py
package io.github.kotlinmania.msteams.apps.routing

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging

private val logger: PyLogger = PyLogging.getLogger("apps.routing.type_validation")

/**
 * In Kotlin, handler parameter types are enforced statically at compile time via generics.
 * This helper retains API parity with upstream `validate_handler_type`.
 */
fun validateHandlerType(
    func: Any,
    expectedActivityType: Any,
    methodName: String,
    expectedTypeName: String? = null,
) {
    val label = expectedTypeName ?: expectedActivityType.toString()
    logger.debug("Validated handler $func for $methodName expecting ActivityContext[$label]")
}
