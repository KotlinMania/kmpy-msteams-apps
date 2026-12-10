// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/plugins/metadata.py
package io.github.kotlinmania.msteams.apps.plugins

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import kotlin.reflect.KClass

const val PLUGIN_METADATA_KEY: String = "teams:plugin"

/**
 * Plugin metadata.
 */
data class PluginOptions(
    val name: String? = null,
    val version: String? = null,
    val description: String? = null,
)

private val pluginMetadataRegistry: MutableMap<KClass<*>, PluginOptions> = mutableMapOf()

/**
 * Register plugin metadata for a plugin class.
 */
fun registerPluginMetadata(
    cls: KClass<*>,
    name: String? = null,
    version: String? = null,
    description: String? = null,
): PluginOptions {
    val options =
        PluginOptions(
            name = name ?: cls.simpleName ?: "Plugin",
            version = version ?: "0.0.0",
            description = description.orEmpty(),
        )
    pluginMetadataRegistry[cls] = options
    return options
}

/**
 * Get plugin metadata from a plugin class.
 */
fun getMetadata(cls: KClass<*>): PluginOptions =
    pluginMetadataRegistry[cls]
        ?: throw IllegalArgumentException("type ${cls.simpleName} is not a valid plugin")

/**
 * Get plugin metadata from a plugin instance, falling back to class defaults when unregistered.
 */
fun getPluginMetadata(plugin: PluginBase): PluginOptions =
    pluginMetadataRegistry[plugin::class]
        ?: PluginOptions(
            name = plugin::class.simpleName ?: "Plugin",
            version = "0.0.0",
            description = "",
        )

typealias PluginEventName = String

/**
 * Information associated with a plugin event.
 */
data class EventMetadata(
    val name: PluginEventName,
)

/**
 * Information associated with a plugin dependency.
 */
open class DependencyMetadata(
    open val name: String? = null,
    open val optional: Boolean? = false,
)

class StorageDependencyOptions(
    override val optional: Boolean? = false,
) : DependencyMetadata(name = "storage", optional = optional)

class PluginDependencyOptions(
    override val name: String? = null,
    override val optional: Boolean? = null,
) : DependencyMetadata(name = name, optional = optional)

typealias DependencyOptions = DependencyMetadata
