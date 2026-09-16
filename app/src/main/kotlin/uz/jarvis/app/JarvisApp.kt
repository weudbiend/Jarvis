package uz.jarvis.app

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import uz.jarvis.domain.permission.PermissionStatus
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
import uz.jarvis.feature.settings.SettingsViewModel
import uz.jarvis.feature.settings.UsageScreen
import uz.jarvis.feature.settings.VoiceSettingsScreen

/** The ten screens listed in README §37, behind one nav graph. */
enum class JarvisDestination(val route: String, val title: String) {
    ASSISTANT("assistant", "JARVIS"),
    CONVERSATION("conversation", "Conversation"),
    PERMISSIONS("permissions", "Permission Center"),
    VOICE("voice", "Voice settings"),
    MEMORY("memory", "Memory"),
    CAPABILITIES("capabilities", "Connected capabilities"),
    USAGE("usage", "Usage"),
    ACCOUNT("account", "Account"),
    PRIVACY("privacy", "Privacy"),
    DIAGNOSTICS("diagnostics", "Diagnostics"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JarvisApp(
    container: AppContainer,
    permissions: List<PermissionStatus>,
    onRequestPermission: (PermissionStatus) -> Unit,
    onOpenSettingsFor: (PermissionStatus) -> Unit,
    onShareDiagnostics: (String) -> Unit,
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
                title = { Text(current.title) },
                navigationIcon = {
                    if (current != JarvisDestination.ASSISTANT) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.Menu, contentDescription = "Menu")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        JarvisDestination.entries
                            .filter { it != JarvisDestination.ASSISTANT }
                            .forEach { destination ->
                                DropdownMenuItem(
                                    text = { Text(destination.title) },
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
                    )
                }
                val state by assistantViewModel.state.collectAsStateWithLifecycle()
                AssistantScreen(
                    state = state,
                    onMicrophoneTapped = assistantViewModel::onMicrophoneTapped,
                    onSend = assistantViewModel::onSend,
                    onCancel = assistantViewModel::onCancel,
                    onOpenPermissions = { navController.navigateSingleTop(JarvisDestination.PERMISSIONS) },
                    onOpenConversation = { navController.navigateSingleTop(JarvisDestination.CONVERSATION) },
                )
            }

            composable(JarvisDestination.CONVERSATION.route) {
                val assistantViewModel: AssistantViewModel = viewModel {
                    AssistantViewModel(
                        voiceSession = container.voiceSession,
                        conversations = container.conversationRepository,
                        permissions = container.permissionState,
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
                DiagnosticsScreen(
                    executions = container.toolAuditLog.recent(),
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
