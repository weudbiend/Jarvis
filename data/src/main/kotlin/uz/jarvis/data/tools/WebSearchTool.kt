package uz.jarvis.data.tools

import uz.jarvis.data.remote.JarvisApi
import uz.jarvis.data.remote.WebSearchRequest
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

/**
 * Web research through the backend (README §25).
 *
 * The model gets a search tool, not network access: queries are executed
 * server-side and only the results come back.
 */
class WebSearchTool(
    private val api: JarvisApi,
    private val languageProvider: suspend () -> String,
) : Tool {

    override val spec = ToolSpec(
        name = "web_search",
        description = "Search the web for current information",
        parameters = listOf(
            ToolParameter("query", ParameterType.STRING, "What to search for"),
            ToolParameter(
                name = "limit",
                type = ParameterType.INTEGER,
                description = "How many results (1-10)",
                required = false,
                minimum = 1.0,
                maximum = 10.0,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.NETWORK),
        sensitivity = ToolSensitivity.ELEVATED,
        readOnly = true,
        availableOffline = false,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult = try {
        val response = api.webSearch(
            WebSearchRequest(
                query = arguments.string("query"),
                language = languageProvider(),
                limit = arguments.intOrNull("limit") ?: DEFAULT_LIMIT,
            ),
        )
        if (response.results.isEmpty()) {
            ToolResult.Success("The search returned nothing useful")
        } else {
            ToolResult.Success(
                summary = "Found ${response.results.size} results",
                data = mapOf(
                    "results" to response.results.joinToString("\n") { result ->
                        "${result.title} — ${result.snippet} (${result.url})"
                    },
                ),
            )
        }
    } catch (error: java.io.IOException) {
        ToolResult.Failure(ToolErrorCode.NETWORK_UNAVAILABLE, "I couldn't reach the search service")
    } catch (error: retrofit2.HttpException) {
        ToolResult.Failure(ToolErrorCode.SERVICE_UNAVAILABLE, "Search failed: HTTP ${error.code()}")
    }

    private companion object {
        const val DEFAULT_LIMIT = 5
    }
}
