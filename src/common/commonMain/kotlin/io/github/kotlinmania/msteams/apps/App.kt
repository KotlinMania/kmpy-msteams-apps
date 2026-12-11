// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/app.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.kmpy.lang.PyDeprecationWarning
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyOs
import io.github.kotlinmania.kmpy.lang.PyWarnings
import io.github.kotlinmania.kmpy.lang.pyAsync
import io.github.kotlinmania.kmpy.lang.pyAwait
import io.github.kotlinmania.kmpy.lang.pyGetAttr
import io.github.kotlinmania.msteams.api.activities.ActivityParams
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivityInput
import io.github.kotlinmania.msteams.api.auth.ClientCredentials
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.FederatedIdentityCredentials
import io.github.kotlinmania.msteams.api.auth.ManagedIdentityCredentials
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.auth.TokenCredentials
import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.clients.ApiClient
import io.github.kotlinmania.msteams.api.clients.ApiClientSettings
import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.AgenticIdentity
import io.github.kotlinmania.msteams.api.models.ConversationAccount
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.apps.auth.TokenValidator
import io.github.kotlinmania.msteams.apps.auth.validateRemoteFunctionRequest
import io.github.kotlinmania.msteams.apps.contexts.FunctionContext
import io.github.kotlinmania.msteams.apps.events.ActivityEvent
import io.github.kotlinmania.msteams.apps.events.ErrorEvent
import io.github.kotlinmania.msteams.apps.events.EventType
import io.github.kotlinmania.msteams.apps.events.StartEvent
import io.github.kotlinmania.msteams.apps.events.StopEvent
import io.github.kotlinmania.msteams.apps.events.isRegisteredEvent
import io.github.kotlinmania.msteams.apps.http.FastAPIAdapter
import io.github.kotlinmania.msteams.apps.http.HttpRequest
import io.github.kotlinmania.msteams.apps.http.HttpResponse
import io.github.kotlinmania.msteams.apps.http.HttpRouteHandler
import io.github.kotlinmania.msteams.apps.http.HttpServer
import io.github.kotlinmania.msteams.apps.http.HttpServerAdapter
import io.github.kotlinmania.msteams.apps.plugins.PluginBase
import io.github.kotlinmania.msteams.apps.plugins.PluginStartEvent
import io.github.kotlinmania.msteams.apps.routing.ActivityContext
import io.github.kotlinmania.msteams.apps.routing.ActivityHandlerMixin
import io.github.kotlinmania.msteams.apps.routing.ActivityRouter
import io.github.kotlinmania.msteams.apps.socketmode.SocketModeAdapter
import io.github.kotlinmania.msteams.apps.socketmode.SocketModeOptions
import io.github.kotlinmania.msteams.apps.state.TurnStateLoader
import io.github.kotlinmania.msteams.apps.state.createStateLoader
import io.github.kotlinmania.msteams.apps.utils.GraphServiceClient
import io.github.kotlinmania.msteams.apps.utils.createGraphClient
import io.github.kotlinmania.msteams.apps.utils.deriveGraphBaseUrl
import io.github.kotlinmania.msteams.cards.AdaptiveCard
import io.github.kotlinmania.msteams.common.events.EventEmitter
import io.github.kotlinmania.msteams.common.http.Client
import io.github.kotlinmania.msteams.common.http.ClientOptions
import io.github.kotlinmania.msteams.common.storage.LocalStorage
import io.github.kotlinmania.msteams.common.storage.Storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import io.github.kotlinmania.msteams.api.auth.fromName as cloudFromName

const val VERSION: String = "2.2.1"
const val USER_AGENT: String = "teams.py[apps]/$VERSION"

private val appLogger: PyLogger = PyLogging.getLogger("apps.app")

private const val TWO_ARGUMENT_REPLY_DEPRECATION: String =
    "The two-argument form `reply(conversation_id, activity)` is deprecated " +
        "and will be removed in a future release. " +
        "Use `send(conversation_id, activity)` for a top-level message, " +
        "or `reply(conversation_id, message_id, activity)` to reply in a reply chain (thread)."

/**
 * The main Teams application orchestrator.
 *
 * Manages plugins, tokens, HTTP/SocketMode transports, routing, OAuth flows,
 * and application lifecycle for Microsoft Teams apps.
 */
