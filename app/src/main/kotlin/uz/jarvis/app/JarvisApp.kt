package uz.jarvis.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import uz.jarvis.core.accessibility.ActionRecorder
import uz.jarvis.core.common.CrashLog
import uz.jarvis.domain.permission.PermissionStatus
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.feature.assistant.AssistantScreen
import uz.jarvis.feature.assistant.AssistantViewModel
import uz.jarvis.feature.assistant.ConversationScreen
import uz.jarvis.feature.memory.MemoryScreen
import uz.jarvis.feature.memory.MemoryViewModel
import uz.jarvis.feature.permissions.PermissionCenterScreen
import uz.jarvis.feature.settings.AccountScreen
import uz.jarvis.feature.settings.CapabilitiesScreen
import uz.jarvis.feature.settings.DiagnosticsScreen
import uz.jarvis.feature.settings.PrivacyScreen
import uz.jarvis.feature.settings.ProtocolEditorScreen
import uz.jarvis.feature.settings.ProtocolsScreen
import uz.jarvis.feature.settings.ProtocolsViewModel
import uz.jarvis.feature.settings.SettingsViewModel
import uz.jarvis.feature.settings.UsageScreen
import uz.jarvis.feature.settings.VoiceSettingsScreen
import java.util.UUID

/** The ten screens listed in README §37, behind one nav graph. */
enum class JarvisDestination(val route: String, @StringRes val title: Int) {
    ASSISTANT("assistant", R.string.nav_assistant),
    CONVERSATION("conversation", R.string.nav_conversation),
    PERMISSIONS("permissions", R.string.nav_permissions),
    VOICE("voice", R.string.nav_voice),
    MEMORY("memory", R.string.nav_memory),
    CAPABILITIES("capabilities", R.string.nav_capabilities),
    USAGE("usage", R.string.nav_usage),
    ACCOUNT("account", R.string.nav_account),
    PRIVACY("privacy", R.string.nav_privacy),
    DIAGNOSTICS("diagnostics", R.string.nav_diagnostics),

