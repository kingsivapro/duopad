package com.duopad.controller

import android.content.Context
import android.content.SharedPreferences

object PreferencesManager {
    private const val PREFS_NAME = "duopad_prefs"
    private const val KEY_PREFS = "player_prefs"

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun save(prefsData: PlayerPrefs) {
        val store = prefs ?: return

        val layoutMap = mutableMapOf<String, Any?>()
        for ((k, v) in prefsData.customLayout) {
            layoutMap[k.name] = linkedMapOf<String, Any?>(
                "x" to v.x, "y" to v.y, "w" to v.w, "h" to v.h
            )
        }

        val mappingMap = mutableMapOf<String, Any?>()
        for ((k, v) in prefsData.customMapping) {
            mappingMap[k.name] = v
        }

        val map = linkedMapOf<String, Any?>(
            "pcIp" to prefsData.pcIp,
            "port" to prefsData.port,
            "seat" to prefsData.seat,
            "forceTakeover" to prefsData.forceTakeover,
            "lowLatency" to prefsData.lowLatency,
            "stickResponse" to prefsData.stickResponse.name,
            "digitalTriggers" to prefsData.digitalTriggers,
            "turbo" to prefsData.turbo,
            "turboRate" to prefsData.turboRate,
            "stickyButtons" to prefsData.stickyButtons,
            "theme" to prefsData.theme.name,
            "buttonLedStyle" to prefsData.buttonLedStyle.name,
            "analogLedStyle" to prefsData.analogLedStyle,
            "customAccentColor" to prefsData.customAccentColor,
            "customLayout" to layoutMap,
            "customMapping" to mappingMap
        )
        store.edit().putString(KEY_PREFS, SimpleJson.encode(map)).apply()
    }

    fun load(): PlayerPrefs {
        val store = prefs ?: return PlayerPrefs()
        val json = store.getString(KEY_PREFS, null) ?: return PlayerPrefs()
        return try {
            val parsed = SimpleJson.decode(json) as? Map<*, *> ?: return PlayerPrefs()
            PlayerPrefs(
                pcIp = parsed.jStr("pcIp", "192.168.137.1"),
                port = parsed.jInt("port", 8080).coerceIn(1, 65535),
                seat = parsed.jInt("seat", 1).coerceIn(1, 2),
                forceTakeover = parsed.jBool("forceTakeover", false),
                lowLatency = parsed.jBool("lowLatency", true),
                stickResponse = enumOrDefault(parsed.jStr("stickResponse", "LINEAR"), StickResponse.LINEAR),
                digitalTriggers = parsed.jBool("digitalTriggers", false),
                turbo = parsed.jBool("turbo", false),
                turboRate = parsed.jInt("turboRate", 12).coerceIn(1, 30),
                stickyButtons = parsed.jBool("stickyButtons", false),
                theme = enumOrDefault(parsed.jStr("theme", "DUO"), Theme.DUO),
                buttonLedStyle = enumOrDefault(parsed.jStr("buttonLedStyle", "GLOW"), LEDStyle.GLOW),
                analogLedStyle = parsed.jStr("analogLedStyle", "halo"),
                customAccentColor = parsed.jStr("customAccentColor", "#22E4FF"),
                customLayout = parseLayout(parsed["customLayout"] as? Map<*, *>),
                customMapping = parseMapping(parsed["customMapping"] as? Map<*, *>)
            )
        } catch (_: Exception) {
            PlayerPrefs()
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
        try { enumValueOf<T>(name) } catch (_: Exception) { default }

    private fun parseLayout(map: Map<*, *>?): Map<ControlType, CustomRect> {
        val result = mutableMapOf<ControlType, CustomRect>()
        if (map == null) return result
        for ((k, v) in map) {
            try {
                val type = ControlType.valueOf(k.toString())
                val rectMap: Map<*, *> = when (v) {
                    is Map<*, *> -> v
                    is String -> SimpleJson.decode(v) as? Map<*, *> ?: continue
                    else -> continue
                }
                val w = rectMap.jFloat("w")
                val h = rectMap.jFloat("h")
                if (w <= 0f || h <= 0f) continue
                result[type] = CustomRect(
                    rectMap.jFloat("x"),
                    rectMap.jFloat("y"),
                    w,
                    h
                )
            } catch (_: Exception) {}
        }
        return result
    }

    private fun parseMapping(map: Map<*, *>?): Map<ControlType, Int> {
        val result = mutableMapOf<ControlType, Int>()
        if (map == null) return result
        for ((k, v) in map) {
            try {
                val type = ControlType.valueOf(k.toString())
                val bit = (v as? Number)?.toInt() ?: continue
                if ((bit and BUTTON_MASK) != 0) result[type] = bit and BUTTON_MASK
            } catch (_: Exception) {}
        }
        return result
    }

    fun clear() {
        prefs?.edit()?.clear()?.apply()
    }
}
