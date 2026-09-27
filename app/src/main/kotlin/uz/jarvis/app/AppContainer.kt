package uz.jarvis.app

import android.content.Context
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uz.jarvis.core.accessibility.AccessibilityController
import uz.jarvis.core.accessibility.JarvisAccessibilityService
import uz.jarvis.core.accessibility.ScreenCapture
import uz.jarvis.core.accessibility.tools.ClickElementTool
import uz.jarvis.core.accessibility.tools.FindElementTool
import uz.jarvis.core.accessibility.tools.GlobalActionTool
import uz.jarvis.core.accessibility.tools.LongClickElementTool
import uz.jarvis.core.accessibility.tools.PressEnterTool
import uz.jarvis.core.accessibility.tools.ReadScreenTool
import uz.jarvis.core.accessibility.tools.ScrollToTextTool
import uz.jarvis.core.accessibility.tools.ScrollTool
import uz.jarvis.core.accessibility.tools.SwipeTool
import uz.jarvis.core.accessibility.tools.TakeScreenshotTool
import uz.jarvis.core.accessibility.tools.TypeTextTool
import uz.jarvis.core.ai.AgentContextBuilder
import uz.jarvis.core.ai.AgentLoop
import uz.jarvis.core.ai.AgentTraceRecorder
import uz.jarvis.core.ai.InvocationScreen
import uz.jarvis.core.ai.ModelRouter
import uz.jarvis.core.ai.ScreenVerifier
import uz.jarvis.core.audio.AndroidSpeechRecognizer
import uz.jarvis.core.audio.AndroidTextToSpeech
import uz.jarvis.core.audio.ContinuousWakeWordDetector
import uz.jarvis.core.audio.OfflineWakeWordDetector
import uz.jarvis.core.audio.PreferOfflineWakeWordDetector
import uz.jarvis.core.audio.WakeWordModelStore
import uz.jarvis.core.common.DefaultDispatcherProvider
import uz.jarvis.core.common.RingBufferLogger
import uz.jarvis.core.device.AndroidAppResolver
import uz.jarvis.core.device.ContactsReader
import uz.jarvis.core.device.DeviceController
import uz.jarvis.core.device.tools.CallContactTool
import uz.jarvis.core.device.tools.CloseAppTool
import uz.jarvis.core.device.tools.CreateCalendarEventTool
import uz.jarvis.core.device.tools.CreateReminderTool
import uz.jarvis.core.device.tools.GetCalendarTool
import uz.jarvis.core.device.tools.GetLocationTool
import uz.jarvis.core.device.tools.OpenAppTool
import uz.jarvis.core.device.tools.OpenUrlTool
import uz.jarvis.core.device.tools.SearchContactsTool
import uz.jarvis.core.device.tools.SendSmsTool
import uz.jarvis.core.device.tools.SetVolumeTool
import uz.jarvis.core.device.tools.ShareToAppTool
import uz.jarvis.core.device.tools.ToggleFlashlightTool
import uz.jarvis.core.memory.ShortTermMemory
import uz.jarvis.core.notifications.JarvisNotificationListenerService
import uz.jarvis.core.notifications.NotificationStore
import uz.jarvis.core.notifications.tools.ReadNotificationsTool
import uz.jarvis.core.permissions.AndroidPermissionManager
import uz.jarvis.core.security.AndroidLogger
import uz.jarvis.core.security.DiagnosticsExporter
import uz.jarvis.core.security.SecureTokenStore
import uz.jarvis.core.tools.ConfirmationPolicy
import uz.jarvis.core.tools.InMemoryToolAuditLog
import uz.jarvis.core.tools.ToolExecutor
import uz.jarvis.core.tools.ToolRegistry
import uz.jarvis.core.voice.AndroidAssistantMessages
import uz.jarvis.core.voice.JarvisAssistantService
import uz.jarvis.core.voice.JarvisVoiceInteractionService
import uz.jarvis.core.voice.VoiceSessionController
import uz.jarvis.data.local.JarvisDatabase
import uz.jarvis.data.remote.ApiClient
import uz.jarvis.data.repository.AuthRepositoryImpl
import uz.jarvis.data.repository.BackendAssistantGateway
import uz.jarvis.data.repository.BackendScreenAnalyzer
import uz.jarvis.data.repository.ConversationRepositoryImpl
import uz.jarvis.data.repository.MemoryRepositoryImpl
import uz.jarvis.data.repository.ProtocolRepositoryImpl
import uz.jarvis.data.repository.NetworkConnectivity
import uz.jarvis.data.repository.SettingsRepositoryImpl
import uz.jarvis.data.repository.UsageRepositoryImpl
import uz.jarvis.data.tools.ListProtocolsTool
import uz.jarvis.data.tools.SaveProtocolTool
import uz.jarvis.data.tools.WebSearchTool
import uz.jarvis.domain.assistant.ConversationMessage
import uz.jarvis.domain.assistant.MessageRole
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.permission.PermissionStatus
import uz.jarvis.domain.settings.AssistantSettings
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * The composition root.
 *
 * Wiring is explicit rather than generated: with this many Android services,
 * being able to read the whole graph in one file is worth more than the
 * boilerplate a DI framework would save (README §46 — readable code, no
 * unnecessary dependencies).
 */
