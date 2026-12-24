package com.deenasty.zakatkita

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

// Acuan resmi BAZNAS RI 2026 (dapat diubah manual oleh user di menu Pengaturan)
object ZakatDefaults {
    const val FITRAH_UANG_2026 = 50_000L
    const val BERAS_KG_PRICE_DEFAULT = 16_000L
    const val BERAS_LITER_PRICE_DEFAULT = 11_500L
    const val FIDYAH_HARI_2026 = 65_000L
    const val NISAB_MONTHLY_2026 = 7_640_144L
    const val NISAB_ANNUAL_2026 = 91_681_728L
    const val GOLD_PRICE_FROM_NISAB_2026 = 1_078_609L // Rp91.681.728 / 85 gram emas
}

data class ZakatSettings(
    val fitrahUang: Long = ZakatDefaults.FITRAH_UANG_2026,
    val berasKgPrice: Long = ZakatDefaults.BERAS_KG_PRICE_DEFAULT,
    val berasLiterPrice: Long = ZakatDefaults.BERAS_LITER_PRICE_DEFAULT,
    val fidyahHari: Long = ZakatDefaults.FIDYAH_HARI_2026,
    val goldPriceGram: Long = ZakatDefaults.GOLD_PRICE_FROM_NISAB_2026
)

data class FamilyMember(
    val id: String,
    var name: String,
    var fitrahWithRice: Boolean = false,
    var fidyahDays: Int = 0
)

data class ZakatRecord(
    val id: String,
    val type: String,
    val title: String,
    val summary: String,
    val amountRp: Long,
    val berasKg: Double,
    var paid: Boolean,
    val date: String
)

data class HaulConfig(
    val dateIso: String = "2027-02-01",
    val note: String = "Cek ulang tabungan & emas menjelang Ramadan 1448 H",
    val remindDaysBefore: Int = 7
)

object Formatters {
    private val localeId = Locale("id", "ID")

    fun rp(value: Long): String {
        val nf = NumberFormat.getNumberInstance(localeId)
        return "Rp" + nf.format(max(0L, value))
    }

    fun kg(value: Double): String {
        return String.format(localeId, "%.1f kg", value).replace(",0 ", " ")
    }

    fun goldNisab(goldPriceGram: Long): Long = 85L * max(100_000L, goldPriceGram)

    fun incomeResult(
        main: Long,
        bonus: Long,
        debt: Long,
        monthly: Boolean,
        useBaznasPreset: Boolean,
        goldPriceGram: Long
    ): Triple<Boolean, Long, Long> {
        val net = max(0L, main + bonus - debt)
        val nisab = if (useBaznasPreset) {
            if (monthly) ZakatDefaults.NISAB_MONTHLY_2026 else ZakatDefaults.NISAB_ANNUAL_2026
        } else {
            val annual = goldNisab(goldPriceGram)
            if (monthly) (annual / 12.0).roundToLong() else annual
        }
        val wajib = net >= nisab
        val zakat = if (wajib) (net * 0.025).roundToLong() else 0L
        return Triple(wajib, zakat, nisab)
    }
}
