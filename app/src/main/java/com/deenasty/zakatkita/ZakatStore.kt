package com.deenasty.zakatkita

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// Penyimpanan 100% lokal (offline) memakai SharedPreferences + JSON.
// Ringan, tanpa database server, dan tidak memerlukan izin penyimpanan file.
class ZakatStore(context: Context) {
    private val prefs = context.getSharedPreferences("zakatkita_prefs", Context.MODE_PRIVATE)

    fun loadSettings(): ZakatSettings {
        val raw = prefs.getString("settings", null) ?: return ZakatSettings()
        return runCatching {
            val o = JSONObject(raw)
            ZakatSettings(
                fitrahUang = o.optLong("fitrahUang", ZakatDefaults.FITRAH_UANG_2026),
                berasKgPrice = o.optLong("berasKgPrice", ZakatDefaults.BERAS_KG_PRICE_DEFAULT),
                berasLiterPrice = o.optLong("berasLiterPrice", ZakatDefaults.BERAS_LITER_PRICE_DEFAULT),
                fidyahHari = o.optLong("fidyahHari", ZakatDefaults.FIDYAH_HARI_2026),
                goldPriceGram = o.optLong("goldPriceGram", ZakatDefaults.GOLD_PRICE_FROM_NISAB_2026)
            )
        }.getOrDefault(ZakatSettings())
    }

    fun saveSettings(s: ZakatSettings) {
        val o = JSONObject()
            .put("fitrahUang", s.fitrahUang)
            .put("berasKgPrice", s.berasKgPrice)
            .put("berasLiterPrice", s.berasLiterPrice)
            .put("fidyahHari", s.fidyahHari)
            .put("goldPriceGram", s.goldPriceGram)
        prefs.edit().putString("settings", o.toString()).apply()
    }

    fun loadFamily(): MutableList<FamilyMember> {
        val raw = prefs.getString("family", null)
        if (raw == null) {
            return mutableListOf(
                FamilyMember("fam-1", "Ayah", false, 0),
                FamilyMember("fam-2", "Ibu", false, 0)
            )
        }
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                FamilyMember(
                    id = o.optString("id", "fam-$i"),
                    name = o.optString("name", "Anggota"),
                    fitrahWithRice = o.optBoolean("fitrahWithRice", false),
                    fidyahDays = o.optInt("fidyahDays", 0)
                )
            }
        }.getOrDefault(mutableListOf())
    }

    fun saveFamily(list: List<FamilyMember>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("fitrahWithRice", m.fitrahWithRice)
                    .put("fidyahDays", m.fidyahDays)
            )
        }
        prefs.edit().putString("family", arr.toString()).apply()
    }

    fun loadRecords(): MutableList<ZakatRecord> {
        val raw = prefs.getString("records", null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ZakatRecord(
                    id = o.optString("id", "rec-$i"),
                    type = o.optString("type", "Zakat"),
                    title = o.optString("title", "Catatan Zakat"),
                    summary = o.optString("summary", ""),
                    amountRp = o.optLong("amountRp", 0L),
                    berasKg = o.optDouble("berasKg", 0.0),
                    paid = o.optBoolean("paid", false),
                    date = o.optString("date", "")
                )
            }
        }.getOrDefault(mutableListOf())
    }

    fun saveRecords(list: List<ZakatRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("type", r.type)
                    .put("title", r.title)
                    .put("summary", r.summary)
                    .put("amountRp", r.amountRp)
                    .put("berasKg", r.berasKg)
                    .put("paid", r.paid)
                    .put("date", r.date)
            )
        }
        prefs.edit().putString("records", arr.toString()).apply()
    }

    fun loadHaul(): HaulConfig {
        val raw = prefs.getString("haul", null) ?: return HaulConfig()
        return runCatching {
            val o = JSONObject(raw)
            HaulConfig(
                dateIso = o.optString("dateIso", "2027-02-01"),
                note = o.optString("note", "Cek ulang tabungan & emas"),
                remindDaysBefore = o.optInt("remindDaysBefore", 7)
            )
        }.getOrDefault(HaulConfig())
    }

    fun saveHaul(h: HaulConfig) {
        val o = JSONObject()
            .put("dateIso", h.dateIso)
            .put("note", h.note)
            .put("remindDaysBefore", h.remindDaysBefore)
        prefs.edit().putString("haul", o.toString()).apply()
    }
}