class AppContainer(private val context: Context) {

    val logger = RingBufferLogger(
        delegate = AndroidLogger(verbose = BuildConfig.DEBUG),
        capacity = 500,
    )

    /**
     * Background work for the whole app.
     *
     * The handler is the point of it. This process also hosts the accessibility
     * service, the notification listener and the assistant role, and Android
     * starts it for those on its own. A coroutine launched here that throws
     * would otherwise reach the default handler and take the process with it,
     * and the user would see the accessibility service die rather than a failed
     * background job. Nothing in here is worth that.
     */
    private val appScope = CoroutineScope(
        SupervisorJob() +
            DefaultDispatcherProvider.default +
            CoroutineExceptionHandler { _, error ->
                logger.error(TAG, "Background work failed", error)
            },
    )

    // ------------------------------------------------------------ foundations

    val tokenStore = SecureTokenStore(context, logger)

    private val database: JarvisDatabase = JarvisDatabase.create(context)

    val settingsRepository = SettingsRepositoryImpl(context)

    /** Settings are read on hot paths (confirmation policy), so they are cached. */
    val settingsState: StateFlow<AssistantSettings> = settingsRepository.observe()
        .stateIn(appScope, SharingStarted.Eagerly, AssistantSettings())

    val permissionManager = AndroidPermissionManager(
        context = context,
        accessibilityServiceClass = JarvisAccessibilityService::class.java,
        notificationListenerClass = JarvisNotificationListenerService::class.java,
        voiceInteractionServiceClass = JarvisVoiceInteractionService::class.java,
    )

    /**
     * Permission state that reacts the moment the accessibility service binds.
     *
     * The manager reads the system's settings when something asks it to, which
     * means the screen kept saying "Android stopped the service" for as long as
     * nobody went away and came back — including right after the user had gone
     * and switched it on. The service publishes its own connection, so the
     * screen follows that instead of waiting to be asked.
     */
    val permissionState: StateFlow<List<PermissionStatus>> =
        combine(
            permissionManager.state,
            JarvisAccessibilityService.Connection.isConnected,
        ) { statuses, _ -> permissionManager.snapshot() }
            .stateIn(appScope, SharingStarted.Eagerly, permissionManager.state.value)

    private val connectivity = NetworkConnectivity(context)

    val api = ApiClient.create(
        baseUrl = BuildConfig.BACKEND_BASE_URL,
        tokenStore = tokenStore,
        debugLogging = BuildConfig.DEBUG,
        onUnauthorized = { logger.warn(TAG, "Session expired; signed out") },
    )

    // ----------------------------------------------------------- repositories

    val memoryRepository = MemoryRepositoryImpl(
        dao = database.memoryDao(),
        api = api,
        syncEnabled = { settingsState.value.privacy.syncMemoryToCloud },
        logger = logger,
    )
    val conversationRepository = ConversationRepositoryImpl(database.conversationDao())
    val authRepository = AuthRepositoryImpl(api, tokenStore)
    val usageRepository = UsageRepositoryImpl(api)

    val notificationStore = NotificationStore(
        retentionEnabled = { settingsState.value.privacy.storeNotificationHistory },
    ).also { store ->
        // The OS owns the listener service, so the sink is handed to it here.
        JarvisNotificationListenerService.Connection.sink = store
    }

    // --------------------------------------------------------- device plumbing

