package uz.jarvis.core.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolSpec

/** Outcome of checking model-produced arguments against a tool contract. */
sealed interface ValidationResult {
    data class Valid(val arguments: ToolArguments) : ValidationResult
    data class Invalid(val problems: List<String>) : ValidationResult {
        val message: String get() = problems.joinToString("; ")
    }
}

/**
 * Validates and coerces raw JSON arguments.
 *
 * Models produce plausible-looking rubbish often enough that this is a hard
 * gate: no tool runs on unvalidated input (README §20).
 */
object ToolValidator {

    fun validate(spec: ToolSpec, raw: JsonObject): ValidationResult {
        val problems = mutableListOf<String>()
        val coerced = mutableMapOf<String, Any?>()

        raw.keys.filter { key -> spec.parameter(key) == null }.forEach { unknown ->
            problems += "unknown parameter '$unknown'"
        }

        for (parameter in spec.parameters) {
            val element = raw[parameter.name]
            if (element == null) {
                if (parameter.required) problems += "missing required parameter '${parameter.name}'"
                continue
            }
            val primitive = element as? JsonPrimitive
            if (primitive == null) {
                problems += "parameter '${parameter.name}' must be a scalar"
                continue
            }
            if (parameter.type != ParameterType.STRING && primitive.isString) {
                // Models frequently quote numbers; accept that, but nothing looser.
                val parsed = parsePrimitive(parameter.type, primitive.content)
                if (parsed == null) {
                    problems += "parameter '${parameter.name}' must be ${parameter.type.name.lowercase()}"
                    continue
                }
                coerced[parameter.name] = parsed
            } else {
                val value = ToolArguments.coerce(parameter, primitive)
                if (value == null) {
                    problems += "parameter '${parameter.name}' must be ${parameter.type.name.lowercase()}"
                    continue
                }
                coerced[parameter.name] = value
            }

            val value = coerced[parameter.name]
            if (parameter.allowedValues.isNotEmpty() && value is String &&
                parameter.allowedValues.none { it.equals(value, ignoreCase = true) }
            ) {
                problems += "parameter '${parameter.name}' must be one of ${parameter.allowedValues}"
            }
            if (value is Number) {
                val asDouble = value.toDouble()
                parameter.minimum?.let { min ->
                    if (asDouble < min) problems += "parameter '${parameter.name}' must be >= $min"
                }
                parameter.maximum?.let { max ->
                    if (asDouble > max) problems += "parameter '${parameter.name}' must be <= $max"
                }
            }
        }

        return if (problems.isEmpty()) {
            ValidationResult.Valid(ToolArguments.create(coerced))
        } else {
            ValidationResult.Invalid(problems)
        }
    }

    private fun parsePrimitive(type: ParameterType, content: String): Any? = when (type) {
        ParameterType.STRING -> content
        ParameterType.INTEGER -> content.trim().toIntOrNull()
        ParameterType.NUMBER -> content.trim().toDoubleOrNull()
        ParameterType.BOOLEAN -> content.trim().lowercase().toBooleanStrictOrNull()
    }
}
