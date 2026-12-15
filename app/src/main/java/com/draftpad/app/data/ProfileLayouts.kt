package com.draftpad.app.data

import org.json.JSONArray
import org.json.JSONObject

enum class ControlId {
    L1, L2,
    R1, R2,
    LEFT_STICK, RIGHT_STICK,
    DPAD,
    THROTTLE,
    RUDDER,
    BTN_A, BTN_B, BTN_X, BTN_Y,
    BTN_SELECT, BTN_START,
    BTN_L3, BTN_R3,
    AUX_1, AUX_2, AUX_3, AUX_4, AUX_5, AUX_6
}

enum class ControlProfile(val code: String, val label: String) {
    STANDARD("STD", "STANDART"),
    RACING("ARABA", "ARABA / YARIŞ"),
    FLIGHT("UÇAK", "UÇAK / KOKPİT"),
    FPS("FPS", "FPS / NİŞANCI");

    companion object {
        fun fromName(name: String?): ControlProfile =
            entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

data class ControlLayoutItem(
    val id: ControlId,
    val cx: Float,
    val cy: Float,
    val scale: Float = 1f,
    val visible: Boolean = true,
    val aspect: Float = 1f
) {
    fun clamped(): ControlLayoutItem = copy(
        cx = cx.coerceIn(0.05f, 0.95f),
        cy = cy.coerceIn(0.05f, 0.95f),
        scale = scale.coerceIn(0.55f, 1.80f),
        aspect = aspect.coerceIn(0.60f, 1.80f)
    )
}

object ProfileLayouts {

    fun defaultLayout(profile: ControlProfile): List<ControlLayoutItem> = when (profile) {
        ControlProfile.STANDARD -> listOf(
            ControlLayoutItem(ControlId.L1, 0.065f, 0.12f, 1.0f, true),
            ControlLayoutItem(ControlId.L2, 0.065f, 0.59f, 1.0f, true),
            ControlLayoutItem(ControlId.LEFT_STICK, 0.225f, 0.37f, 1.0f, true),
            ControlLayoutItem(ControlId.DPAD, 0.345f, 0.75f, 1.0f, true),
            ControlLayoutItem(ControlId.THROTTLE, 0.15f, 0.59f, 1.0f, false),
            ControlLayoutItem(ControlId.RUDDER, 0.50f, 0.80f, 1.0f, false, 1.25f),
            ControlLayoutItem(ControlId.BTN_SELECT, 0.455f, 0.10f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_START, 0.545f, 0.10f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_L3, 0.225f, 0.78f, 0.85f, true),
            ControlLayoutItem(ControlId.BTN_R3, 0.775f, 0.78f, 0.85f, true),
            ControlLayoutItem(ControlId.RIGHT_STICK, 0.655f, 0.75f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_Y, 0.775f, 0.19f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_A, 0.775f, 0.55f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_X, 0.713f, 0.37f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_B, 0.837f, 0.37f, 1.0f, true),
            ControlLayoutItem(ControlId.R1, 0.935f, 0.12f, 1.0f, true),
            ControlLayoutItem(ControlId.R2, 0.935f, 0.59f, 1.0f, true),
            ControlLayoutItem(ControlId.AUX_1, 0.42f, 0.28f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_2, 0.58f, 0.28f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_3, 0.42f, 0.46f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_4, 0.58f, 0.46f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_5, 0.42f, 0.64f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_6, 0.58f, 0.64f, 0.9f, false)
        )

        ControlProfile.RACING -> listOf(
            ControlLayoutItem(ControlId.L1, 0.075f, 0.13f, 1.0f, true),
            ControlLayoutItem(ControlId.L2, 0.075f, 0.60f, 1.15f, true),
            ControlLayoutItem(ControlId.LEFT_STICK, 0.26f, 0.50f, 1.25f, true),
            ControlLayoutItem(ControlId.DPAD, 0.35f, 0.75f, 1.0f, false),
            ControlLayoutItem(ControlId.THROTTLE, 0.16f, 0.58f, 1.0f, false),
            ControlLayoutItem(ControlId.RUDDER, 0.50f, 0.78f, 1.0f, false, 1.25f),
            ControlLayoutItem(ControlId.BTN_SELECT, 0.42f, 0.10f, 0.95f, false),
            ControlLayoutItem(ControlId.BTN_START, 0.50f, 0.10f, 0.95f, true),
            ControlLayoutItem(ControlId.BTN_L3, 0.26f, 0.84f, 0.85f, false),
            ControlLayoutItem(ControlId.BTN_R3, 0.75f, 0.84f, 0.85f, false),
            ControlLayoutItem(ControlId.RIGHT_STICK, 0.65f, 0.75f, 1.0f, false),
            ControlLayoutItem(ControlId.BTN_Y, 0.62f, 0.23f, 0.95f, true),
            ControlLayoutItem(ControlId.BTN_A, 0.75f, 0.36f, 1.10f, true),
            ControlLayoutItem(ControlId.BTN_X, 0.71f, 0.37f, 1.0f, false),
            ControlLayoutItem(ControlId.BTN_B, 0.75f, 0.68f, 1.15f, true),
            ControlLayoutItem(ControlId.R1, 0.925f, 0.13f, 1.0f, true),
            ControlLayoutItem(ControlId.R2, 0.925f, 0.60f, 1.15f, true),
            ControlLayoutItem(ControlId.AUX_1, 0.45f, 0.34f, 0.9f, true),
            ControlLayoutItem(ControlId.AUX_2, 0.45f, 0.53f, 0.9f, true),
            ControlLayoutItem(ControlId.AUX_3, 0.58f, 0.53f, 0.9f, true),
            ControlLayoutItem(ControlId.AUX_4, 0.58f, 0.72f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_5, 0.42f, 0.72f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_6, 0.62f, 0.84f, 0.9f, false)
        )

        ControlProfile.FLIGHT -> listOf(
            ControlLayoutItem(ControlId.L1, 0.075f, 0.12f, 0.95f, true),
            ControlLayoutItem(ControlId.L2, 0.165f, 0.60f, 1.0f, false),
            ControlLayoutItem(ControlId.THROTTLE, 0.075f, 0.58f, 1.15f, true),
            ControlLayoutItem(ControlId.RUDDER, 0.44f, 0.80f, 1.05f, true, 1.35f),
            ControlLayoutItem(ControlId.LEFT_STICK, 0.76f, 0.56f, 1.30f, true),
            ControlLayoutItem(ControlId.RIGHT_STICK, 0.27f, 0.52f, 1.0f, false),
            ControlLayoutItem(ControlId.DPAD, 0.35f, 0.75f, 1.0f, false),
            ControlLayoutItem(ControlId.BTN_SELECT, 0.41f, 0.10f, 0.9f, false),
            ControlLayoutItem(ControlId.BTN_START, 0.50f, 0.10f, 0.9f, true),
            ControlLayoutItem(ControlId.BTN_L3, 0.25f, 0.80f, 0.85f, false),
            ControlLayoutItem(ControlId.BTN_R3, 0.76f, 0.84f, 0.85f, false),
            ControlLayoutItem(ControlId.BTN_A, 0.25f, 0.26f, 0.95f, true, 1.15f),
            ControlLayoutItem(ControlId.BTN_B, 0.25f, 0.44f, 0.95f, true, 1.15f),
            ControlLayoutItem(ControlId.BTN_Y, 0.25f, 0.62f, 0.95f, true, 1.15f),
            ControlLayoutItem(ControlId.BTN_X, 0.39f, 0.26f, 0.95f, true, 1.15f),
            ControlLayoutItem(ControlId.R1, 0.925f, 0.12f, 0.95f, true),
            ControlLayoutItem(ControlId.R2, 0.925f, 0.58f, 1.15f, true),
            ControlLayoutItem(ControlId.AUX_1, 0.39f, 0.44f, 0.95f, true, 1.15f),
            ControlLayoutItem(ControlId.AUX_2, 0.53f, 0.26f, 0.95f, true, 1.10f),
            ControlLayoutItem(ControlId.AUX_3, 0.53f, 0.44f, 0.95f, true, 1.10f),
            ControlLayoutItem(ControlId.AUX_4, 0.53f, 0.62f, 0.95f, false, 1.10f),
            ControlLayoutItem(ControlId.AUX_5, 0.39f, 0.62f, 0.95f, false, 1.10f),
            ControlLayoutItem(ControlId.AUX_6, 0.63f, 0.12f, 0.90f, false, 1.10f)
        )

        ControlProfile.FPS -> listOf(
            ControlLayoutItem(ControlId.L1, 0.065f, 0.12f, 1.0f, true),
            ControlLayoutItem(ControlId.L2, 0.065f, 0.59f, 1.05f, true),
            ControlLayoutItem(ControlId.LEFT_STICK, 0.24f, 0.50f, 1.15f, true),
            ControlLayoutItem(ControlId.DPAD, 0.35f, 0.75f, 1.0f, false),
            ControlLayoutItem(ControlId.THROTTLE, 0.16f, 0.58f, 1.0f, false),
            ControlLayoutItem(ControlId.RUDDER, 0.50f, 0.80f, 1.0f, false, 1.25f),
            ControlLayoutItem(ControlId.BTN_SELECT, 0.42f, 0.10f, 0.95f, false),
            ControlLayoutItem(ControlId.BTN_START, 0.50f, 0.10f, 0.95f, true),
            ControlLayoutItem(ControlId.BTN_L3, 0.24f, 0.82f, 0.90f, true),
            ControlLayoutItem(ControlId.BTN_R3, 0.46f, 0.76f, 0.90f, true),
            ControlLayoutItem(ControlId.RIGHT_STICK, 0.65f, 0.66f, 1.20f, true),
            ControlLayoutItem(ControlId.BTN_Y, 0.79f, 0.20f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_A, 0.79f, 0.52f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_X, 0.71f, 0.36f, 1.0f, true),
            ControlLayoutItem(ControlId.BTN_B, 0.85f, 0.36f, 1.0f, true),
            ControlLayoutItem(ControlId.R1, 0.935f, 0.12f, 1.0f, true),
            ControlLayoutItem(ControlId.R2, 0.935f, 0.59f, 1.05f, true),
            ControlLayoutItem(ControlId.AUX_1, 0.45f, 0.32f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_2, 0.55f, 0.32f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_3, 0.45f, 0.50f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_4, 0.55f, 0.50f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_5, 0.36f, 0.20f, 0.9f, false),
            ControlLayoutItem(ControlId.AUX_6, 0.64f, 0.20f, 0.9f, false)
        )
    }

    fun labelFor(profile: ControlProfile, id: ControlId): String = when (profile) {
        ControlProfile.STANDARD -> when (id) {
            ControlId.L1 -> "L1"
            ControlId.L2 -> "L2 // BRK"
            ControlId.R1 -> "R1"
            ControlId.R2 -> "R2 // ACC"
            ControlId.LEFT_STICK -> "L-STK"
            ControlId.RIGHT_STICK -> "R-STK"
            ControlId.DPAD -> "HAT-8"
            ControlId.THROTTLE -> "THR 0-255"
            ControlId.RUDDER -> "RUDDER"
            ControlId.BTN_A -> "A"
            ControlId.BTN_B -> "B"
            ControlId.BTN_X -> "X"
            ControlId.BTN_Y -> "Y"
            ControlId.BTN_SELECT -> "SEL"
            ControlId.BTN_START -> "STR"
            ControlId.BTN_L3 -> "L3"
            ControlId.BTN_R3 -> "R3"
            ControlId.AUX_1 -> "AUX1"
            ControlId.AUX_2 -> "AUX2"
            ControlId.AUX_3 -> "AUX3"
            ControlId.AUX_4 -> "AUX4"
            ControlId.AUX_5 -> "AUX5"
            ControlId.AUX_6 -> "AUX6"
        }

        ControlProfile.RACING -> when (id) {
            ControlId.L1 -> "VİTES-"
            ControlId.L2 -> "FREN"
            ControlId.R1 -> "VİTES+"
            ControlId.R2 -> "GAZ"
            ControlId.LEFT_STICK -> "DİREKSİYON"
            ControlId.RIGHT_STICK -> "BAKIS"
            ControlId.DPAD -> "HAT-8"
            ControlId.THROTTLE -> "GAZ SABİT"
            ControlId.RUDDER -> "DİREK. ŞERİT"
            ControlId.BTN_A -> "NİTRO"
            ControlId.BTN_B -> "EL FRENİ"
            ControlId.BTN_X -> "GERİ"
            ControlId.BTN_Y -> "KAMERA"
            ControlId.BTN_SELECT -> "HARİTA"
            ControlId.BTN_START -> "PAUSE"
            ControlId.BTN_L3 -> "L3"
            ControlId.BTN_R3 -> "R3"
            ControlId.AUX_1 -> "FAR"
            ControlId.AUX_2 -> "SİLECEK"
            ControlId.AUX_3 -> "KORNA"
            ControlId.AUX_4 -> "SİN L"
            ControlId.AUX_5 -> "SİN R"
            ControlId.AUX_6 -> "MARŞ"
        }

        ControlProfile.FLIGHT -> when (id) {
            ControlId.L1 -> "FREN"
            ControlId.L2 -> "HAVA FREN"
            ControlId.R1 -> "SİLAH"
            ControlId.R2 -> "ATEŞ"
            ControlId.LEFT_STICK -> "YOKE"
            ControlId.RIGHT_STICK -> "KAMERA STK"
            ControlId.DPAD -> "HAT-8"
            ControlId.THROTTLE -> "GAZ KOLU"
            ControlId.RUDDER -> "DÜMEN (RUDDER)"
            ControlId.BTN_A -> "İNİŞ"
            ControlId.BTN_B -> "FLAP-"
            ControlId.BTN_X -> "KAMERA"
            ControlId.BTN_Y -> "FLAP+"
            ControlId.BTN_SELECT -> "HARİTA"
            ControlId.BTN_START -> "PAUSE"
            ControlId.BTN_L3 -> "L3"
            ControlId.BTN_R3 -> "R3"
            ControlId.AUX_1 -> "OTOPİLOT"
            ControlId.AUX_2 -> "TRIM-"
            ControlId.AUX_3 -> "TRIM+"
            ControlId.AUX_4 -> "RADAR"
            ControlId.AUX_5 -> "FLARE"
            ControlId.AUX_6 -> "KİLİT"
        }

        ControlProfile.FPS -> when (id) {
            ControlId.L1 -> "BOMBA"
            ControlId.L2 -> "ADS"
            ControlId.R1 -> "YAKIN"
            ControlId.R2 -> "ATEŞ"
            ControlId.LEFT_STICK -> "HAREKET"
            ControlId.RIGHT_STICK -> "NİŞAN"
            ControlId.DPAD -> "HAT-8"
            ControlId.THROTTLE -> "THR"
            ControlId.RUDDER -> "LEAN"
            ControlId.BTN_A -> "ZIPLA"
            ControlId.BTN_B -> "EĞİL"
            ControlId.BTN_X -> "ŞARJÖR"
            ControlId.BTN_Y -> "SİLAH"
            ControlId.BTN_SELECT -> "SKOR"
            ControlId.BTN_START -> "MENÜ"
            ControlId.BTN_L3 -> "KOŞ"
            ControlId.BTN_R3 -> "ÇÖMEL"
            ControlId.AUX_1 -> "ETKİLEŞ"
            ControlId.AUX_2 -> "EKİPMAN"
            ControlId.AUX_3 -> "İŞARET"
            ControlId.AUX_4 -> "HARİTA"
            ControlId.AUX_5 -> "SES"
            ControlId.AUX_6 -> "ÖZEL"
        }
    }

    fun isStickyTrigger(profile: ControlProfile, id: ControlId): Boolean =
        id == ControlId.THROTTLE

    fun toJson(items: List<ControlLayoutItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val c = item.clamped()
            val obj = JSONObject()
            obj.put("id", c.id.name)
            obj.put("cx", c.cx.toDouble())
            obj.put("cy", c.cy.toDouble())
            obj.put("scale", c.scale.toDouble())
            obj.put("visible", c.visible)
            obj.put("aspect", c.aspect.toDouble())
            arr.put(obj)
        }
        return arr.toString()
    }

    fun fromJson(json: String?, fallbackProfile: ControlProfile): List<ControlLayoutItem> {
        val defaults = defaultLayout(fallbackProfile)
        if (json.isNullOrBlank()) return defaults
        return runCatching {
            val arr = JSONArray(json)
            val map = LinkedHashMap<ControlId, ControlLayoutItem>(defaults.size)
            for (d in defaults) map[d.id] = d
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val idName = obj.optString("id", "")
                val id = ControlId.entries.firstOrNull { it.name == idName } ?: continue
                val def = map[id] ?: continue
                val cx = obj.optDouble("cx", def.cx.toDouble()).toFloat()
                val cy = obj.optDouble("cy", def.cy.toDouble()).toFloat()
                val scale = obj.optDouble("scale", def.scale.toDouble()).toFloat()
                val visible = obj.optBoolean("visible", def.visible)
                val aspect = obj.optDouble("aspect", def.aspect.toDouble()).toFloat()
                map[id] = ControlLayoutItem(id, cx, cy, scale, visible, aspect).clamped()
            }
            map.values.toList()
        }.getOrDefault(defaults)
    }
}