    /** Also read by the protocol editor, whose app field is a list, not a box. */
    val appResolver = AndroidAppResolver(context)

    /** Ours, so that neither the agent nor the recorder mistakes us for the task. */
    val selfPackage: String = context.packageName
    private val deviceController = DeviceController(context, logger)
    private val contactsReader = ContactsReader(context)

    val accessibilityController = AccessibilityController(
        appLabelResolver = appResolver::labelFor,
        logger = logger,
        // So that the agent reads the app the user is looking at and not the
        // panel JARVIS answers in. See ForegroundWindow.
        selfPackage = context.packageName,
    )

    private val screenCapture = ScreenCapture(context.cacheDir)

    private val screenAnalyzer = BackendScreenAnalyzer(
        api = api,
        languageProvider = { settingsState.value.language.tag },
        isOnline = connectivity::isOnline,
    )

    // ------------------------------------------------------------ tool engine

    val toolAuditLog = InMemoryToolAuditLog()

    /** The user's own commands, and where a finished plan waits to become one. */
    val protocolRepository = ProtocolRepositoryImpl(database.protocolDao(), logger)

    /**
     * The steps of the last turn that changed something.
     *
     * "Запомни это как «утро маме»" needs something to save, and what there is
     * to save is whatever the previous turn did. Held in memory only: a plan
     * nobody named is not worth a row in the database.
     */
    private val recentPlan = AtomicReference<List<ProtocolStep>>(emptyList())

    val toolRegistry = ToolRegistry(
        listOf(
            // Screen (README §6.1)
            ReadScreenTool(accessibilityController),
            FindElementTool(accessibilityController),
            ClickElementTool(accessibilityController),
            LongClickElementTool(accessibilityController),
            TypeTextTool(accessibilityController),
            PressEnterTool(accessibilityController),
            ScrollTool(accessibilityController),
            ScrollToTextTool(accessibilityController),
            SwipeTool(accessibilityController),
            GlobalActionTool.back(accessibilityController),
            GlobalActionTool.home(accessibilityController),
            GlobalActionTool.recents(accessibilityController),
            TakeScreenshotTool(screenCapture, screenAnalyzer),
            // Apps (README §16)
            OpenAppTool(appResolver, deviceController),
            ShareToAppTool(appResolver, deviceController),
            CloseAppTool(deviceController),
            OpenUrlTool(deviceController),
            // Device (README §50)
            SetVolumeTool(deviceController),
            ToggleFlashlightTool(deviceController),
            // Communication (README §13-§15)
            SearchContactsTool(contactsReader),
            CallContactTool(contactsReader, deviceController),
            SendSmsTool(contactsReader) { smsManager() },
            // Notifications (README §7)
            ReadNotificationsTool(notificationStore) {
                permissionManager.isNotificationListenerEnabled()
            },
            // Calendar, location, web (README §19, §25)
            CreateReminderTool(deviceController),
            CreateCalendarEventTool(deviceController),
            GetCalendarTool(context),
            GetLocationTool(context),
            WebSearchTool(api) { settingsState.value.language.tag },
            // The user's own commands: saving what just happened, and saying
            // what has been saved.
            SaveProtocolTool(protocolRepository, lastPlan = { recentPlan.get() }),
            ListProtocolsTool(protocolRepository),
        ),
    )

    val toolExecutor = ToolExecutor(
        registry = toolRegistry,
        capabilityGate = { permissionManager.grantedCapabilities() },
        confirmationPolicy = ConfirmationPolicy { settingsState.value.confirmationLevel },
        auditLog = toolAuditLog,
        logger = logger,
    )

    // ------------------------------------------------------------------ agent

    val shortTermMemory = ShortTermMemory()

    /** Per-execution traces for the Diagnostics screen (master instruction §57). */
    val agentTraces = AgentTraceRecorder()

    /**
     * The screen as it was when the user called JARVIS.
     *
     * Taken at the start of every turn, before the panel is up and before the
     * microphone opens, and used only when the live read has nothing to offer —
     * our own window in front, or nothing readable at all.
     */
    val screenWhenCalled = InvocationScreen(
        uiObserver = accessibilityController,
        selfPackage = context.packageName,
        logger = logger,
    )

