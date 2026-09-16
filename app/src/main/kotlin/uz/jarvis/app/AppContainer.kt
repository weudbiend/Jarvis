package uz.jarvis.app

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uz.jarvis.core.accessibility.AccessibilityController
import uz.jarvis.core.accessibility.JarvisAccessibilityService
import uz.jarvis.core.accessibility.ScreenCapture
import uz.jarvis.core.accessibility.tools.ClickElementTool
import uz.jarvis.core.accessibility.tools.FindElementTool
import uz.jarvis.core.accessibility.tools.GlobalActionTool
import uz.jarvis.core.accessibility.tools.LongClickElementTool
import uz.jarvis.core.accessibility.tools.ReadScreenTool
import uz.jarvis.core.accessibility.tools.ScrollTool
import uz.jarvis.core.accessibility.tools.SwipeTool
import uz.jarvis.core.accessibility.tools.TakeScreenshotTool
import uz.jarvis.core.accessibility.tools.TypeTextTool
import uz.jarvis.core.ai.AgentContextBuilder
import uz.jarvis.core.ai.AgentLoop
import uz.jarvis.core.ai.AgentTraceRecorder
import uz.jarvis.core.ai.LocalCommandInterpreter
import uz.jarvis.core.ai.ModelRouter
import uz.jarvis.core.audio.AndroidSpeechRecognizer
import uz.jarvis.core.audio.AndroidTextToSpeech
import uz.jarvis.core.audio.EnergyGatedWakeWordDetector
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
import uz.jarvis.core.voice.JarvisVoiceInteractionService
import uz.jarvis.core.voice.VoiceSessionController
import uz.jarvis.data.local.JarvisDatabase
import uz.jarvis.data.remote.ApiClient
import uz.jarvis.data.repository.AuthRepositoryImpl
import uz.jarvis.data.repository.BackendAssistantGateway
import uz.jarvis.data.repository.BackendScreenAnalyzer
import uz.jarvis.data.repository.ConversationRepositoryImpl
import uz.jarvis.data.repository.MemoryRepositoryImpl
import uz.jarvis.data.repository.NetworkConnectivity
import uz.jarvis.data.repository.SettingsRepositoryImpl
import uz.jarvis.data.repository.UsageRepositoryImpl
import uz.jarvis.data.tools.WebSearchTool
import uz.jarvis.domain.assistant.ConversationMessage
import uz.jarvis.domain.assistant.MessageRole
import uz.jarvis.domain.permission.PermissionStatus
import uz.jarvis.domain.settings.AssistantSettings
import java.util.UUID

/**
 * The composition root.
 *
 * Wiring is explicit rather than generated: with this many Android services,
 * being able to read the whole graph in one file is worth more than the
 * boilerplate a DI framework would save (README §46 — readable code, no
 * unnecessary dependencies).
 */
class AppContainer(private val context: Context) {

    private val appScope = CoroutineScope(SupervisorJob() + DefaultDispatcherProvider.default)

    val logger = RingBufferLogger(
        delegate = AndroidLogger(verbose = BuildConfig.DEBUG),
        capacity = 500,
    )

    // ------------------------------------------------------------ foundations

    val tokenStore = SecureTokenStore(context, logger)

    private val database: JarvisDatabase = Room
        .databaseBuilder(context, JarvisDatabase::class.java, JarvisDatabase.NAME)
        // No destructive fallback: a schema change must ship a migration rather
        // than quietly deleting what the user asked JARVIS to remember
        // (master instruction §76).
        .build()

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

    val permissionState: StateFlow<List<PermissionStatus>> = permissionManager.state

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

    private val appResolver = AndroidAppResolver(context)
    private val deviceController = DeviceController(context, logger)
    private val contactsReader = ContactsReader(context)

    val accessibilityController = AccessibilityController(
        appLabelResolver = appResolver::labelFor,
        logger = logger,
    )

    private val screenCapture = ScreenCapture(context.cacheDir)

    private val screenAnalyzer = BackendScreenAnalyzer(
        api = api,
        languageProvider = { settingsState.value.language.tag },
        isOnline = connectivity::isOnline,
    )

    // ------------------------------------------------------------ tool engine

    val toolAuditLog = InMemoryToolAuditLog()

    val toolRegistry = ToolRegistry(
        listOf(
            // Screen (README §6.1)
            ReadScreenTool(accessibilityController),
            FindElementTool(accessibilityController),
            ClickElementTool(accessibilityController),
            LongClickElementTool(accessibilityController),
            TypeTextTool(accessibilityController),
            ScrollTool(accessibilityController),
            SwipeTool(accessibilityController),
            GlobalActionTool.back(accessibilityController),
            GlobalActionTool.home(accessibilityController),
            GlobalActionTool.recents(accessibilityController),
            TakeScreenshotTool(screenCapture, screenAnalyzer),
            // Apps (README §16)
            OpenAppTool(appResolver, deviceController),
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

    private val agentLoop = AgentLoop(
        gateway = BackendAssistantGateway(api, logger),
        executor = toolExecutor,
        registry = toolRegistry,
        capabilityGate = { permissionManager.grantedCapabilities() },
        uiObserver = accessibilityController,
        localInterpreter = LocalCommandInterpreter(),
        modelRouter = ModelRouter(),
        contextBuilder = AgentContextBuilder(
            memoryProvider = { memoryRepository.all() },
            shortTermProvider = { conversationId -> shortTermMemory.context(conversationId) },
        ),
        connectivity = connectivity,
        settingsProvider = { settingsRepository.current() },
        traceRecorder = agentTraces,
        logger = logger,
    )

    // ------------------------------------------------------------------ voice

    val speechRecognizer = AndroidSpeechRecognizer(context)

    val textToSpeech = AndroidTextToSpeech(context)

    private val wakeWordDetector = EnergyGatedWakeWordDetector(
        context = context,
        recognizer = speechRecognizer,
        wakeWordProvider = { settingsState.value.voice.wakeWord },
        languageTagProvider = { settingsState.value.language.tag },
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

    val diagnosticsExporter = DiagnosticsExporter(
        logger = logger,
        appVersion = BuildConfig.VERSION_NAME,
        buildIdentifier = BuildConfig.BUILD_IDENTIFIER,
        androidRelease = deviceController.androidRelease,
        sdkInt = android.os.Build.VERSION.SDK_INT,
        deviceManufacturer = android.os.Build.MANUFACTURER,
        deviceModel = android.os.Build.MODEL,
    )

    /** Keeps the foreground wake-word service in step with the user's setting. */
    fun observeWakeWordPreference() {
        appScope.launch {
            settingsRepository.observe().collect { settings ->
                if (settings.voice.wakeWordEnabled && permissionManager.isGranted(
                        uz.jarvis.domain.permission.DeviceCapability.MICROPHONE,
                    )
                ) {
                    uz.jarvis.core.voice.JarvisAssistantService.start(context)
                } else {
                    uz.jarvis.core.voice.JarvisAssistantService.stop(context)
                }
            }
        }
    }

    private fun smsManager(): android.telephony.SmsManager? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            context.getSystemService(android.telephony.SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            android.telephony.SmsManager.getDefault()
        }

    private companion object {
        const val TAG = "AppContainer"
    }
}
