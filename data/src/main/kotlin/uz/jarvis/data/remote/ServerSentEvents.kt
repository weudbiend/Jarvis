package uz.jarvis.data.remote

import okhttp3.ResponseBody

/**
 * The little of Server-Sent Events this app needs.
 *
 * The format is plain text: lines of "event: name" and "data: json", and a
 * blank line ends one event. Nothing here belongs in a dependency — the parser
 * is fifteen lines and reading it is faster than reading a library's docs.
 */
internal object ServerSentEvents {

    /**
     * Reads [body] to the end, calling [onEvent] with each complete event.
     *
     * Runs on the calling thread and blocks it, so callers hand it a background
     * dispatcher. The body is closed on the way out, including on failure.
     */
    fun read(body: ResponseBody, onEvent: (name: String, data: String) -> Unit) {
        body.use {
            val source = it.source()
            var name = "message"
            val data = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.isEmpty() -> {
                        if (data.isNotEmpty()) onEvent(name, data.toString())
                        name = "message"
                        data.clear()
                    }

                    line.startsWith("event:") -> name = line.removePrefix("event:").trim()

                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trim())
                    }

                    // A comment (":" prefix) or a field this app does not use.
                    else -> Unit
                }
            }
            if (data.isNotEmpty()) onEvent(name, data.toString())
        }
    }
}
