package com.viniciusnpaula.ultron_mobile

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Conversor local determinístico para a Via Expressa Zero-Desbloqueio (Fase 1.3):
 * potência (CV <-> kW <-> W <-> HP), Lei de Ohm (W/V -> A, A/V -> W), temperatura,
 * comprimento e massa — respondido em milissegundos sem consumir cota de IA.
 */
object LocalUnitConverter {
    data class ConversionResult(
        val spoken: String,
        val display: String,
    )

    private val ptSymbols = DecimalFormatSymbols(Locale("pt", "BR"))

    private fun fmt(value: Double): String {
        val pattern = if (kotlin.math.abs(value - value.toLong()) < 1e-6) {
            "#,##0"
        } else if (kotlin.math.abs(value) < 10.0) {
            "#,##0.##"
        } else {
            "#,##0.#"
        }
        return DecimalFormat(pattern, ptSymbols).format(value)
    }

    private fun parseNum(raw: String): Double? =
        raw.trim().replace(',', '.').toDoubleOrNull()

    fun tryConvert(rawInput: String): ConversionResult? {
        val text = rawInput.trim().lowercase(Locale("pt", "BR"))
        if (text.isEmpty()) return null

        // 1. Cálculos elétricos rápidos (P = V * I, I = P / V)
        Regex("""(\d+(?:[.,]\d+)?)\s*(?:w|watts?)\s+(?:em|a|com|na\s+tens[aã]o\s+de)\s+(\d+(?:[.,]\d+)?)\s*(?:v|volts?)\b""")
            .find(text)
            ?.let { m ->
                val watts = parseNum(m.groupValues[1]) ?: return null
                val volts = parseNum(m.groupValues[2]) ?: return null
                if (volts <= 0.0) return null
                val amps = watts / volts
                val ampsStr = fmt(amps)
                val spoken = "${fmt(watts)} watts em ${fmt(volts)} volts dão $ampsStr amperes."
                return ConversionResult(spoken, "⚡ ${fmt(watts)} W ÷ ${fmt(volts)} V = **$ampsStr A**")
            }

        Regex("""(\d+(?:[.,]\d+)?)\s*(?:a|amp[eé]res?)\s+(?:em|a|com|na\s+tens[aã]o\s+de)\s+(\d+(?:[.,]\d+)?)\s*(?:v|volts?)\b""")
            .find(text)
            ?.let { m ->
                val amps = parseNum(m.groupValues[1]) ?: return null
                val volts = parseNum(m.groupValues[2]) ?: return null
                val watts = amps * volts
                val kw = watts / 1000.0
                val spoken = if (watts >= 1000.0) {
                    "${fmt(amps)} amperes em ${fmt(volts)} volts dão ${fmt(watts)} watts, ou ${fmt(kw)} quilowatts."
                } else {
                    "${fmt(amps)} amperes em ${fmt(volts)} volts dão ${fmt(watts)} watts."
                }
                return ConversionResult(spoken, "⚡ ${fmt(amps)} A × ${fmt(volts)} V = **${fmt(watts)} W** (${fmt(kw)} kW)")
            }

        // 2. Conversão direta: "<valor> <origem> em/para <destino>" ou "quantos <destino> tem <valor> <origem>"
        val directPattern = Regex(
            """(\d+(?:[.,]\d+)?)\s*(cv|hp|kw|w|watts?|quilowatts?|km|metros?|m|cm|mm|pol(?:egadas?)?|kg|g|gramas?|lb|libras?|celsius|fahrenheit|kelvin|°c|ºc|°f|ºf)\s+(?:em|para|pra|equivale\s+a|s[aã]o)\s+(cv|hp|kw|w|watts?|quilowatts?|km|metros?|m|cm|mm|pol(?:egadas?)?|kg|g|gramas?|lb|libras?|celsius|fahrenheit|kelvin|°c|ºc|°f|ºf)\b""",
        )
        val reversePattern = Regex(
            """quant(?:o|os|as)\s+(cv|hp|kw|w|watts?|quilowatts?|km|metros?|m|cm|mm|pol(?:egadas?)?|kg|g|gramas?|lb|libras?|celsius|fahrenheit|kelvin|°c|ºc|°f|ºf)\s+(?:tem|t[eê]m|s[aã]o|h[aá]\s+em|em)\s+(\d+(?:[.,]\d+)?)\s*(cv|hp|kw|w|watts?|quilowatts?|km|metros?|m|cm|mm|pol(?:egadas?)?|kg|g|gramas?|lb|libras?|celsius|fahrenheit|kelvin|°c|ºc|°f|ºf)\b""",
        )

        val value: Double
        val fromRaw: String
        val toRaw: String
        val directMatch = directPattern.find(text)
        if (directMatch != null) {
            value = parseNum(directMatch.groupValues[1]) ?: return null
            fromRaw = directMatch.groupValues[2]
            toRaw = directMatch.groupValues[3]
        } else {
            val revMatch = reversePattern.find(text) ?: return null
            toRaw = revMatch.groupValues[1]
            value = parseNum(revMatch.groupValues[2]) ?: return null
            fromRaw = revMatch.groupValues[3]
        }

        val from = normalizeUnit(fromRaw) ?: return null
        val to = normalizeUnit(toRaw) ?: return null
        if (from == to) return null

        val converted = convertUnits(value, from, to) ?: return null
        val fromSpoken = unitSpoken(from)
        val toSpoken = unitSpoken(to)
        val fromSym = unitSymbol(from)
        val toSym = unitSymbol(to)
        val valStr = fmt(value)
        val resStr = fmt(converted)
        return ConversionResult(
            spoken = "$valStr $fromSpoken equivalem a $resStr $toSpoken.",
            display = "📐 $valStr $fromSym = **$resStr $toSym**",
        )
    }

