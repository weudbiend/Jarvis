package uz.jarvis.domain.tool

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Validated tool inputs. Instances are produced by the Tool Engine only after
 * the raw model output has been checked against the [ToolSpec], so tool
 * implementations may read values without re-validating them.
 */
class ToolArguments internal constructor(private val values: Map<String, Any?>) {

    fun string(name: String): String =
        values[name] as? String ?: error("Missing required string argument '$name'")

    fun stringOrNull(name: String): String? = values[name] as? String

    fun int(name: String): Int =
        (values[name] as? Number)?.toInt() ?: error("Missing required integer argument '$name'")

    fun intOrNull(name: String): Int? = (values[name] as? Number)?.toInt()

    fun number(name: String): Double =
        (values[name] as? Number)?.toDouble() ?: error("Missing required number argument '$name'")

    fun numberOrNull(name: String): Double? = (values[name] as? Number)?.toDouble()

    fun boolean(name: String, default: Boolean): Boolean = values[name] as? Boolean ?: default

    fun booleanOrNull(name: String): Boolean? = values[name] as? Boolean

    fun asMap(): Map<String, Any?> = values

    override fun toString(): String = values.toString()

    companion object {
        val EMPTY = ToolArguments(emptyMap())

        /** Escape hatch for tests and for tools invoked from local (non-AI) paths. */
        fun of(vararg pairs: Pair<String, Any?>) = ToolArguments(pairs.toMap())

        /**
         * Converts a JSON scalar to the type the parameter declares.
         * Used by the Tool Engine's validator; returns null when the value does
         * not fit the declared type.
         */
        fun coerce(parameter: ToolParameter, primitive: JsonPrimitive): Any? =
            when (parameter.type) {
                ParameterType.STRING -> primitive.content
                ParameterType.INTEGER -> primitive.intOrNull
                ParameterType.NUMBER -> primitive.doubleOrNull
                ParameterType.BOOLEAN -> primitive.booleanOrNull
            }

        /** Wraps already-validated values. Only the Tool Engine should call this. */
        fun create(values: Map<String, Any?>) = ToolArguments(values)
    }
}
