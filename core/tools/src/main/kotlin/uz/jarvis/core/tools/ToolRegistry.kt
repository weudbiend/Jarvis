package uz.jarvis.core.tools

import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolSpec

/**
 * The catalogue of everything JARVIS can do.
 *
 * Tools are contributed by the module that owns the capability and registered
 * once, at wiring time. Nothing else in the app is allowed to reach for an
 * Android API directly (README §20).
 */
class ToolRegistry(tools: List<Tool> = emptyList()) {

    private val tools = LinkedHashMap<String, Tool>()

    init {
        tools.forEach(::register)
    }

    fun register(tool: Tool) {
        val existing = tools.put(tool.spec.name, tool)
        require(existing == null) { "Duplicate tool name '${tool.spec.name}'" }
    }

    fun registerAll(tools: List<Tool>) = tools.forEach(::register)

    operator fun get(name: String): Tool? = tools[name]

    fun all(): List<Tool> = tools.values.toList()

    fun specs(): List<ToolSpec> = tools.values.map { it.spec }

    /**
     * The tools that can actually run right now. Advertising a tool whose
     * permission is missing only teaches the model to fail, so the catalogue
     * sent to the AI is filtered by granted capabilities and connectivity
     * (README §35, §38).
     */
    fun availableSpecs(
        grantedCapabilities: Set<DeviceCapability>,
        online: Boolean = true,
    ): List<ToolSpec> = tools.values
        .map { it.spec }
        .filter { spec -> grantedCapabilities.containsAll(spec.requiredCapabilities) }
        .filter { spec -> online || spec.availableOffline }

    fun missingCapabilities(spec: ToolSpec, granted: Set<DeviceCapability>): Set<DeviceCapability> =
        spec.requiredCapabilities - granted
}