@Suppress("TooManyFunctions")
open class App(
    options: AppOptions = emptyMap(),
    tokenHttpClient: AsyncClient? = null,
) : ActivityHandlerMixin {
    val options: InternalAppOptions = InternalAppOptions.fromTypeddict(options)
    val cloud: CloudEnvironment
    val storage: Storage<String, Any?>
    private var stateLoader: TurnStateLoader?
    val httpClient: Client
    private val eventsBacking: EventEmitter<CharSequence> = EventEmitter()
    private val routerBacking: ActivityRouter = ActivityRouter()
    private val oauthRegistry: OAuthFlowRegistry = OAuthFlowRegistry()
    val credentials: Any?
    private val tokenManager: TokenManager
    private val tokenProviderBacking: AppTokenProvider
    val container: Container
    val api: ApiClient
    private val socketModeBacking: SocketModeAdapter?
    val server: HttpServer
    private var portBacking: Int? = null
    private var initialized: Boolean = false
    val activityProcessor: ActivityProcessor
    val eventManager: EventManager
    private val pluginProcessor: PluginProcessor
    val plugins: List<PluginBase>
    val entraTokenValidator: TokenValidator?

    constructor(
        clientId: String? = null,
        clientSecret: String? = null,
        tenantId: String? = null,
        applicationIdUri: String? = null,
        token: Any? = null,
        managedIdentityClientId: String? = null,
        storage: Storage<String, Any?>? = null,
        state: Any? = null,
        serviceUrl: String? = null,
        client: Any? = null,
        apiClientSettings: ApiClientSettings? = null,
        httpServerAdapter: HttpServerAdapter? = null,
        socketMode: Any? = null,
        messagingEndpoint: String = "/api/messages",
        defaultConnectionName: String? = null,
        fetchUserToken: Boolean? = null,
        dangerouslyAllowUnauthenticatedRequests: Boolean? = null,
        plugins: List<PluginBase> = emptyList(),
        cloud: CloudEnvironment? = null,
        telemetry: AppTelemetryOptions? = null,
        tokenHttpClient: AsyncClient? = null,
    ) : this(
        options =
            buildMap {
                clientId?.let { put("client_id", it) }
                clientSecret?.let { put("client_secret", it) }
                tenantId?.let { put("tenant_id", it) }
                applicationIdUri?.let { put("application_id_uri", it) }
                token?.let { put("token", it) }
                managedIdentityClientId?.let { put("managed_identity_client_id", it) }
                storage?.let { put("storage", it) }
                state?.let { put("state", it) }
                serviceUrl?.let { put("service_url", it) }
                client?.let { put("client", it) }
                apiClientSettings?.let { put("api_client_settings", it) }
                httpServerAdapter?.let { put("http_server_adapter", it) }
                socketMode?.let { put("socket_mode", it) }
                put("messaging_endpoint", messagingEndpoint)
                defaultConnectionName?.let { put("default_connection_name", it) }
                fetchUserToken?.let { put("fetch_user_token", it) }
                dangerouslyAllowUnauthenticatedRequests?.let {
                    put("dangerously_allow_unauthenticated_requests", it)
                }
                if (plugins.isNotEmpty()) {
                    put("plugins", plugins)
                }
                cloud?.let { put("cloud", it) }
                telemetry?.let { put("telemetry", it) }
            },
        tokenHttpClient = tokenHttpClient,
    )

    init {
        val cloudEnvName = PyOs.getenv("CLOUD")
        cloud = this.options.cloud ?: if (!cloudEnvName.isNullOrEmpty()) cloudFromName(cloudEnvName) else PUBLIC

        storage = this.options.storage ?: LocalStorage()
        stateLoader = createStateLoader(this.options.state, storage)
        httpClient = initHttpClient()
        credentials = initCredentials()

        tokenManager =
            TokenManager(
                credentials = credentials,
                cloud = cloud,
                httpClient = tokenHttpClient,
            )
        tokenProviderBacking = AppTokenProvider(tokenManager, cloud)

        container = Container()
        container.setProvider("storage", ObjectProvider(storage))

        val serviceUrl =
            (
                this.options.serviceUrl
                    ?: PyOs.getenv("SERVICE_URL")
                    ?: "https://smba.trafficmanager.net/teams"
            ).trimEnd('/')

        api =
            ApiClient(
                serviceUrl = serviceUrl,
                options = httpClient.clone(shareHttp = true),
                apiClientSettings = this.options.apiClientSettings,
                cloud = cloud,
                tokenProvider = tokenProviderBacking,
            )

        socketModeBacking = buildSocketMode()
        val adapter: HttpServerAdapter = socketModeBacking ?: this.options.httpServerAdapter ?: FastAPIAdapter()
        server = HttpServer(adapter, messagingEndpoint = this.options.messagingEndpoint)
        container.setProvider("HttpServer", ObjectProvider(server))

        activityProcessor =
            ActivityProcessor(
                router = routerBacking,
                id = id,
                storage = storage,
                defaultConnectionName = this.options.defaultConnectionName,
                httpClient = httpClient,
                tokenProvider = tokenProviderBacking,
                getAppGraphToken = ::getGraphToken,
                getAgenticGraphToken = ::getAgenticGraphToken,
                apiClientSettings = this.options.apiClientSettings,
                cloud = cloud,
                graphBaseUrlRoot = deriveGraphBaseUrl(cloud),
                fetchUserToken = this.options.fetchUserToken,
                agent365BaggageOptions = this.options.telemetry?.get("agent365"),
                stateLoader = stateLoader,
                oauthRegistry = oauthRegistry,
            )
        eventManager = EventManager(eventsBacking)
        activityProcessor.eventManager = eventManager
        pluginProcessor = PluginProcessor(container, eventManager, eventsBacking, activityProcessor)
        this.plugins = pluginProcessor.initializePlugins(this.options.plugins)

        val oauthHandlers =
            OauthHandlers(
                defaultConnectionName = this.options.defaultConnectionName,
                eventEmitter = eventsBacking,
                oauthRegistry = oauthRegistry,
            )
        onSigninTokenExchange { ctx -> oauthHandlers.signInTokenExchange(ctx) }
        onSigninVerifyState { ctx -> oauthHandlers.signInVerifyState(ctx) }
        onSigninFailure { ctx -> oauthHandlers.signInFailure(ctx) }

        val credClientId = credentials?.let { pyGetAttr(it, "client_id", defaultValue = null) as? String }
        val credTenantId = credentials?.let { pyGetAttr(it, "tenant_id", defaultValue = null) as? String }
        entraTokenValidator =
            if (!credClientId.isNullOrEmpty()) {
                TokenValidator.forEntra(
                    appId = credClientId,
                    tenantId = credTenantId,
                    applicationIdUri = this.options.applicationIdUri,
                    cloud = cloud,
                    httpClient = tokenHttpClient,
                )
            } else {
                null
            }
    }

    val port: Int?
        get() = portBacking

    val events: EventEmitter<CharSequence>
        get() = eventsBacking

    override val router: ActivityRouter
        get() = routerBacking

    val id: String?
        get() = credentials?.let { pyGetAttr(it, "client_id", defaultValue = null) as? String }

    val tokenProvider: AppTokenProvider
        get() = tokenProviderBacking

    val socketMode: SocketModeAdapter?
        get() = socketModeBacking

    private fun buildSocketMode(): SocketModeAdapter? {
        val option = options.socketMode
        if (option == null || option == false) {
            return null
        }
        if (options.httpServerAdapter != null) {
            throw IllegalArgumentException(
                "socket_mode and http_server_adapter are mutually exclusive: Socket Mode replaces the " +
                    "inbound HTTP transport, so a custom server adapter would never receive activities.",
            )
        }
        if (cloud != PUBLIC) {
            throw IllegalArgumentException(
                "Socket Mode is not supported in this cloud environment. Use the HTTP inbound transport instead.",
            )
        }
        val socketOptions = if (option is SocketModeOptions) option else SocketModeOptions()
        return SocketModeAdapter(
            options = socketOptions,
            processActivity = ::processActivityEvent,
            getAppToken = ::getBotToken,
            messagingEndpoint = options.messagingEndpoint,
            clientId = id,
            onError = { error -> onSocketModeError(error) },
        )
    }

    private fun onSocketModeError(error: Throwable) {
        eventsBacking.emit("error", ErrorEvent(error = error, context = mapOf("method" to "socket_mode")))
    }

    suspend fun initialize() {
        if (initialized) {
            appLogger.warning("App is already initialized")
            return
        }
        try {
            for (plugin in plugins) {
                pluginProcessor.inject(plugin)
                plugin.onInit()
            }

            server.onRequest = ::processActivityEvent
            server.initialize(
                credentials = credentials,
                cloud = cloud,
                dangerouslyAllowUnauthenticatedRequests = options.dangerouslyAllowUnauthenticatedRequests,
            )

            initialized = true
            appLogger.info("Teams app initialized successfully")
        } catch (error: Exception) {
            appLogger.error("Failed to initialize app: $error")
            eventsBacking.emit("error", ErrorEvent(error = error, context = mapOf("method" to "initialize")))
            throw error
        }
    }

    internal suspend fun processActivityEvent(event: ActivityEvent): InvokeResponse<Any?> {
        eventManager.onActivity(event)
        return activityProcessor.processActivity(plugins, event)
    }

    suspend fun start(port: Int? = null) {
        portBacking = port ?: (PyOs.getenv("PORT")?.toIntOrNull() ?: 3978)
        val resolvedPort = checkNotNull(portBacking)

        try {
            if (!initialized) {
                initialize()
            }

            appLogger.info("Teams app started successfully")
            eventsBacking.emit("start", StartEvent(port = resolvedPort))

            val startEvent = PluginStartEvent(port = resolvedPort)
            coroutineScope {
                val pluginJobs = plugins.map { plugin -> async { plugin.onStart(startEvent) } }
                val serverJob = async { server.adapter.start(resolvedPort) }
                (pluginJobs + serverJob).awaitAll()
            }
        } catch (error: CancellationException) {
            appLogger.info("Teams app shutting down")
            try {
                stopPlugins()
            } finally {
                eventsBacking.emit("stop", StopEvent())
            }
            throw error
        } catch (error: Exception) {
            appLogger.error("Failed to start app: $error")
            eventsBacking.emit(
                "error",
                ErrorEvent(error = error, context = mapOf("method" to "start", "port" to resolvedPort)),
            )
            throw error
        }
    }

    suspend fun stop() {
        try {
            server.adapter.stop()
            stopPlugins()
            appLogger.info("Teams app stopped")
            eventsBacking.emit("stop", StopEvent())
        } catch (error: Exception) {
            appLogger.error("Failed to stop app: $error")
            eventsBacking.emit("error", ErrorEvent(error = error, context = mapOf("method" to "stop")))
            throw error
        }
    }

    suspend fun send(
        conversationId: String,
        activity: Any,
        serviceUrl: String? = null,
        agenticIdentity: AgenticIdentity? = null,
    ): SentActivity =
        sendActivity(
            conversationId = conversationId,
            activity = activity,
            serviceUrl = serviceUrl,
            agenticIdentity = agenticIdentity,
        )

    private suspend fun sendActivity(
        conversationId: String,
        activity: Any,
        serviceUrl: String? = null,
        agenticIdentity: AgenticIdentity? = null,
        replyChainId: String? = null,
    ): SentActivity {
        if (!initialized) {
            throw IllegalArgumentException("app not initialized - call app.initialize() or app.start() first")
        }
        val appId = id ?: throw IllegalArgumentException("app credentials not configured")

        val conversationRef =
            ConversationReference(
                channelId = "msteams",
                serviceUrl = serviceUrl ?: api.serviceUrl,
                bot = Account(id = appId),
                conversation = ConversationAccount(id = conversationId),
            )

        val params: ActivityParams =
            when (activity) {
                is String -> MessageActivityInput(text = activity)
                is AdaptiveCard -> MessageActivityInput().addCard(activity)
                is ActivityParams -> activity
                else -> throw IllegalArgumentException("Unsupported activity type: $activity")
            }

        return sendOrUpdateActivity(
            api = api,
            activity = params,
            ref = conversationRef,
            agenticIdentity = agenticIdentity,
            replyChainId = replyChainId,
        )
    }

    fun getAgenticIdentity(
        agenticAppId: String? = null,
        agenticUserId: String? = null,
        tenantId: String? = null,
        agenticAppBlueprintId: String? = null,
    ): AgenticIdentity {
        val resolvedTenantId =
            tenantId ?: (credentials?.let { pyGetAttr(it, "tenant_id", defaultValue = null) as? String })
                ?: throw IllegalArgumentException("tenant_id is required to get an agentic identity")
        val resolvedBlueprintId =
            agenticAppBlueprintId ?: id
                ?: throw IllegalArgumentException("agentic_app_blueprint_id is required to get an agentic identity")
        return AgenticIdentity(
            agenticAppBlueprintId = resolvedBlueprintId,
            agenticAppId = agenticAppId,
            agenticUserId = agenticUserId,
            tenantId = resolvedTenantId,
        )
    }

    suspend fun reply(
        conversationId: String,
        messageId: String,
        activity: Any,
        serviceUrl: String? = null,
        agenticIdentity: AgenticIdentity? = null,
    ): SentActivity {
        if (conversationId.isBlank()) {
            throw IllegalArgumentException("conversation_id must be a non-empty string")
        }
        if (messageId.isBlank()) {
            throw IllegalArgumentException("message_id must be a non-empty string")
        }
        return sendActivity(
            conversationId = conversationId,
            activity = activity,
            serviceUrl = serviceUrl,
            agenticIdentity = agenticIdentity,
            replyChainId = messageId,
        )
    }

    @Deprecated("Use send(conversationId, activity) or reply(conversationId, messageId, activity)")
    suspend fun reply(
        conversationId: String,
        activity: Any,
        serviceUrl: String? = null,
        agenticIdentity: AgenticIdentity? = null,
    ): SentActivity {
        PyWarnings.warn(TWO_ARGUMENT_REPLY_DEPRECATION, ::PyDeprecationWarning, stacklevel = 2)
        return send(
            conversationId = conversationId,
            activity = activity,
            serviceUrl = serviceUrl,
            agenticIdentity = agenticIdentity,
        )
    }

    fun use(middleware: suspend (ActivityContext<Activity>) -> Unit) {
        router.addHandler({ true }) { ctx ->
            middleware(ctx)
            null
        }
    }

    fun addOauthFlow(
        connectionName: String,
        oauthCardText: String = DEFAULT_OAUTH_CARD_TEXT,
        signInButtonText: String = DEFAULT_SIGN_IN_BUTTON_TEXT,
    ): OAuthFlow {
        val flow =
            oauthRegistry.add(
                OAuthFlow(
                    connectionName = connectionName,
                    oauthCardText = oauthCardText,
                    signInButtonText = signInButtonText,
                ),
            )
        enableStateForOauthIfUnset()
        return flow
    }

    private fun enableStateForOauthIfUnset() {
        if (options.state != null || stateLoader != null) {
            return
        }
        stateLoader = createStateLoader(true, storage)
        activityProcessor.stateLoader = stateLoader
        appLogger.debug(
            "Enabled per-turn state because an OAuth flow was registered and no state option was set. " +
                "Pass state=False to opt out, or state=True/StateOptions to choose the storage.",
        )
    }

    fun getOauthFlow(connectionName: String): OAuthFlow {
        val flow = oauthRegistry.get(connectionName)
        if (flow == null) {
            val registered =
                oauthRegistry.values().joinToString(", ") { it.connectionName }.ifEmpty { "<none>" }
            throw IllegalArgumentException(
                "No OAuth flow registered for connection '$connectionName'. Registered connections: $registered.",
            )
        }
        return flow
    }

    private fun initHttpClient(): Client {
        val uaOptions = ClientOptions(headers = mapOf("User-Agent" to USER_AGENT))
        val clientOpt = options.client
        return when (clientOpt) {
            is Client -> clientOpt.clone(uaOptions, shareHttp = true)
            is ClientOptions -> Client(clientOpt).clone(uaOptions)
            else -> Client(uaOptions)
        }
    }

    private fun initCredentials(): Any? {
        val clientId = options.clientId ?: PyOs.getenv("CLIENT_ID")
        val clientSecret = options.clientSecret ?: PyOs.getenv("CLIENT_SECRET")
        val tenantId = options.tenantId ?: PyOs.getenv("TENANT_ID")
        val token = options.token
        val managedIdentityClientId = options.managedIdentityClientId ?: PyOs.getenv("MANAGED_IDENTITY_CLIENT_ID")

        appLogger.debug("Using CLIENT_ID: $clientId")
        if (tenantId.isNullOrEmpty()) {
            appLogger.warning("TENANT_ID is not set, assuming multi-tenant app")
        } else {
            appLogger.debug("Using TENANT_ID: $tenantId (assuming single-tenant app)")
        }

        if (!clientId.isNullOrEmpty() && !clientSecret.isNullOrEmpty()) {
            appLogger.debug("Using client secret for auth")
            return ClientCredentials(clientId = clientId, clientSecret = clientSecret, tenantId = tenantId)
        }

        if (!clientId.isNullOrEmpty() && token != null) {
            return TokenCredentials(clientId = clientId, tenantId = tenantId, token = token)
        }

        if (!clientId.isNullOrEmpty()) {
            if (managedIdentityClientId == "system") {
                appLogger.debug("Using Federated Identity Credentials with system-assigned managed identity")
                return FederatedIdentityCredentials(
                    clientId = clientId,
                    managedIdentityType = "system",
                    managedIdentityClientId = null,
                    tenantId = tenantId,
                )
            }
            if (!managedIdentityClientId.isNullOrEmpty() && managedIdentityClientId != clientId) {
                appLogger.debug("Using Federated Identity Credentials with user-assigned managed identity")
                return FederatedIdentityCredentials(
                    clientId = clientId,
                    managedIdentityType = "user",
                    managedIdentityClientId = managedIdentityClientId,
                    tenantId = tenantId,
                )
            }
            appLogger.debug("Using user-assigned managed identity (direct)")
            return ManagedIdentityCredentials(
                clientId = managedIdentityClientId ?: clientId,
                tenantId = tenantId,
            )
        }

        return null
    }

    fun onEvent(eventType: EventType, handler: (Any?) -> Any?) {
        if (!isRegisteredEvent(eventType)) {
            appLogger.info("Event type '$eventType' is not a registered type.")
        }
        eventsBacking.on(eventType, handler)
    }

    fun page(name: String, dirPath: String, pagePath: String? = null) {
        server.adapter.serveStatic(pagePath ?: "/$name", dirPath)
    }

    fun tab(name: String, path: String) {
        page(name, dirPath = path, pagePath = "/tabs/$name/")
    }

    @Suppress("UNCHECKED_CAST")
    fun func(name: String, handler: suspend (FunctionContext<Any?>) -> Any?) {
        val endpointName = name.replace("_", "-")
        appLogger.debug("Generated endpoint name for function '$name': $endpointName")

        server.adapter.registerRoute(
            "POST",
            "/api/functions/$endpointName",
            object : HttpRouteHandler {
                override suspend fun invoke(request: HttpRequest): HttpResponse {
                    val headers = (request["headers"] as? Map<String, String>).orEmpty()
                    val (clientContext, error) = validateRemoteFunctionRequest(headers, entraTokenValidator)
                    if (error != null || clientContext == null) {
                        return mapOf("status" to 401, "body" to mapOf("detail" to (error ?: "unauthorized")))
                    }
                    val ctx =
                        FunctionContext<Any?>(
                            appSessionId = clientContext.appSessionId,
                            tenantId = clientContext.tenantId,
                            userId = clientContext.userId,
                            userName = clientContext.userName,
                            pageId = clientContext.pageId,
                            authToken = clientContext.authToken,
                            appId = clientContext.appId,
                            teamId = clientContext.teamId,
                            messageId = clientContext.messageId,
                            channelId = clientContext.channelId,
                            chatId = clientContext.chatId,
                            meetingId = clientContext.meetingId,
                            subPageId = clientContext.subPageId,
                            resolvedConversationId = clientContext.resolvedConversationId,
                            id = id,
                            api = api,
                            data = request["body"],
                        )
                    val result = handler(ctx)
                    return mapOf("status" to 200, "body" to result)
                }
            },
        )
    }

    private suspend fun stopPlugins() {
        for (plugin in plugins.reversed()) {
            plugin.onStop()
        }
    }

    private suspend fun getBotToken(): TokenProtocol? =
        tokenProviderBacking.getAppTokenAsync()

    private suspend fun getGraphToken(tenantId: String? = null): TokenProtocol? {
        val resolvedTenant =
            tenantId
                ?: (credentials?.let { pyGetAttr(it, "tenant_id", defaultValue = null) as? String })
                ?: DEFAULT_TENANT_FOR_GRAPH_TOKEN
        return pyAwait(tokenProviderBacking.getAppToken(cloud.graphScope, resolvedTenant)) as? TokenProtocol
    }

    private suspend fun getAgenticGraphToken(
        identity: AgenticIdentity,
        tenantId: String? = null,
    ): TokenProtocol? {
        val agenticAppId = identity.agenticAppId
        val agenticUserId = identity.agenticUserId
        if (agenticAppId.isNullOrEmpty() || agenticUserId.isNullOrEmpty()) {
            return null
        }
        return pyAwait(
            tokenProviderBacking.getAgenticUserToken(
                scope = cloud.graphScope,
                agenticAppId = agenticAppId,
                agenticUserId = agenticUserId,
                tenantId = identity.tenantId ?: tenantId,
            ),
        ) as? TokenProtocol
    }

    fun getAppGraph(tenantId: String? = null): GraphServiceClient =
        createGraphClient(
            token = { pyAsync { getGraphToken(tenantId) } },
            cloud = cloud,
        )
}
