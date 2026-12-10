// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/routing/type_helpers.py
package io.github.kotlinmania.msteams.apps.routing

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.msteams.api.models.Activity

typealias BasicHandler<T> = suspend (ActivityContext<T>) -> Any?

typealias InvokeHandler<T, R> = suspend (ActivityContext<T>) -> Any?

typealias VoidInvokeHandler<T> = suspend (ActivityContext<T>) -> Any?

typealias GenericActivityHandler = suspend (ActivityContext<Activity>) -> Any?
