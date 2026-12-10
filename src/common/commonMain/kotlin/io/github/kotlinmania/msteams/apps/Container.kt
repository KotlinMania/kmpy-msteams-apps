// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/container.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

/**
 * Simple object provider returning a fixed instance.
 */
class ObjectProvider<out T>(
    private val instance: T,
) {
    operator fun invoke(): T = instance
}

/**
 * Dependency injection container for Teams application providers and configuration.
 */
open class Container {
    private val configBacking: MutableMap<String, Any?> = linkedMapOf()
    private val providers: MutableMap<String, () -> Any?> = linkedMapOf()

    val config: Map<String, Any?>
        get() = configBacking.toMap()

    fun setProvider(
        name: String,
        provider: () -> Any?,
    ) {
        providers[name] = provider
    }

    fun setProvider(
        name: String,
        provider: ObjectProvider<Any?>,
    ) {
        providers[name] = { provider.invoke() }
    }

    fun getProvider(name: String): (() -> Any?)? = providers[name]

    fun registerProvider(
        name: String,
        provider: () -> Any?,
    ) {
        providers[name] = provider
    }

    fun registerProvider(
        name: String,
        provider: ObjectProvider<Any?>,
    ) {
        providers[name] = { provider.invoke() }
    }

    fun resolveProvider(name: String): Any? = providers[name]?.invoke()

    fun hasProvider(name: String): Boolean = name in providers

    fun setConfig(
        key: String,
        value: Any?,
    ) {
        configBacking[key] = value
    }

    fun getConfig(key: String): Any? = configBacking[key]
}