    private val agentLoop = AgentLoop(
        gateway = BackendAssistantGateway(api, logger),
        executor = toolExecutor,
        registry = toolRegistry,
        capabilityGate = { permissionManager.grantedCapabilities() },
        uiObserver = accessibilityController,
        modelRouter = ModelRouter(),
        contextBuilder = AgentContextBuilder(
            memoryProvider = { memoryRepository.all() },
            shortTermProvider = { conversationId -> shortTermMemory.context(conversationId) },
            selfPackage = context.packageName,
            screenWhenCalled = { screenWhenCalled.latest() },
        ),
        connectivity = connectivity,
        settingsProvider = { settingsRepository.current() },
        // Tried before anything is sent anywhere: a protocol that matches
        // costs no call to a provider at all.
        protocols = { protocolRepository.all() },
        rememberPlan = { steps -> recentPlan.set(steps) },
        // Our own package, so "the app did not stay open" can be told apart
        // from "the user came back to JARVIS to say something else".
        screenVerifier = ScreenVerifier(accessibilityController, selfPackage = context.packageName),
        traceRecorder = agentTraces,
        logger = logger,
    )

    // ------------------------------------------------------------------ voice

    val speechRecognizer = AndroidSpeechRecognizer(context, logger = logger)

    val textToSpeech = AndroidTextToSpeech(context)

    /** Where the offline wake-word model lives once it has been downloaded. */
    val wakeWordModelStore = WakeWordModelStore(context, logger)

    /**
     * The wake word, silent where it can be.
     *
     * [OfflineWakeWordDetector] hears the name on the phone itself and never
     * starts the platform recogniser, which is what was playing a chime every
     * couple of seconds for as long as the wake word was switched on. It needs a
     * speech model that is downloaded rather than shipped, so
     * [ContinuousWakeWordDetector] stays as the fallback that works from the
     * first launch — and the wrapper fetches the model in the background and
     * switches over the moment it lands.
     */
    private val offlineWakeWord = OfflineWakeWordDetector(
        context = context,
        modelStore = wakeWordModelStore,
        wakeWordProvider = { settingsState.value.voice.wakeWord },
        languageTagProvider = { settingsState.value.language.tag },
        logger = logger,
    )

    private val wakeWordDetector = PreferOfflineWakeWordDetector(
        offline = offlineWakeWord,
        fallback = ContinuousWakeWordDetector(
            context = context,
            recognizer = speechRecognizer,
            wakeWordProvider = { settingsState.value.voice.wakeWord },
            languageTagProvider = { settingsState.value.language.tag },
            logger = logger,
        ),
        modelStore = wakeWordModelStore,
        logger = logger,
    )

    val voiceSession = VoiceSessionController(
        scope = appScope,
        wakeWordDetector = wakeWordDetector,
        speechRecognizer = speechRecognizer,
        textToSpeech = textToSpeech,
        agentLoop = agentLoop,
        messages = AndroidAssistantMessages(context),
        settingsProvider = { settingsRepository.current() },
        onTurnBeginning = { screenWhenCalled.capture() },
        // With the panel granted, being heard is something the user can see
        // instantly; without it, it has to be said out loud.
        hasVisibleFeedback = { DeviceCapability.OVERLAY in permissionManager.grantedCapabilities() },
        onTurnFinished = { request, reply ->
            shortTermMemory.recordUserTurn(request.conversationId, request.text)
            shortTermMemory.recordAssistantTurn(request.conversationId, reply)
            conversationRepository.append(
                request.conversationId,
                ConversationMessage(
                    id = UUID.randomUUID().toString(),
                    role = MessageRole.USER,
                    content = request.text,
                    timestampEpochMillis = System.currentTimeMillis(),
                ),
            )
            conversationRepository.append(
                request.conversationId,
                ConversationMessage(
                    id = UUID.randomUUID().toString(),
                    role = MessageRole.ASSISTANT,
                    content = reply,
                    timestampEpochMillis = System.currentTimeMillis(),
                ),
            )
        },
        logger = logger,
    )

    /**
     * What the phone can say about the server it is talking to.
     *
     * The prompt fingerprint is the useful part: the server reports which
     * prompt it is running, so "the change did not work" and "the server was
     * never updated" stop looking identical from here. Refreshed when the
     * diagnostics screen is opened; unreachable is an answer too.
     */
    private val _serverStatus = MutableStateFlow(BuildConfig.BACKEND_BASE_URL)
    val serverStatus: StateFlow<String> = _serverStatus.asStateFlow()