    /** The user's own commands: run them, share them, keep the ones they are sent. */
    PROTOCOLS("protocols", R.string.nav_protocols),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JarvisApp(
    container: AppContainer,
    permissions: List<PermissionStatus>,
    onRequestPermission: (PermissionStatus) -> Unit,
    onOpenSettingsFor: (PermissionStatus) -> Unit,
    onShareDiagnostics: (String) -> Unit,
    onShareText: (String) -> Unit,
    /** Sends JARVIS to the background so the user can be recorded working. */
    onMinimise: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = JarvisDestination.entries
        .firstOrNull { it.route == backStackEntry?.destination?.route }
        ?: JarvisDestination.ASSISTANT
    var menuOpen by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(current.title)) },
                navigationIcon = {
                    if (current != JarvisDestination.ASSISTANT) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.nav_back),
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.nav_menu))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        JarvisDestination.entries
                            .filter { it != JarvisDestination.ASSISTANT }
                            .forEach { destination ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(destination.title)) },
                                    onClick = {
                                        menuOpen = false
                                        navController.navigateSingleTop(destination)
                                    },
                                )
                            }
                    }
                },
            )
        },
    ) { innerPadding ->
        val settingsViewModel: SettingsViewModel = viewModel {
            SettingsViewModel(
                settingsRepository = container.settingsRepository,
                usageRepository = container.usageRepository,
                authRepository = container.authRepository,
                memoryRepository = container.memoryRepository,
                conversationRepository = container.conversationRepository,
                textToSpeech = container.textToSpeech,
            )
        }

        NavHost(
            navController = navController,
            startDestination = JarvisDestination.ASSISTANT.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(JarvisDestination.ASSISTANT.route) {
                val assistantViewModel: AssistantViewModel = viewModel {
                    AssistantViewModel(
                        voiceSession = container.voiceSession,
                        conversations = container.conversationRepository,
                        permissions = container.permissionState,
                        signedIn = container.tokenStore.isSignedIn,
                        screenBlind = container.accessibilityController.isBlind,
                    )
                }
                val state by assistantViewModel.state.collectAsStateWithLifecycle()
                AssistantScreen(
                    state = state,
                    onMicrophoneTapped = assistantViewModel::onMicrophoneTapped,
                    onSend = assistantViewModel::onSend,
                    onConfirm = assistantViewModel::onConfirm,
                    onDecline = assistantViewModel::onDecline,
                    onCancel = assistantViewModel::onCancel,
                    onOpenPermissions = { navController.navigateSingleTop(JarvisDestination.PERMISSIONS) },
                    onOpenConversation = { navController.navigateSingleTop(JarvisDestination.CONVERSATION) },
                    onOpenAccount = { navController.navigateSingleTop(JarvisDestination.ACCOUNT) },
                )
            }

            composable(JarvisDestination.CONVERSATION.route) {
                val assistantViewModel: AssistantViewModel = viewModel {
                    AssistantViewModel(
                        voiceSession = container.voiceSession,
                        conversations = container.conversationRepository,
                        permissions = container.permissionState,
                        signedIn = container.tokenStore.isSignedIn,
                        screenBlind = container.accessibilityController.isBlind,
                    )
                }
                val state by assistantViewModel.state.collectAsStateWithLifecycle()
                ConversationScreen(
                    messages = state.messages,
                    onClear = assistantViewModel::onClearConversation,
                )
            }

            composable(JarvisDestination.PERMISSIONS.route) {
                PermissionCenterScreen(
                    statuses = permissions,
                    onRequest = onRequestPermission,
                    onOpenSettings = onOpenSettingsFor,
                )
            }

            composable(JarvisDestination.VOICE.route) {
                val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
                VoiceSettingsScreen(
                    settings = settings,
                    availableVoices = settingsViewModel.availableVoices(),
                    onUpdate = settingsViewModel::update,
                )
            }

            composable(JarvisDestination.MEMORY.route) {
                val memoryViewModel: MemoryViewModel = viewModel {
                    MemoryViewModel(container.memoryRepository)
                }
                val entries by memoryViewModel.entries.collectAsStateWithLifecycle()
                MemoryScreen(
                    entries = entries,
                    onDelete = memoryViewModel::forget,
                    onDeleteAll = memoryViewModel::forgetAll,
                )
            }

            composable(JarvisDestination.PROTOCOLS.route) {
                val protocolsViewModel: ProtocolsViewModel = viewModel {
                    ProtocolsViewModel(
                        protocols = container.protocolRepository,
                        // Through the voice session, so a protocol started from
                        // this list behaves exactly like one started by saying
                        // its name: same panel, same confirmations, same answer.
                        runByName = container.voiceSession::submitText,
                        shareText = onShareText,
                        knownTools = { container.toolRegistry.specs().map { it.name }.toSet() },
                        newId = { UUID.randomUUID().toString() },
                        now = { System.currentTimeMillis() },
                        sensitiveTools = {
                            container.toolRegistry.specs()
                                .filter { it.sensitivity != ToolSensitivity.ROUTINE }
                                .map { it.name }
                                .toSet()
                        },
                        installedApps = { container.appResolver.installedApps() },
                        startRecording = {
                            ActionRecorder.start(
                                selfPackage = container.selfPackage,
                                appLabel = container.appResolver::labelFor,
                            )
                            onMinimise()
                        },
                        recordedSteps = ActionRecorder.steps,
                        recording = ActionRecorder.recording,
                    )
                }
                val saved by protocolsViewModel.all.collectAsStateWithLifecycle()
                val pending by protocolsViewModel.pendingImport.collectAsStateWithLifecycle()
                val editing by protocolsViewModel.editing.collectAsStateWithLifecycle()

                // The editor takes over the same screen rather than living
                // behind its own route: a half-written command survives the
                // list being rebuilt underneath it.
                val beingEdited = editing
                if (beingEdited != null) {
                    val apps by protocolsViewModel.apps.collectAsStateWithLifecycle()
                    ProtocolEditorScreen(
                        editing = beingEdited.takeIf { it.id.isNotEmpty() },
                        actions = container.toolRegistry.specs(),
                        apps = apps,
                        onSave = protocolsViewModel::saveEdited,
                        onCancel = protocolsViewModel::cancelEdit,
                    )
                } else {
                    ProtocolsScreen(
                        protocols = saved,
                        onRun = protocolsViewModel::runAll,
                        onShare = protocolsViewModel::shareAll,
                        onDelete = protocolsViewModel::delete,
                        onImport = protocolsViewModel::read,
                        pendingImport = pending,
                        onAcceptImport = protocolsViewModel::acceptImport,
                        onDismissImport = protocolsViewModel::dismissImport,
                        onEdit = { protocol ->
                            if (protocol == null) {
                                protocolsViewModel.startNew()
                            } else {
                                protocolsViewModel.edit(protocol)
                            }
                        },
                        onRecord = protocolsViewModel::record,
                    )
                }
            }

            composable(JarvisDestination.CAPABILITIES.route) {
                val granted = permissions.filter { it.isGranted }.map { it.capability }.toSet()
                CapabilitiesScreen(
                    allTools = container.toolRegistry.specs(),
                    availableToolNames = container.toolRegistry
                        .availableSpecs(granted)
                        .map { it.name }
                        .toSet(),
                )
            }

            composable(JarvisDestination.USAGE.route) {
                val usage by settingsViewModel.usage.collectAsStateWithLifecycle()
                val error by settingsViewModel.error.collectAsStateWithLifecycle()
                UsageScreen(
                    summary = usage,
                    error = error,
                    onRefresh = settingsViewModel::refreshUsage,
                )
            }

            composable(JarvisDestination.ACCOUNT.route) {
                val signedIn by settingsViewModel.signedIn.collectAsStateWithLifecycle()
                val account by settingsViewModel.account.collectAsStateWithLifecycle()
                val error by settingsViewModel.error.collectAsStateWithLifecycle()
                val busy by settingsViewModel.busy.collectAsStateWithLifecycle()
                AccountScreen(
                    signedIn = signedIn,
                    account = account,
                    error = error,
                    busy = busy,
                    onLogin = settingsViewModel::login,
                    onRegister = settingsViewModel::register,
                    onLogout = settingsViewModel::logout,
                )
            }

            composable(JarvisDestination.PRIVACY.route) {
                val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
                PrivacyScreen(
                    settings = settings,
                    onUpdate = settingsViewModel::update,
                    onClearConversations = settingsViewModel::clearConversations,
                    onForgetMemory = settingsViewModel::forgetAllMemory,
                    onDeleteAccount = settingsViewModel::deleteAccount,
                )
            }

            composable(JarvisDestination.DIAGNOSTICS.route) {
                // Ask the server who it is every time this screen is opened.
                // "Was the server updated?" is the first question of every
                // report, and it was only ever answerable by going to look.
                val serverStatus by container.serverStatus.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { container.refreshServerStatus() }
                DiagnosticsScreen(
                    executions = container.toolAuditLog.recent(),
                    traces = container.agentTraces.recent().map { it.render() },
                    buildLabel = "${BuildConfig.VERSION_NAME} (build ${BuildConfig.BUILD_IDENTIFIER})",
                    statusLines = listOf(
                        container.sessionStatus(),
                        serverStatus,
                        // Whether this phone's copy of JARVIS died, and when
                        // its eyes were last taken away. The one question a
                        // screenshot of this screen could never answer.
                        "crash: ${CrashLog.summary()}",
                        "service: ${CrashLog.life().lastOrNull() ?: "nothing recorded"}",
                    ),
                    onExport = {
                        onShareDiagnostics(
                            container.diagnosticsExporter.export(
                                permissions = permissions,
                                executions = container.toolAuditLog.recent(),
                            ),
                        )
                    },
                )
            }
        }
    }
}

private fun NavHostController.navigateSingleTop(destination: JarvisDestination) {
    navigate(destination.route) { launchSingleTop = true }
}
