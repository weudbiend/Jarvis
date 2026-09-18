package uz.jarvis.core.audio

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Where the wake-word model lives on the phone, and how it gets there.
 *
 * The model is downloaded rather than shipped, once, into the app's own private
 * storage. Nothing else in JARVIS depends on it having arrived: until it has,
 * the wake word falls back to the platform recogniser, which works and is the
 * thing that makes a noise. Afterwards the wake word is silent.
 *
 * Installation is a download straight through a zip reader, not a download and
 * then an unpack. A forty-megabyte archive plus the forty megabytes it unpacks
 * to is eighty megabytes of a phone that may not have it; streaming needs only
 * the second forty. A marker file is written last, so an install interrupted
 * half way is simply not an install and is tried again rather than loaded and
 * crashed on.
 */
class WakeWordModelStore(
    context: Context,
    private val logger: Logger = NoOpLogger,
) {

    private val root = File(context.filesDir, DIRECTORY)
    private val installing = Mutex()

    private val _status = MutableStateFlow<Status>(Status.Absent)

    /** What the model is doing, for settings and for the diagnostics export. */
    val status: StateFlow<Status> = _status.asStateFlow()

    sealed interface Status {
        /** Not here, and nobody has asked for it yet. */
        data object Absent : Status
        data class Downloading(val model: WakeWordModel, val percent: Int) : Status
        data class Ready(val model: WakeWordModel) : Status
        data class Failed(val model: WakeWordModel, val reason: String) : Status
    }

    /** Where [model] would live, whether or not it is there. */
    fun directoryOf(model: WakeWordModel): File = File(root, model.name)

    /**
     * The path to load, or null when the model is not installed.
     *
     * Checked by the marker rather than by the directory existing, because a
     * directory exists the moment a download starts.
     */
    fun installedPath(model: WakeWordModel): String? {
        val directory = directoryOf(model)
        return if (File(directory, MARKER).exists()) directory.absolutePath else null
    }

    /**
     * Makes sure [model] is installed, downloading it if it is not.
     *
     * @return the path to load, or null when it could not be installed. Callers
     *   treat null as "carry on without it" — the wake word still works, it is
     *   just not silent.
     */
    suspend fun ensure(model: WakeWordModel): String? = installing.withLock {
        installedPath(model)?.let { installed ->
            _status.value = Status.Ready(model)
            return@withLock installed
        }
        withContext(Dispatchers.IO) { install(model) }
    }

    /**
     * Removes any model other than [keep], so that changing language does not
     * leave forty megabytes of a language nobody speaks on the phone.
     */
    fun removeOthers(keep: WakeWordModel) {
        val directories = root.listFiles()?.filter { it.isDirectory } ?: return
        directories.filter { it.name != keep.name }.forEach { stale ->
            logger.debug(TAG, "Removing unused wake-word model ${stale.name}")
            stale.deleteRecursively()
        }
    }

    private suspend fun install(model: WakeWordModel): String? {
        val directory = directoryOf(model)
        // A previous attempt may have left part of a model behind, and Vosk
        // loading half a model is a crash rather than an error.
        directory.deleteRecursively()
        if (!directory.mkdirs()) {
            return failed(model, "Cannot create ${directory.absolutePath}")
        }

        _status.value = Status.Downloading(model, percent = 0)
        logger.info(TAG, "Downloading ${model.name} from ${model.archiveUrl}")

        return try {
            val connection = open(model.archiveUrl)
            val total = connection.contentLengthLong
            connection.inputStream.use { stream ->
                unpack(
                    source = stream,
                    into = directory,
                    onProgress = { read ->
                        val percent = if (total > 0) ((read * 100) / total).toInt() else 0
                        _status.value = Status.Downloading(model, percent.coerceIn(0, 100))
                    },
                )
            }
            if (!File(directory, "am").exists() && !File(directory, "conf").exists()) {
                // Something arrived, but it was not a model — an error page, a
                // renamed archive. Loading it would crash inside Vosk.
                directory.deleteRecursively()
                return failed(model, "${model.name} did not contain a model")
            }
            File(directory, MARKER).writeText(model.name)
            _status.value = Status.Ready(model)
            logger.info(TAG, "Wake-word model ready at ${directory.absolutePath}")
            directory.absolutePath
        } catch (cancelled: CancellationException) {
            // The user switched the wake word off mid-download. Leave nothing
            // half-installed behind and say nothing about it.
            directory.deleteRecursively()
            _status.value = Status.Absent
            throw cancelled
        } catch (error: Exception) {
            directory.deleteRecursively()
            failed(model, error.message ?: error.javaClass.simpleName)
        }
    }

    private fun failed(model: WakeWordModel, reason: String): String? {
        logger.warn(TAG, "Wake-word model ${model.name} unavailable: $reason")
        _status.value = Status.Failed(model, reason)
        return null
    }

    /**
     * Opens the archive, following redirects by hand.
     *
     * `HttpURLConnection` refuses to follow a redirect that changes scheme, and
     * a plain download URL becoming an HTTPS one somewhere else is exactly what
     * a file host does.
     */
    private fun open(url: String): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MILLIS
                readTimeout = READ_TIMEOUT_MILLIS
                instanceFollowRedirects = true
            }
            val code = connection.responseCode
            if (code !in HTTP_REDIRECT_CODES) {
                if (code != HttpURLConnection.HTTP_OK) {
                    connection.disconnect()
                    error("$code from $current")
                }
                return connection
            }
            val next = connection.getHeaderField("Location")
            connection.disconnect()
            current = next ?: error("Redirect from $current with no location")
        }
        error("Too many redirects from $url")
    }

    /**
     * Streams a zip into [into], dropping the single directory the archive wraps
     * everything in so that the model's own files land at the top.
     */
    private suspend fun unpack(source: InputStream, into: File, onProgress: (Long) -> Unit) {
        val counted = CountingInputStream(source)
        ZipInputStream(counted.buffered()).use { zip ->
            var lastReported = 0L
            while (currentCoroutineContext().isActive) {
                val entry = zip.nextEntry ?: break
                val relative = entry.name.substringAfter('/', missingDelimiterValue = "")
                if (relative.isNotEmpty() && !entry.isDirectory) {
                    val target = File(into, relative)
                    // An archive whose entries climb out of the directory they
                    // are unpacked into is the oldest trick there is.
                    if (!target.canonicalPath.startsWith(into.canonicalPath + File.separator)) {
                        error("Refusing archive entry ${entry.name}")
                    }
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out -> zip.copyTo(out) }
                }
                zip.closeEntry()
                if (counted.count - lastReported > PROGRESS_STEP_BYTES) {
                    lastReported = counted.count
                    onProgress(counted.count)
                }
            }
        }
    }

    /** Counts what has gone past, so that progress is the download's and not the unpacking's. */
    private class CountingInputStream(private val delegate: InputStream) : InputStream() {
        var count = 0L
            private set

        override fun read(): Int = delegate.read().also { if (it >= 0) count++ }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate.read(buffer, offset, length).also { if (it > 0) count += it }

        override fun close() = delegate.close()
    }

    private companion object {
        const val TAG = "WakeWordModel"
        const val DIRECTORY = "wake-word-models"

        /** Written last, so that its presence means the install finished. */
        const val MARKER = ".installed"

        const val CONNECT_TIMEOUT_MILLIS = 20_000
        const val READ_TIMEOUT_MILLIS = 60_000
        const val MAX_REDIRECTS = 5
        val HTTP_REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        /** Report progress roughly every megabyte rather than every entry. */
        const val PROGRESS_STEP_BYTES = 1_000_000L
    }
}