    private fun normalizeUnit(raw: String): String? = when (raw.lowercase(Locale("pt", "BR")).trim()) {
        "cv" -> "cv"
        "hp" -> "hp"
        "kw", "quilowatt", "quilowatts" -> "kw"
        "w", "watt", "watts" -> "w"
        "km" -> "km"
        "m", "metro", "metros" -> "m"
        "cm" -> "cm"
        "mm" -> "mm"
        "pol", "polegada", "polegadas" -> "pol"
        "kg" -> "kg"
        "g", "grama", "gramas" -> "g"
        "lb", "libra", "libras" -> "lb"
        "celsius", "°c", "ºc" -> "c"
        "fahrenheit", "°f", "ºf" -> "f"
        "kelvin" -> "k"
        else -> null
    }

    private fun unitSpoken(unit: String): String = when (unit) {
        "cv" -> "cavalos-vapor"
        "hp" -> "H P"
        "kw" -> "quilowatts"
        "w" -> "watts"
        "km" -> "quilômetros"
        "m" -> "metros"
        "cm" -> "centímetros"
        "mm" -> "milímetros"
        "pol" -> "polegadas"
        "kg" -> "quilos"
        "g" -> "gramas"
        "lb" -> "libras"
        "c" -> "graus Celsius"
        "f" -> "graus Fahrenheit"
        "k" -> "kelvin"
        else -> unit
    }

    private fun unitSymbol(unit: String): String = when (unit) {
        "cv" -> "CV"
        "hp" -> "HP"
        "kw" -> "kW"
        "w" -> "W"
        "c" -> "°C"
        "f" -> "°F"
        "k" -> "K"
        else -> unit
    }

    private fun convertUnits(value: Double, from: String, to: String): Double? {
        val powerWatts = mapOf("w" to 1.0, "kw" to 1000.0, "cv" to 735.5, "hp" to 745.7)
        if (from in powerWatts && to in powerWatts) {
            return value * powerWatts.getValue(from) / powerWatts.getValue(to)
        }
        val lengthMeters = mapOf("mm" to 0.001, "cm" to 0.01, "m" to 1.0, "km" to 1000.0, "pol" to 0.0254)
        if (from in lengthMeters && to in lengthMeters) {
            return value * lengthMeters.getValue(from) / lengthMeters.getValue(to)
        }
        val massGrams = mapOf("g" to 1.0, "kg" to 1000.0, "lb" to 453.59237)
        if (from in massGrams && to in massGrams) {
            return value * massGrams.getValue(from) / massGrams.getValue(to)
        }
        val temps = setOf("c", "f", "k")
        if (from in temps && to in temps) {
            val celsius = when (from) {
                "c" -> value
                "f" -> (value - 32.0) * 5.0 / 9.0
                else -> value - 273.15
            }
            return when (to) {
                "c" -> celsius
                "f" -> (celsius * 9.0 / 5.0) + 32.0
                else -> celsius + 273.15
            }
        }
        return null
    }
}