    suspend fun refreshServerStatus() {
        val host = BuildConfig.BACKEND_BASE_URL
        _serverStatus.value = runCatching { api.config() }.fold(
            onSuccess = { config -> "server: $host · prompt ${config.prompt ?: "not reported"}" },
            onFailure = { error -> "server: $host · unreachable (${error.javaClass.simpleName})" },
        )
    }

    /** Whether a request would even leave the phone, in one line. */
    fun sessionStatus(): String = "session: " + tokenStore.describe(System.currentTimeMillis())

    val diagnosticsExporter = DiagnosticsExporter(
        logger = logger,
        appVersion = BuildConfig.VERSION_NAME,
        buildIdentifier = BuildConfig.BUILD_IDENTIFIER,
        androidRelease = deviceController.androidRelease,
        sdkInt = android.os.Build.VERSION.SDK_INT,
        deviceManufacturer = android.os.Build.MANUFACTURER,
        deviceModel = android.os.Build.MODEL,
        sessionStatus = { sessionStatus() + "\n" + serverStatus.value },
        wakeWordStatus = {
            // The configured word first. A phone came back with "астра" in that
            // field, which made saying "Джарвис" do nothing and made passing
            // noise wake the assistant — two symptoms of one setting, and the
            // setting was nowhere in the report.
            "word=\"${settingsState.value.voice.wakeWord}\" enabled=" +
                "${settingsState.value.voice.wakeWordEnabled}\n" +
            when (val status = wakeWordModelStore.status.value) {
                is WakeWordModelStore.Status.Ready ->
                    "silent, model ${status.model.name}"
                is WakeWordModelStore.Status.Downloading ->
                    "downloading ${status.model.name} ${status.percent}%"
                is WakeWordModelStore.Status.Failed ->
                    "platform recogniser; ${status.model.name} failed: ${status.reason}"
                WakeWordModelStore.Status.Absent ->
                    "platform recogniser; no model asked for yet"
            }
        },
    )

    /**
     * Keeps the foreground wake-word service in step with the user's setting.
     *
     * Started from [init] rather than by the application class, because this
     * graph is now built on first use: nothing would call it at process start
     * any more, and the setting has to be followed from the moment there is
     * anything to follow it with.
     */
    /**
     * Closes the loop between the voice session and the wake word.
     *
     * The detector must not open the microphone while a request is using it.
     * The session already cancels the detector when a turn starts; this is the
     * belt to that pair of braces, because a cancellation that arrives a frame
     * late costs the user's whole sentence.
     */
    private fun keepWakeWordOffTheMicrophone() {
        offlineWakeWord.microphoneBusy = {
            voiceSession.state.value.microphone == uz.jarvis.core.audio.MicrophoneState.LISTENING
        }
    }

    private fun observeWakeWordPreference() {
        appScope.launch {
            settingsRepository.observe().collect { syncWakeWordService(it.voice.wakeWordEnabled) }
        }
    }

    /**
     * Starts or stops wake-word listening to match the setting.
     *
     * Android only lets a foreground service start while the app is in the
     * foreground, and this process is often started by the system instead — to
     * bind the accessibility service, for example. So a refusal here is
     * expected rather than exceptional: it is noted, and the activity calls
     * this again from onResume, where the start is allowed.
     */
    fun syncWakeWordService(
        wanted: Boolean = settingsState.value.voice.wakeWordEnabled,
    ) {
        val shouldListen = wanted &&
            permissionManager.isGranted(uz.jarvis.domain.permission.DeviceCapability.MICROPHONE)
        if (!shouldListen) {
            JarvisAssistantService.stop(context)
            return
        }
        if (!JarvisAssistantService.start(context)) {
            logger.warn(TAG, "Wake word cannot start from the background; it will start when JARVIS is opened")
        }
    }

    private fun smsManager(): android.telephony.SmsManager? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            context.getSystemService(android.telephony.SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            android.telephony.SmsManager.getDefault()
        }

    /**
     * Last in the class on purpose.
     *
     * An `init` block runs where it is written, so one placed above these
     * properties would call into fields that are still null. Everything the
     * wake-word observer touches is declared by this point.
     */
    init {
        keepWakeWordOffTheMicrophone()
        observeWakeWordPreference()
    }

    private companion object {
        const val TAG = "AppContainer"
    }
}
