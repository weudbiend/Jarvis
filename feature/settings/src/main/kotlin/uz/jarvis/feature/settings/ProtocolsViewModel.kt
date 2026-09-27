package uz.jarvis.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uz.jarvis.core.ai.ProtocolCodec
import uz.jarvis.domain.app.InstalledApp
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.repository.ProtocolRepository

/**
 * Backs the protocols screen.
 *
 * Running is not done here: it goes through the same voice session as
 * everything else, so that a protocol started from the list behaves exactly
 * like one started by saying its name — same panel, same confirmations, same
 * spoken answer.
 */
class ProtocolsViewModel(
    private val protocols: ProtocolRepository,
    /** Runs one of the user's commands, by the words that invoke it. */
    private val runByName: (String) -> Unit,
    /** Hands text to the phone's own share sheet. */
    private val shareText: (String) -> Unit,
    /** Which tools this phone has, so an import naming others is refused. */
    private val knownTools: () -> Set<String>,
    private val newId: () -> String,
    private val now: () -> Long,
    /** Tools that do something irreversible, for the import warning. */
    private val sensitiveTools: () -> Set<String>,
    /** The apps on this phone, so a field that names one is a list to pick from. */
    private val installedApps: suspend () -> List<InstalledApp> = { emptyList() },
    /** Starts watching what the user does, for a command recorded rather than typed. */
    private val startRecording: () -> Unit = {},
    /** What has been recorded, and whether a recording is running. */
    recordedSteps: StateFlow<List<ProtocolStep>> = MutableStateFlow(emptyList()),
    val recording: StateFlow<Boolean> = MutableStateFlow(false),
) : ViewModel() {

    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())

    /**
     * The phone's own apps, loaded once the screen is open.
     *
     * Reading the launcher's list touches the package manager, which is slow
     * enough to be worth keeping off the first frame and cheap enough to do
     * without asking.
     */
    val apps: StateFlow<List<InstalledApp>> = _apps.asStateFlow()

    /** Minimises JARVIS and starts writing down what happens next. */
    fun record() {
        _editing.value = null
        startRecording()
    }

    val all: StateFlow<List<Protocol>> = protocols.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    private val _pendingImport = MutableStateFlow<PendingImport?>(null)
    val pendingImport: StateFlow<PendingImport?> = _pendingImport.asStateFlow()

    /**
     * The command open in the editor, if any.
     *
     * Null means the list; a protocol with a blank id means a new one. Kept
     * here rather than behind a route of its own so that a half-written
     * command survives the screen being rebuilt underneath it.
     */
    private val _editing = MutableStateFlow<Protocol?>(null)
    val editing: StateFlow<Protocol?> = _editing.asStateFlow()

    init {
        viewModelScope.launch { _apps.value = installedApps() }

        /*
         * A recording that has finished opens the editor with what it caught.
         *
         * The user pressed record, went away, did the thing and came back —
         * so the steps are already right, and what they need now is the chance
         * to name it and tidy it, not a list screen.
         */
        viewModelScope.launch {
            recording.collect { isRecording ->
                if (!isRecording) {
                    val steps = recordedSteps.value
                    if (steps.isNotEmpty() && _editing.value == null) {
                        _editing.value = Protocol(id = "", name = "", steps = steps)
                    }
                }
            }
        }
    }

    fun startNew() {
        _editing.value = Protocol(id = "", name = "", steps = emptyList())
    }

    fun edit(protocol: Protocol) {
        _editing.value = protocol
    }

    fun cancelEdit() {
        _editing.value = null
    }

    /** Keeps what the editor produced, minting an id for a new command. */
    fun saveEdited(protocol: Protocol) {
        _editing.value = null
        viewModelScope.launch {
            protocols.save(
                protocol.copy(
                    id = protocol.id.ifEmpty { newId() },
                    createdAtEpochMillis = protocol.createdAtEpochMillis.takeIf { it > 0 } ?: now(),
                ),
            )
        }
    }

    /**
     * Runs the chosen protocols, one after another.
     *
     * In the order they appear on screen, and through the voice session, so a
     * protocol that needs confirming still stops and asks. This is the "all my
     * commands with one button" the list is built around.
     */
    fun runAll(chosen: List<Protocol>) {
        chosen.forEach { protocol -> runByName(protocol.name) }
    }

    fun shareAll(chosen: List<Protocol>) {
        if (chosen.isEmpty()) return
        shareText(ProtocolCodec.encode(chosen))
    }

    fun delete(chosen: List<Protocol>) {
        viewModelScope.launch { protocols.deleteAll(chosen.map { it.id }) }
    }

    /** Reads a document somebody sent, and holds it for the user to look at. */
    fun read(text: String) {
        val decoded = ProtocolCodec.decode(
            text = text,
            knownTools = knownTools(),
            nowEpochMillis = now(),
            newId = newId,
        )
        _pendingImport.value = when (decoded) {
            is ProtocolCodec.Decoded.Protocols -> PendingImport(
                protocols = decoded.protocols,
                sensitive = decoded.protocols.any { it.touchesAnythingSensitive(sensitiveTools()) },
            )

            is ProtocolCodec.Decoded.Rejected -> PendingImport(
                protocols = emptyList(),
                problem = when (decoded.reason) {
                    ProtocolCodec.Reason.NOT_A_PROTOCOL -> "This is not a JARVIS protocol."
                    ProtocolCodec.Reason.TOO_NEW -> "This was made by a newer version of JARVIS."
                    ProtocolCodec.Reason.UNKNOWN_STEPS -> "It uses steps this phone does not have."
                    ProtocolCodec.Reason.EMPTY -> "There are no commands in it."
                },
            )
        }
    }

    fun acceptImport() {
        val pending = _pendingImport.value ?: return
        _pendingImport.value = null
        viewModelScope.launch { pending.protocols.forEach { protocols.save(it) } }
    }

    fun dismissImport() {
        _pendingImport.value = null
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
