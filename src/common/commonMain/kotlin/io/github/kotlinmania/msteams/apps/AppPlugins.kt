// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/app_plugins.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.pySetAttr
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.apps.events.ActivityEvent
import io.github.kotlinmania.msteams.apps.events.ErrorEvent
import io.github.kotlinmania.msteams.apps.events.isRegisteredEvent
import io.github.kotlinmania.msteams.apps.plugins.DependencyMetadata
import io.github.kotlinmania.msteams.apps.plugins.EventMetadata
import io.github.kotlinmania.msteams.apps.plugins.PluginBase
import io.github.kotlinmania.msteams.apps.plugins.PluginErrorEvent
import io.github.kotlinmania.msteams.apps.plugins.getMetadata
import io.github.kotlinmania.msteams.common.events.EventEmitter

private val pluginLogger: PyLogger = PyLogging.getLogger("apps.app_plugins")

/**
 * Processes plugins as part of the Teams app.
 *
 * Responsible for initializing plugins, injecting dependencies, and handling events.
 */
open class PluginProcessor(
    val container: Container,
    val eventManager: EventManager,
    val eventEmitter: EventEmitter<CharSequence>,
    val activityProcessor: ActivityProcessor,
) {
    private val pluginsBacking: MutableList<PluginBase> = mutableListOf()

    val plugins: List<PluginBase>
        get() = pluginsBacking.toList()

    fun initializePlugins(plugins: List<PluginBase>): List<PluginBase> {
        for (plugin in plugins) {
            val metadata = getMetadata(plugin::class)
            val name = metadata.name
            val className = plugin::class.simpleName ?: "Plugin"

            pluginLogger.debug("Initializing the plugin $className")

            if (name.isNullOrEmpty()) {
                throw IllegalArgumentException("Plugin $className missing name in metadata")
            }

            if (getPlugin(name) != null) {
                throw IllegalArgumentException("duplicate plugin $name found")
            }

            pluginsBacking.add(plugin)
            container.setProvider(name, ObjectProvider(plugin))

            if (className != name) {
                container.setProvider(className, ObjectProvider(plugin))
            }
        }

        pluginLogger.debug("Successfully initialized all plugins")
        return pluginsBacking.toList()
    }

    fun getPlugin(name: String): PluginBase? {
        for (plugin in pluginsBacking) {
            val metadata = getMetadata(plugin::class)
            if (metadata.name == name) {
                return plugin
            }
        }
        return null
    }

    /**
     * Injects dependencies and events into the plugin if it declares injectable metadata.
     */
    fun inject(plugin: PluginBase, injections: Map<String, Any> = emptyMap()) {
        for ((fieldName, meta) in injections) {
            pluginLogger.debug("Initializing the dependency $fieldName for ${plugin::class.simpleName}")
            when (meta) {
                is EventMetadata -> injectEvent(meta, plugin, fieldName)
                is DependencyMetadata -> injectDependency(meta, plugin, null, fieldName)
            }
        }
    }

    private fun injectEvent(meta: EventMetadata, plugin: PluginBase, fieldName: String) {
        when (meta.name) {
            "error" -> {
                pluginLogger.debug("Injecting the error event")
                val errorHandler: suspend (PluginErrorEvent) -> Unit = { event ->
                    eventManager.onError(ErrorEvent(error = event.error, activity = event.activity), plugins)
                }
                pySetAttr(plugin, fieldName, errorHandler)
            }
            "activity" -> {
                pluginLogger.debug("Injecting the activity event")
                val activityHandler: suspend (ActivityEvent) -> InvokeResponse<Any?> = { event ->
                    eventManager.onActivity(event)
                    activityProcessor.processActivity(plugins, event)
                }
                pySetAttr(plugin, fieldName, activityHandler)
            }
            "custom" -> {
                pluginLogger.debug("Injecting the custom event")
                val customHandler: suspend (String, Any?) -> Unit = { name, event ->
                    if (isRegisteredEvent(name)) {
                        pluginLogger.warning(
                            "event $name is reserved by core app-events but a plugin is trying to emit it",
                        )
                    } else {
                        eventEmitter.emit(name, event)
                    }
                }
                pySetAttr(plugin, fieldName, customHandler)
            }
        }
    }

    private fun injectDependency(
        meta: DependencyMetadata,
        plugin: PluginBase,
        typeName: String?,
        fieldName: String,
    ) {
        var provider = if (typeName != null) container.getProvider(typeName) else null
        if (provider == null) {
            provider = container.getProvider(fieldName)
        }
        if (provider == null) {
            if (meta.optional != true) {
                throw IllegalArgumentException(
                    "dependency of $typeName of property $fieldName not found " +
                        "but plugin ${plugin::class.simpleName} depends on it",
                )
            }
            return
        }
        val dependency = provider()
        pySetAttr(plugin, fieldName, dependency)
        pluginLogger.debug("Successfully injected the dependency $fieldName into ${plugin::class.simpleName}")
    }
}
