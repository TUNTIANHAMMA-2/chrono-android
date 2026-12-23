package com.personal.cardvault.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShaderEffectsSyntaxTest {

    private val agslReservedWords = setOf(
        "float", "float2", "float3", "float4",
        "half", "half2", "half3", "half4",
        "int", "int2", "int3", "int4",
        "short", "short2", "short3", "short4",
        "uint", "uint2", "uint3", "uint4",
        "ushort", "ushort2", "ushort3", "ushort4",
        "bool", "bool2", "bool3", "bool4",
        "float2x2", "float3x3", "float4x4",
        "half2x2", "half3x3", "half4x4",
        "shader", "colorFilter", "blender",
        "uniform", "const", "in", "out", "inout",
        "inline", "noinline", "sample", "filter",
    )

    @Test
    fun allAgslShadersAvoidReservedKeywordsInVariableNamesAndBalanceDelimiters() {
        val shaders = mapOf(
            "STUDIO_SPOTLIGHT_AGSL" to STUDIO_SPOTLIGHT_AGSL,
            "CARD_PHYSICAL_LIGHT_AGSL" to CARD_PHYSICAL_LIGHT_AGSL,
            "CARD_DROP_SHADOW_AGSL" to CARD_DROP_SHADOW_AGSL,
        )
        val declRegex = Regex(
            """\b(?:float[234]?|half[234]?|int[234]?|bool[234]?)\s+([A-Za-z_][A-Za-z0-9_]*)\s*[=;(,]"""
        )

        for ((name, src) in shaders) {
            val clean = src.lines().joinToString("\n") { it.substringBefore("//") }
            assertEquals("$name braces should balance", clean.count { it == '{' }, clean.count { it == '}' })
            assertEquals("$name parens should balance", clean.count { it == '(' }, clean.count { it == ')' })

            for (match in declRegex.findAll(clean)) {
                val ident = match.groupValues[1]
                if (ident == "main") continue
                assertFalse(
                    "$name uses AGSL reserved keyword '$ident' as an identifier",
                    ident in agslReservedWords,
                )
            }
        }
    }
}
