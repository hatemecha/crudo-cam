package com.crudocam.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object CapabilityReportCodec {
    private val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(report: CapabilityReport): String = json.encodeToString(report)

    fun decode(value: String): CapabilityReport = json.decodeFromString(value)
}

