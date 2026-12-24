package com.deenasty.zakatkita

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToLong

class MainActivity : AppCompatActivity() {

    private lateinit var store: ZakatStore
    private lateinit var contentContainer: LinearLayout
    private lateinit var adContainer: FrameLayout
    private lateinit var tvRamadanBadge: TextView
    private var adView: AdView? = null
    private var appOpenAd: AppOpenAd? = null
    private var appOpenLoadTimeMs = 0L
    private var isLoadingAppOpen = false
    private var isShowingAppOpen = false
    private var appOpenShownThisLaunch = false
    private var lastAppOpenShownMs = 0L

    private var activeTab = R.id.nav_hitung
    private var calcSubTab = "fitrah" // fitrah | fidyah | penghasilan | maal

    // State kalkulator sementara
    private var fidyahDays = 5
    private var incMonthly = true
    private var incUseBaznas = true
    private var incMain = 10_000_000L
    private var incBonus = 0L
    private var incDebt = 0L
    private var maalSavings = 50_000_000L
    private var maalGoldGrams = 50.0
    private var maalReceivables = 0L
    private var maalDebt = 0L
    private var maalHaulDone = true

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scheduleHaulWork(store.loadHaul())
            toast("Pengingat haul diaktifkan")
        } else {
            toast("Izin notifikasi ditolak; pengingat tetap dicatat di aplikasi")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = ZakatStore(this)
        contentContainer = findViewById(R.id.contentContainer)
        adContainer = findViewById(R.id.adContainer)
        tvRamadanBadge = findViewById(R.id.tvRamadanBadge)

        // Aman dari poni/notch & gesture bar Android terbaru (edge-to-edge)
        val root = findViewById<View>(R.id.rootContainer)
        val header = findViewById<View>(R.id.headerBar)
        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            header.setPadding(dp(16), bars.top + dp(12), dp(16), dp(12))
            bottomNav.setPadding(0, 0, 0, 0)
            adContainer.setPadding(0, dp(4), 0, bars.bottom + dp(4))
            insets
        }

        updateRamadanBadge()
        setupAdMobBanner()

        bottomNav.setOnItemSelectedListener { item ->
            activeTab = item.itemId
            renderCurrentTab()
            findViewById<ScrollView>(R.id.mainScroll).scrollTo(0, 0)
            true
        }

        renderCurrentTab()
    }

    private fun setupAdMobBanner() {
        // Ruang kosong bersih untuk banner AdMob paling bawah (tanpa teks placeholder)
        adContainer.minimumHeight = dp(56)
        adContainer.removeAllViews()

        // Wajib tunggu MobileAds.initialize selesai baru memuat Banner & App Open Ad
        MobileAds.initialize(this) {
            runOnUiThread {
                // 1) Banner AdMob paling bawah
                val banner = AdView(this@MainActivity)
                banner.adUnitId = getString(R.string.admob_banner_id)
                val dm = resources.displayMetrics
                val adWidthDp = (dm.widthPixels / dm.density).toInt().coerceAtLeast(320)
                banner.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this@MainActivity, adWidthDp))
                banner.adListener = object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        android.util.Log.w("ZakatKitaAds", "Banner gagal dimuat: code=" + error.code)
                    }
                }
                adContainer.addView(banner)
                banner.loadAd(AdRequest.Builder().build())
                adView = banner

                // 2) App Open Ad (iklan pop-up saat aplikasi dibuka)
                loadAndShowAppOpenAd()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Saat aplikasi kembali dari background, tampilkan App Open Ad jika sudah siap
        if (appOpenAd != null && !isShowingAppOpen && canShowAppOpenAgain()) {
            showAppOpenAdIfReady()
        } else if (appOpenAd == null && !isLoadingAppOpen && appOpenShownThisLaunch) {
            loadAppOpenAd(showWhenReady = false)
        }
    }

    private fun isAppOpenValid(): Boolean {
        if (appOpenAd == null) return false
        val fourHoursMs = 4L * 60L * 60L * 1000L
        return (System.currentTimeMillis() - appOpenLoadTimeMs) < fourHoursMs
    }

    private fun canShowAppOpenAgain(): Boolean {
        // Jeda minimal 30 menit agar nyaman untuk pengguna produksi
        return (System.currentTimeMillis() - lastAppOpenShownMs) >= 30L * 60_000L
    }

    private fun loadAndShowAppOpenAd() {
        loadAppOpenAd(showWhenReady = true)
    }

    private fun loadAppOpenAd(showWhenReady: Boolean) {
        if (isLoadingAppOpen || isAppOpenValid()) {
            if (showWhenReady && isAppOpenValid()) showAppOpenAdIfReady()
            return
        }
        isLoadingAppOpen = true
        AppOpenAd.load(
            this,
            getString(R.string.admob_app_open_id),
            AdRequest.Builder().build(),
            object : AppOpenAd.AppOpenAdLoadCallback() {
                override fun onAdLoaded(ad: AppOpenAd) {
                    isLoadingAppOpen = false
                    appOpenAd = ad
                    appOpenLoadTimeMs = System.currentTimeMillis()
                    if (showWhenReady && !appOpenShownThisLaunch && !isFinishing && !isDestroyed) {
                        showAppOpenAdIfReady()
                    }
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    isLoadingAppOpen = false
                    appOpenAd = null
                    android.util.Log.w("ZakatKitaAds", "App Open gagal dimuat: code=" + error.code)
                }
            }
        )
    }

    private fun showAppOpenAdIfReady() {
        val ad = appOpenAd ?: return
        if (isShowingAppOpen || isFinishing || isDestroyed || !isAppOpenValid()) return
        isShowingAppOpen = true
        appOpenShownThisLaunch = true
        lastAppOpenShownMs = System.currentTimeMillis()
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                appOpenAd = null
                isShowingAppOpen = false
                loadAppOpenAd(showWhenReady = false)
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                appOpenAd = null
                isShowingAppOpen = false
                android.util.Log.w("ZakatKitaAds", "App Open gagal tampil: code=" + adError.code)
                loadAppOpenAd(showWhenReady = false)
            }
        }
        ad.show(this)
    }

    override fun onDestroy() {
        adView?.destroy()
        super.onDestroy()
    }

    private fun updateRamadanBadge() {
        val days = daysUntilIso("2027-02-08")
        tvRamadanBadge.text = when {
            days > 0 -> "$days hari ke Ramadan"
            days >= -30 -> "Ramadan 1448 H"
            else -> "1448 H / 2027"
        }
    }

    private fun renderCurrentTab() {
        contentContainer.removeAllViews()
        when (activeTab) {
            R.id.nav_hitung -> renderHitung()
            R.id.nav_catatan -> renderCatatan()
            R.id.nav_panduan -> renderPanduan()
            R.id.nav_edukasi -> renderEdukasi()
        }
    }

    // ==================== TAB 1: HITUNG ====================
    private fun renderHitung() {
        val settings = store.loadSettings()

        // 4 Sub-Tab sejajar rapi
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = matchWrap(bottom = dp(12))
        }
        val items = listOf(
            "fitrah" to "Fitrah",
            "fidyah" to "Fidyah",
            "penghasilan" to "Gaji",
            "maal" to "Maal"
        )
        items.forEachIndexed { idx, (id, label) ->
            val selected = calcSubTab == id
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                minHeight = dp(40)
                setTextColor(color(if (selected) R.color.white else R.color.slate_600))
                setBackgroundColor(color(if (selected) R.color.emerald_700 else R.color.white))
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    marginEnd = if (idx < items.lastIndex) dp(6) else 0
                }
                setOnClickListener {
                    calcSubTab = id
                    renderCurrentTab()
                }
            }
            tabsRow.addView(btn)
        }
        contentContainer.addView(tabsRow)

        val card = makeCard()
        when (calcSubTab) {
            "fitrah" -> buildFitrahFamilyCard(card, settings)
            "fidyah" -> buildFidyahCard(card, settings)
            "penghasilan" -> buildIncomeCard(card, settings)
            else -> buildMaalCard(card, settings)
        }
        contentContainer.addView(card)
    }

    // Zakat Fitrah sudah digabung dengan Mode Keluarga (daftar anggota, beras/uang, fidyah opsional)
    private fun buildFitrahFamilyCard(card: LinearLayout, s: ZakatSettings) {
        val list = store.loadFamily()
        card.addView(titleText("Zakat Fitrah & Keluarga"))
        card.addView(mutedText("Takaran 2,5 kg atau 3,5 liter beras per jiwa. Atur tiap anggota keluarga (beras/uang + fidyah bila ada) dalam satu daftar.", bottom = dp(10)))

        var totalBerasKg = 0.0
        var totalFitrahRp = 0L
        var totalFidyahRp = 0L
        var totalFidyahDays = 0
        val waLines = StringBuilder()
        waLines.append("*Ringkasan Zakat Fitrah & Keluarga — ZakatKita*\nJumlah anggota: ${list.size} orang\n\n")

        if (list.isEmpty()) {
            card.addView(mutedText("Belum ada anggota keluarga. Tekan tombol Tambah Anggota di bawah.", bottom = dp(8)))
        } else {
            list.forEachIndexed { idx, m ->
                val fRp = m.fidyahDays * s.fidyahHari
                totalFidyahRp += fRp
                totalFidyahDays += m.fidyahDays
                val fitrahText = if (m.fitrahWithRice) {
                    totalBerasKg += 2.5
                    "Beras 2,5 kg / 3,5 liter"
                } else {
                    totalFitrahRp += s.fitrahUang
                    "Uang ${Formatters.rp(s.fitrahUang)}"
                }
                waLines.append("${idx + 1}. ${m.name}: $fitrahText")
                if (m.fidyahDays > 0) waLines.append(" + Fidyah ${m.fidyahDays} hr (${Formatters.rp(fRp)})")
                waLines.append("\n")

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_info_amber)
                    layoutParams = matchWrap(bottom = dp(8))
                }
                val info = TextView(this).apply {
                    text = "${m.name}\n$fitrahText" + if (m.fidyahDays > 0) " · Fidyah ${m.fidyahDays} hr" else ""
                    textSize = 12f
                    setTextColor(color(R.color.slate_900))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val btnToggle = Button(this).apply {
                    text = if (m.fitrahWithRice) "Beras" else "Uang"
                    isAllCaps = false
                    textSize = 11f
                    setOnClickListener {
                        m.fitrahWithRice = !m.fitrahWithRice
                        store.saveFamily(list)
                        renderCurrentTab()
                    }
                }
                val btnDel = Button(this).apply {
                    text = "Hapus"
                    isAllCaps = false
                    textSize = 11f
                    setTextColor(color(R.color.rose_600))
                    setOnClickListener {
                        list.removeAt(idx)
                        store.saveFamily(list)
                        renderCurrentTab()
                    }
                }
                row.addView(info)
                row.addView(btnToggle)
                row.addView(btnDel)
                card.addView(row)
            }
        }

        val btnAdd = Button(this).apply {
            text = "+ Tambah Anggota Keluarga"
            isAllCaps = false
            layoutParams = matchWrap(bottom = dp(10))
            setOnClickListener { showAddFamilyDialog(list) }
        }
        card.addView(btnAdd)

        val grandTotal = totalFitrahRp + totalFidyahRp
        val totalBerasLiter = totalBerasKg * 1.4
        val berasLabel = "${Formatters.kg(totalBerasKg)} / ${fmtLiter(totalBerasLiter)}"
        val berasEstimateKg = (totalBerasKg * s.berasKgPrice).roundToLong()
        val berasEstimateLiter = (totalBerasLiter * s.berasLiterPrice).roundToLong()
        val explain = "Fitrah uang: ${Formatters.rp(s.fitrahUang)}/jiwa (acuan BAZNAS RI 2026: Rp50.000/jiwa). " +
            "Beras: 2,5 kg atau 3,5 liter/jiwa" + (if (totalBerasKg > 0) " (total $berasLabel, estimasi ${Formatters.rp(berasEstimateKg)} pakai harga ${Formatters.rp(s.berasKgPrice)}/kg atau ${Formatters.rp(berasEstimateLiter)} pakai harga ${Formatters.rp(s.berasLiterPrice)}/liter)" else "") +
            (if (totalFidyahDays > 0) ". Fidyah: $totalFidyahDays hr x ${Formatters.rp(s.fidyahHari)} = ${Formatters.rp(totalFidyahRp)}." else ".")

        waLines.append("\n*Total Tunai: ${Formatters.rp(grandTotal)}*\n")
        if (totalBerasKg > 0) waLines.append("*Total Beras: $berasLabel*\n")
        waLines.append("\n_Dihitung via ZakatKita (estimasi edukatif)_")

        card.addView(resultBox(
            label = "Total Zakat Fitrah (${list.size} jiwa)",
            status = if (totalBerasKg > 0) "+ $berasLabel" else "Siap Dibayar",
            bigValue = if (grandTotal == 0L && totalBerasKg > 0) berasLabel else Formatters.rp(grandTotal),
            subValue = "Uang Fitrah: ${Formatters.rp(totalFitrahRp)} · Fidyah: ${Formatters.rp(totalFidyahRp)}",
            positive = true
        ))
        card.addView(explainBox(explain))
        card.addView(actionButtons(
            onSave = {
                addRecord(
                    "Fitrah",
                    "Zakat Fitrah & Keluarga (${list.size} jiwa)",
                    "${Formatters.rp(grandTotal)}" + if (totalBerasKg > 0) " + $berasLabel" else "",
                    grandTotal,
                    totalBerasKg
                )
            },
            onShare = { shareOrCopy(waLines.toString()) }
        ))
        card.addView(buildRiceConverterCard(s))
    }

    private fun fmtLiter(liter: Double): String {
        val rounded = (liter * 10.0).roundToLong() / 10.0
        val text = if (rounded % 1.0 == 0.0) rounded.toLong().toString() else String.format(Locale.US, "%.1f", rounded).replace(".", ",")
        return "$text liter"
    }

    private fun buildRiceConverterCard(s: ZakatSettings): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_info_amber)
            layoutParams = matchWrap(top = dp(12))
        }
        box.addView(titleText("Konversi Beras (kg ↔ liter)"))
        box.addView(mutedText("Standar acuan zakat fitrah: 2,5 kg = 3,5 liter (1 kg ≈ 1,4 liter).", bottom = dp(8)))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = matchWrap(bottom = dp(6))
        }
        val etKg = EditText(this).apply {
            hint = "Kilogram (kg)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 13f
            setText("2.5")
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val etLiter = EditText(this).apply {
            hint = "Liter"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 13f
            setText("3.5")
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(etKg)
        row.addView(etLiter)
        box.addView(row)

        val initEstKg = (2.5 * s.berasKgPrice).roundToLong()
        val initEstLiter = (3.5 * s.berasLiterPrice).roundToLong()
        val tvResult = TextView(this).apply {
            text = "2,5 kg = 3,5 liter\nEstimasi: ${Formatters.rp(initEstKg)} (/kg) · ${Formatters.rp(initEstLiter)} (/liter)"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(R.color.emerald_800))
            layoutParams = matchWrap(bottom = dp(6))
        }
        box.addView(tvResult)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = matchWrap()
        }
        val btnKgToL = Button(this).apply {
            text = "kg → liter"
            isAllCaps = false
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                val kg = etKg.text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0
                val liter = kg * 1.4
                val lRounded = (liter * 100.0).roundToLong() / 100.0
                etLiter.setText(String.format(Locale.US, "%.2f", lRounded).trimEnd('0').trimEnd('.'))
                val estKg = (kg * s.berasKgPrice).roundToLong()
                val estL = (liter * s.berasLiterPrice).roundToLong()
                tvResult.text = "${Formatters.kg(kg)} = ${fmtLiter(liter)}\nEstimasi: ${Formatters.rp(estKg)} (/kg) · ${Formatters.rp(estL)} (/liter)"
            }
        }
        val btnLToKg = Button(this).apply {
            text = "liter → kg"
            isAllCaps = false
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener {
                val liter = etLiter.text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0
                val kg = liter / 1.4
                val kRounded = (kg * 100.0).roundToLong() / 100.0
                etKg.setText(String.format(Locale.US, "%.2f", kRounded).trimEnd('0').trimEnd('.'))
                val estKg = (kg * s.berasKgPrice).roundToLong()
                val estL = (liter * s.berasLiterPrice).roundToLong()
                tvResult.text = "${fmtLiter(liter)} = ${Formatters.kg(kg)}\nEstimasi: ${Formatters.rp(estL)} (/liter) · ${Formatters.rp(estKg)} (/kg)"
            }
        }
        btnRow.addView(btnKgToL)
        btnRow.addView(btnLToKg)
        box.addView(btnRow)
        return box
    }

    private fun showAddFamilyDialog(list: MutableList<FamilyMember>) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val etName = EditText(this).apply { hint = "Nama (mis: Anak 1)" }
        val etFidyah = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 13f
            hint = "Hari fidyah (kosongkan jika tidak ada)"
        }
        val cbRice = CheckBox(this).apply { text = "Bayar Zakat Fitrah pakai beras (2,5 kg / 3,5 liter)" }
        layout.addView(etName)
        layout.addView(etFidyah)
        layout.addView(cbRice)

        AlertDialog.Builder(this)
            .setTitle("Tambah Anggota")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val name = etName.text.toString().trim().ifEmpty { "Anggota ${list.size + 1}" }
                val days = max(0, etFidyah.text.toString().toIntOrNull() ?: 0)
                list.add(FamilyMember("fam-${System.currentTimeMillis()}", name, cbRice.isChecked, days))
                store.saveFamily(list)
                renderCurrentTab()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun buildFidyahCard(card: LinearLayout, s: ZakatSettings) {
        card.addView(titleText("Fidyah Puasa"))
        card.addView(mutedText("Untuk uzur syar'i (lansia renta, sakit menahun, atau rekomendasi medis).", bottom = dp(10)))

        card.addView(fieldLabel("Jumlah Hari Tidak Puasa"))
        val etDays = numberEdit(fidyahDays.toString())
        card.addView(etDays)

        val totalRp = fidyahDays * s.fidyahHari
        val explain = "$fidyahDays hari x ${Formatters.rp(s.fidyahHari)}/hari (acuan SK BAZNAS No. 14/2026: Rp65.000/hari, bisa diubah di tab Panduan) = ${Formatters.rp(totalRp)}."

        card.addView(resultBox("Total Fidyah", "$fidyahDays hari", Formatters.rp(totalRp), "Setara memberi makan $fidyahDays orang miskin", true))
        card.addView(explainBox(explain))
        card.addView(actionButtons(
            onSave = {
                fidyahDays = max(0, etDays.text.toString().toIntOrNull() ?: 0)
                addRecord("Fidyah", "Fidyah ($fidyahDays hari)", "$fidyahDays hr x ${Formatters.rp(s.fidyahHari)} = ${Formatters.rp(fidyahDays * s.fidyahHari)}", fidyahDays * s.fidyahHari, 0.0)
            },
            onShare = { shareOrCopy("*Fidyah Puasa ($fidyahDays hari)*\nTotal: ${Formatters.rp(totalRp)}\n$explain\n\n_Dihitung via ZakatKita_") }
        ))
        card.addView(Button(this).apply {
            text = "Perbarui Hitungan"
            isAllCaps = false
            layoutParams = matchWrap(top = dp(8))
            setOnClickListener {
                fidyahDays = max(0, etDays.text.toString().toIntOrNull() ?: 0)
                renderCurrentTab()
            }
        })
    }

    private fun buildIncomeCard(card: LinearLayout, s: ZakatSettings) {
        card.addView(titleText("Zakat Penghasilan"))
        card.addView(mutedText("Kadar 2,5% jika penghasilan bersih mencapai nisab (85g emas).", bottom = dp(10)))

        val cbMonthly = CheckBox(this).apply {
            text = "Mode Bulanan (hilangkan centang untuk Tahunan)"
            isChecked = incMonthly
            textSize = 12f
        }
        val cbPreset = CheckBox(this).apply {
            text = "Gunakan Nisab BAZNAS 2026"
            isChecked = incUseBaznas
            textSize = 12f
        }
        card.addView(cbMonthly)
        card.addView(cbPreset)

        card.addView(fieldLabel("Penghasilan Utama (Rp)", top = dp(6)))
        val etMain = numberEdit(incMain.toString())
        card.addView(etMain)

        card.addView(fieldLabel("Bonus / Tambahan (Rp)", top = dp(8)))
        val etBonus = numberEdit(incBonus.toString())
        card.addView(etBonus)

        card.addView(fieldLabel("Pengurang / Cicilan Wajib (Opsional)", top = dp(8)))
        val etDebt = numberEdit(incDebt.toString())
        card.addView(etDebt)

        val (wajib, zakat, nisab) = Formatters.incomeResult(incMain, incBonus, incDebt, incMonthly, incUseBaznas, s.goldPriceGram)
        val net = max(0L, incMain + incBonus - incDebt)
        val explain = if (wajib) {
            "Penghasilan bersih ${Formatters.rp(net)} >= nisab ${Formatters.rp(nisab)}. Wajib zakat: 2,5% x ${Formatters.rp(net)} = ${Formatters.rp(zakat)}."
        } else {
            "Penghasilan bersih ${Formatters.rp(net)} belum mencapai nisab ${Formatters.rp(nisab)}. Kurang ${Formatters.rp(nisab - net)} lagi."
        }

        card.addView(resultBox(
            label = if (incMonthly) "Zakat Penghasilan / Bulan" else "Zakat Penghasilan / Tahun",
            status = if (wajib) "Wajib Zakat" else "Belum Wajib",
            bigValue = Formatters.rp(zakat),
            subValue = "Bersih: ${Formatters.rp(net)} · Nisab: ${Formatters.rp(nisab)}",
            positive = wajib
        ))
        card.addView(explainBox(explain))
        card.addView(actionButtons(
            onSave = {
                readIncomeFields(etMain, etBonus, etDebt, cbMonthly, cbPreset)
                val (w, z, _) = Formatters.incomeResult(incMain, incBonus, incDebt, incMonthly, incUseBaznas, s.goldPriceGram)
                addRecord("Penghasilan", "Zakat Penghasilan", if (w) "${Formatters.rp(z)} (wajib)" else "Belum wajib nisab", z, 0.0)
            },
            onShare = { shareOrCopy("*Zakat Penghasilan*\nTotal: ${Formatters.rp(zakat)}\n$explain\n\n_Dihitung via ZakatKita_") }
        ))
        card.addView(Button(this).apply {
            text = "Hitung Ulang"
            isAllCaps = false
            layoutParams = matchWrap(top = dp(8))
            setOnClickListener {
                readIncomeFields(etMain, etBonus, etDebt, cbMonthly, cbPreset)
                renderCurrentTab()
            }
        })
    }

    private fun readIncomeFields(m: EditText, b: EditText, d: EditText, cbM: CheckBox, cbP: CheckBox) {
        incMain = max(0L, m.text.toString().toLongOrNull() ?: 0L)
        incBonus = max(0L, b.text.toString().toLongOrNull() ?: 0L)
        incDebt = max(0L, d.text.toString().toLongOrNull() ?: 0L)
        incMonthly = cbM.isChecked
        incUseBaznas = cbP.isChecked
    }

    private fun buildMaalCard(card: LinearLayout, s: ZakatSettings) {
        card.addView(titleText("Zakat Maal & Emas"))
        card.addView(mutedText("Wajib 2,5% jika harta bersih >= nisab 85g emas dan sudah haul 1 tahun.", bottom = dp(10)))

        card.addView(fieldLabel("Tabungan / Deposito / Kas (Rp)"))
        val etSav = numberEdit(maalSavings.toString())
        card.addView(etSav)

        card.addView(fieldLabel("Emas Dimiliki (gram)", top = dp(8)))
        val etGold = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(maalGoldGrams.toString())
            textSize = 14f
        }
        card.addView(etGold)

        card.addView(fieldLabel("Piutang Tertagih (Rp)", top = dp(8)))
        val etRec = numberEdit(maalReceivables.toString())
        card.addView(etRec)

        card.addView(fieldLabel("Hutang Jatuh Tempo (Rp)", top = dp(8)))
        val etDebt = numberEdit(maalDebt.toString())
        card.addView(etDebt)

        val cbHaul = CheckBox(this).apply {
            text = "Harta sudah disimpan selama 1 tahun (haul)"
            isChecked = maalHaulDone
            textSize = 12f
        }
        card.addView(cbHaul)

        val goldVal = (maalGoldGrams * s.goldPriceGram).roundToLong()
        val netWealth = max(0L, maalSavings + goldVal + maalReceivables - maalDebt)
        val nisab = Formatters.goldNisab(s.goldPriceGram)
        val meetsNisab = netWealth >= nisab
        val wajib = meetsNisab && maalHaulDone
        val zakat = if (wajib) (netWealth * 0.025).roundToLong() else 0L
        val explain = "Harta bersih ${Formatters.rp(netWealth)} (termasuk emas ${Formatters.rp(goldVal)}). Nisab 85g emas = ${Formatters.rp(nisab)}. " +
            when {
                !meetsNisab -> "Belum mencapai nisab (kurang ${Formatters.rp(nisab - netWealth)})."
                !maalHaulDone -> "Sudah nisab, namun menunggu genap haul 1 tahun."
                else -> "Wajib zakat 2,5% x ${Formatters.rp(netWealth)} = ${Formatters.rp(zakat)}."
            }

        card.addView(resultBox(
            label = "Zakat Maal (2,5%)",
            status = when {
                wajib -> "Wajib Zakat"
                meetsNisab -> "Menunggu Haul"
                else -> "Belum Nisab"
            },
            bigValue = Formatters.rp(zakat),
            subValue = "Harta bersih: ${Formatters.rp(netWealth)} · Nisab: ${Formatters.rp(nisab)}",
            positive = wajib
        ))
        card.addView(explainBox(explain))
        card.addView(actionButtons(
            onSave = {
                maalSavings = max(0L, etSav.text.toString().toLongOrNull() ?: 0L)
                maalGoldGrams = max(0.0, etGold.text.toString().toDoubleOrNull() ?: 0.0)
                maalReceivables = max(0L, etRec.text.toString().toLongOrNull() ?: 0L)
                maalDebt = max(0L, etDebt.text.toString().toLongOrNull() ?: 0L)
                maalHaulDone = cbHaul.isChecked
                addRecord("Maal", "Zakat Maal & Emas", if (wajib) "${Formatters.rp(zakat)} (wajib)" else "Belum wajib / menunggu haul", zakat, 0.0)
            },
            onShare = { shareOrCopy("*Zakat Maal & Emas*\nTotal: ${Formatters.rp(zakat)}\n$explain\n\n_Dihitung via ZakatKita_") }
        ))
        card.addView(Button(this).apply {
            text = "Hitung Ulang"
            isAllCaps = false
            layoutParams = matchWrap(top = dp(8))
            setOnClickListener {
                maalSavings = max(0L, etSav.text.toString().toLongOrNull() ?: 0L)
                maalGoldGrams = max(0.0, etGold.text.toString().toDoubleOrNull() ?: 0.0)
                maalReceivables = max(0L, etRec.text.toString().toLongOrNull() ?: 0L)
                maalDebt = max(0L, etDebt.text.toString().toLongOrNull() ?: 0L)
                maalHaulDone = cbHaul.isChecked
                renderCurrentTab()
            }
        })
    }

    // ==================== TAB 2: CATATAN & PENGINGAT HAUL ====================
    private fun renderCatatan() {
        val haul = store.loadHaul()
        val haulDays = daysUntilIso(haul.dateIso)

        val haulCard = makeCard()
        haulCard.addView(titleText("Pengingat Haul Tahunan"))
        haulCard.addView(mutedText("Catat tanggal jatuh tempo zakat tahunan Anda agar tidak terlewat.", bottom = dp(8)))

        val etDate = EditText(this).apply {
            setText(haul.dateIso)
            hint = "YYYY-MM-DD (mis: 2027-02-01)"
            textSize = 13f
        }
        val etNote = EditText(this).apply {
            setText(haul.note)
            hint = "Catatan pengingat"
            textSize = 13f
        }
        haulCard.addView(fieldLabel("Tanggal Jatuh Tempo (YYYY-MM-DD)"))
        haulCard.addView(etDate)
        haulCard.addView(fieldLabel("Catatan", top = dp(6)))
        haulCard.addView(etNote)
        haulCard.addView(mutedText("Sisa waktu: ${if (haulDays >= 0) "$haulDays hari lagi" else "lewat ${-haulDays} hari"}", top = dp(4)))

        haulCard.addView(Button(this).apply {
            text = "Simpan & Aktifkan Pengingat"
            isAllCaps = false
            layoutParams = matchWrap(top = dp(8))
            setOnClickListener {
                val updated = HaulConfig(
                    dateIso = etDate.text.toString().trim().ifEmpty { "2027-02-01" },
                    note = etNote.text.toString().trim().ifEmpty { "Cek kembali zakat tahunan Anda." },
                    remindDaysBefore = 7
                )
                store.saveHaul(updated)
                requestNotificationAndSchedule(updated)
                renderCurrentTab()
            }
        })
        contentContainer.addView(haulCard)

        val records = store.loadRecords()
        val totalRencana = records.filter { !it.paid }.sumOf { it.amountRp }
        val totalLunas = records.filter { it.paid }.sumOf { it.amountRp }

        val sumCard = makeCard(top = dp(12))
        sumCard.addView(titleText("Riwayat & Status Bayar"))
        sumCard.addView(mutedText("Rencana: ${Formatters.rp(totalRencana)}  ·  Disalurkan: ${Formatters.rp(totalLunas)}", bottom = dp(8)))

        if (records.isEmpty()) {
            sumCard.addView(mutedText("Belum ada catatan tersimpan. Tekan tombol Simpan di tab Hitung."))
        } else {
            records.forEachIndexed { idx, r ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_card)
                    layoutParams = matchWrap(bottom = dp(8))
                }
                val tv = TextView(this).apply {
                    text = "${r.title} (${r.type})\n${r.summary}\nStatus: ${if (r.paid) "Sudah Disalurkan" else "Rencana"} · ${r.date}"
                    textSize = 12f
                    setTextColor(color(R.color.slate_800))
                }
                val btns = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = matchWrap(top = dp(6))
                }
                val bToggle = Button(this).apply {
                    text = if (r.paid) "Ke Rencana" else "Sudah Bayar"
                    isAllCaps = false
                    textSize = 11f
                    setOnClickListener {
                        r.paid = !r.paid
                        store.saveRecords(records)
                        renderCurrentTab()
                    }
                }
                val bDel = Button(this).apply {
                    text = "Hapus"
                    isAllCaps = false
                    textSize = 11f
                    setTextColor(color(R.color.rose_600))
                    setOnClickListener {
                        records.removeAt(idx)
                        store.saveRecords(records)
                        renderCurrentTab()
                    }
                }
                btns.addView(bToggle)
                btns.addView(bDel)
                row.addView(tv)
                row.addView(btns)
                sumCard.addView(row)
            }
        }
        contentContainer.addView(sumCard)
    }

    private fun requestNotificationAndSchedule(haul: HaulConfig) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        scheduleHaulWork(haul)
        toast("Pengingat haul disimpan")
    }

    private fun scheduleHaulWork(haul: HaulConfig) {
        val daysLeft = daysUntilIso(haul.dateIso) - haul.remindDaysBefore
        val delayDays = max(0L, daysLeft.toLong())
        val req = OneTimeWorkRequestBuilder<HaulReminderWorker>()
            .setInitialDelay(delayDays, TimeUnit.DAYS)
            .setInputData(Data.Builder().putString("note", haul.note).build())
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork(
            HaulReminderWorker.WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            req
        )
    }

    // ==================== TAB 3: PANDUAN ====================
    private fun renderPanduan() {
        val s = store.loadSettings()
        val setCard = makeCard()
        setCard.addView(titleText("Acuan Harga & Nisab (Lokal)"))
        setCard.addView(mutedText("Ubah manual sesuai harga di daerah Anda tanpa butuh internet.", bottom = dp(8)))

        setCard.addView(fieldLabel("Zakat Fitrah Uang / jiwa (Rp)"))
        val etFitrah = numberEdit(s.fitrahUang.toString())
        setCard.addView(etFitrah)

        setCard.addView(fieldLabel("Harga Beras / kg (Rp)", top = dp(8)))
        val etBeras = numberEdit(s.berasKgPrice.toString())
        setCard.addView(etBeras)

        setCard.addView(fieldLabel("Harga Beras / liter (Rp)", top = dp(8)))
        val etBerasLiter = numberEdit(s.berasLiterPrice.toString())
        setCard.addView(etBerasLiter)

        setCard.addView(fieldLabel("Tarif Fidyah / hari (Rp)", top = dp(8)))
        val etFidyah = numberEdit(s.fidyahHari.toString())
        setCard.addView(etFidyah)

        setCard.addView(fieldLabel("Harga Emas / gram (Rp)", top = dp(8)))
        val etGold = numberEdit(s.goldPriceGram.toString())
        setCard.addView(etGold)

        setCard.addView(Button(this).apply {
            text = "Simpan Acuan"
            isAllCaps = false
            layoutParams = matchWrap(top = dp(10))
            setOnClickListener {
                store.saveSettings(
                    ZakatSettings(
                        fitrahUang = max(10_000L, etFitrah.text.toString().toLongOrNull() ?: ZakatDefaults.FITRAH_UANG_2026),
                        berasKgPrice = max(5_000L, etBeras.text.toString().toLongOrNull() ?: ZakatDefaults.BERAS_KG_PRICE_DEFAULT),
                        berasLiterPrice = max(3_000L, etBerasLiter.text.toString().toLongOrNull() ?: ZakatDefaults.BERAS_LITER_PRICE_DEFAULT),
                        fidyahHari = max(5_000L, etFidyah.text.toString().toLongOrNull() ?: ZakatDefaults.FIDYAH_HARI_2026),
                        goldPriceGram = max(100_000L, etGold.text.toString().toLongOrNull() ?: ZakatDefaults.GOLD_PRICE_FROM_NISAB_2026)
                    )
                )
                toast("Acuan harga disimpan")
            }
        })
        contentContainer.addView(setCard)

        val discCard = makeCard(top = dp(12))
        discCard.addView(titleText("Disclaimer & Privasi"))
        discCard.addView(mutedText(
            "ZakatKita adalah aplikasi edukasi independen dari Deenasty Studio dan tidak berafiliasi dengan BAZNAS, Kemenag, atau lembaga pemerintah mana pun. " +
                "Hasil hitung bersifat estimasi, bukan fatwa resmi—untuk kasus khusus silakan konsultasikan dengan amil atau ustadz setempat. " +
                "Seluruh data catatan zakat hanya tersimpan lokal di perangkat Anda. Aplikasi menampilkan iklan banner melalui Google AdMob.",
            top = dp(4)
        ))
        contentContainer.addView(discCard)

        val guideCard = makeCard(top = dp(12))
        guideCard.addView(titleText("Cara Penggunaan Aplikasi"))
        guideCard.addView(mutedText(
            "1. Tab Hitung: pilih sub-menu Fitrah, Fidyah, Gaji, atau Maal sesuai kebutuhan.\n" +
                "2. Fitrah & Keluarga: tekan + Tambah Anggota Keluarga untuk menambah nama, pilihan uang/beras (2,5 kg / 3,5 liter), dan opsional hari fidyah (kosongkan jika tidak ada). Gunakan kartu Konversi Beras untuk menghitung kg ↔ liter sekaligus estimasi harganya.\n" +
                "3. Simpan & Bagikan: tekan Simpan untuk mencatat ke tab Alarm Haul, atau Bagikan / WA untuk mengirim ringkasan.\n" +
                "4. Tab Alarm Haul: lihat riwayat zakat tersimpan, tandai sudah dibayar, dan atur tanggal pengingat haul tahunan.\n" +
                "5. Tab Pengaturan: sesuaikan harga zakat fitrah, harga beras/kg, harga beras/liter, tarif fidyah, dan harga emas sesuai daerah Anda.\n" +
                "6. Tab Edukasi: baca niat zakat, doa ijab qabul, 8 golongan mustahik, perbedaan zakat/infak/sedekah, waktu bayar, nisab & haul.",
            top = dp(6)
        ))
        contentContainer.addView(guideCard)
    }

    // ==================== TAB 4: EDUKASI (pojok kanan) ====================
    private fun renderEdukasi() {
        val sections = listOf(
            Triple(
                "Pengertian Zakat",
                "Secara bahasa, zakat berarti suci, tumbuh, dan berkah. Secara istilah, zakat adalah kadar harta tertentu yang wajib dikeluarkan oleh seorang Muslim apabila telah memenuhi syarat untuk diberikan kepada golongan yang berhak (mustahik).",
                "Zakat termasuk rukun Islam yang ketiga dan berfungsi menyucikan jiwa serta harta."
            ),
            Triple(
                "Niat Zakat Fitrah (Diri Sendiri)",
                "نَوَيْتُ أَنْ أُخْرِجَ زَكَاةَ الْفِطْرِ عَنْ نَفْسِي فَرْضًا لِلَّهِ تَعَالَى\n\nNawaitu an ukhrija zakaatal fithri 'an nafsii fardhan lillaahi ta'aalaa.",
                "Artinya: Aku niat mengeluarkan zakat fitrah untuk diriku sendiri, fardhu karena Allah Ta'ala."
            ),
            Triple(
                "Niat Zakat Fitrah (Seluruh Keluarga)",
                "نَوَيْتُ أَنْ أُخْرِجَ زَكَاةَ الْفِطْرِ عَنِّي وَعَنْ جَمِيعِ مَا يَلْزَمُنِي نَفَقَاتُهُمْ شَرْعًا فَرْضًا لِلَّهِ تَعَالَى\n\nNawaitu an ukhrija zakaatal fithri 'annii wa 'an jamii'i maa yalzamunii nafaqaatuhum syar'an fardhan lillaahi ta'aalaa.",
                "Artinya: Aku niat mengeluarkan zakat fitrah untuk diriku dan seluruh orang yang nafkahnya menjadi tanggunganku, fardhu karena Allah Ta'ala."
            ),
            Triple(
                "Niat Zakat Maal & Penghasilan",
                "نَوَيْتُ أَنْ أُخْرِجَ زَكَاةَ مَالِي فَرْضًا لِلَّهِ تَعَالَى\n\nNawaitu an ukhrija zakaata maalii fardhan lillaahi ta'aalaa.",
                "Artinya: Aku niat mengeluarkan zakat hartaku, fardhu karena Allah Ta'ala."
            ),
            Triple(
                "Doa Ijab Qabul Zakat Fitrah",
                "Ucapan Penyerahan (Muzakki):\n“Saya niat menyerahkan zakat fitrah saya (dan keluarga saya) yang wajib karena Allah Ta'ala.”\n\nDoa Menerima Zakat (Amil / Penerima):\nآجَرَكَ اللَّهُ فِيمَا أَعْطَيْتَ، وَبَارَكَ فِيمَا أَبْقَيْتَ، وَجَعَلَهُ لَكَ طَهُورًا\n\nAajarakallaahu fiimaa a'thaita, wa baaraka fiimaa abqaita, wa ja'alahu laka thahuuran.",
                "Artinya: Semoga Allah memberi pahala atas apa yang engkau berikan, memberkahi harta yang engkau sisakan, dan menjadikannya penyuci bagimu."
            ),
            Triple(
                "Ketentuan Singkat Fidyah",
                "Fidyah wajib bagi orang yang tidak mampu berpuasa Ramadan karena uzur syar'i, seperti lansia renta, penderita sakit berat yang kecil kemungkinan sembuh, atau ibu hamil/menyusui sesuai arahan medis.",
                "Caranya dengan memberi makan satu orang miskin untuk setiap hari puasa yang ditinggalkan."
            ),
            Triple(
                "8 Golongan Penerima Zakat (Mustahik)",
                "1. Fakir (tidak punya harta & pekerjaan layak)\n2. Miskin (penghasilan tidak cukup kebutuhan pokok)\n3. Amil (pengelola zakat)\n4. Mualaf (baru masuk Islam)\n5. Riqab (memerdekakan hamba sahaya)\n6. Gharimin (orang yang berhutang untuk kebutuhan halal)\n7. Fi Sabilillah (perjuangan di jalan Allah)\n8. Ibnu Sabil (musafir yang kehabisan bekal)",
                "Acuan: QS. At-Taubah ayat 60."
            ),
            Triple(
                "Perbedaan Zakat, Infak, dan Sedekah",
                "• Zakat: hukumnya WAJIB bila memenuhi syarat (nisab & haul), kadarnya ditentukan (mis. 2,5% atau 2,5 kg beras), penerimanya terbatas 8 golongan mustahik.\n• Infak: mengeluarkan sebagian harta untuk kebaikan (hukumnya sunnah kecuali nazar/nafkah wajib), jumlah & waktunya bebas, penerima lebih luas (keluarga, masjid, dsb.).\n• Sedekah: cakupannya paling luas, tidak harus berupa harta — bisa berupa tenaga, ilmu, makanan, hingga senyuman dan bantuan ringan.",
                "Ringkasnya: Zakat itu wajib & terukur; Infak berbentuk harta secara sukarela; Sedekah bisa harta maupun amal kebaikan."
            ),
            Triple(
                "Kapan Waktu Membayar Zakat?",
                "• Zakat Fitrah: mulai awal Ramadan sampai sebelum salat Idulfitri. Waktu paling utama (afdal) adalah pagi hari setelah Subuh menjelang salat Id. Jika lewat salat Id, nilainya menjadi sedekah biasa.\n• Zakat Penghasilan: bisa dibayar setiap bulan saat menerima gaji (analog panen) atau digabung setahun sekali.\n• Zakat Maal (Emas/Tabungan): dibayar setelah harta mencapai nisab dan bertahan selama 1 tahun Hijriah (haul).\n• Fidyah: boleh dibayar sejak hari pertama puasa ditinggalkan, selama Ramadan, atau sesudahnya sebelum Ramadan berikutnya.",
                "Catatan: Pastikan zakat fitrah tersalurkan tepat waktu agar penerima bisa memanfaatkannya di hari raya."
            ),
            Triple(
                "Apa Itu Nisab dan Haul?",
                "• Nisab: batas minimum jumlah harta yang mewajibkan seseorang berzakat. Untuk zakat maal & penghasilan, nisab umumnya disetarakan dengan 85 gram emas.\n• Haul: masa kepemilikan harta selama 1 tahun penuh (354 hari kalender Hijriah). Jika harta di bawah nisab sebelum setahun penuh, kewajiban zakat maal gugur.",
                "Acuan nominal nisab di Indonesia diperbarui setiap tahun oleh BAZNAS RI."
            ),
            Triple(
                "Syarat Wajib Zakat Maal",
                "1. Beragama Islam\n2. Merdeka (tidak terikat perbudakan)\n3. Pemilik penuh atas harta tersebut\n4. Harta berkembang atau berpotensi berkembang (tabungan, emas, usaha)\n5. Mencapai nisab\n6. Telah melewati haul (1 tahun Hijriah) untuk harta simpanan\n7. Bebas dari utang jatuh tempo yang mengurangi nilai harta hingga di bawah nisab",
                "Jika salah satu syarat belum terpenuhi, harta tersebut tidak wajib dizakati — namun tetap dianjurkan bersedekah."
            ),
            Triple(
                "Hikmah & Keutamaan Zakat",
                "Zakat membersihkan harta dari hak orang lain, melatih kepedulian sosial, mengurangi kesenjangan ekonomi, serta menghadirkan keberkahan dan ketenangan hati bagi yang menunaikannya.",
                "“Ambillah zakat dari sebagian harta mereka, dengan zakat itu kamu membersihkan dan menyucikan mereka.” (QS. At-Taubah: 103)"
            )
        )

        sections.forEachIndexed { idx, (judul, isi, catatan) ->
            val card = makeCard(top = if (idx == 0) 0 else dp(10))
            card.addView(titleText(judul))
            card.addView(TextView(this).apply {
                text = isi
                textSize = 12.5f
                setTextColor(color(R.color.slate_800))
                setLineSpacing(dp(3).toFloat(), 1f)
                layoutParams = matchWrap(top = dp(6))
            })
            card.addView(TextView(this).apply {
                text = catatan
                textSize = 11f
                setTextColor(color(R.color.emerald_800))
                setTypeface(null, Typeface.ITALIC)
                layoutParams = matchWrap(top = dp(6))
            })
            contentContainer.addView(card)
        }
    }

    // ==================== HELPER UI & UTIL ====================
    private fun addRecord(type: String, title: String, summary: String, amountRp: Long, berasKg: Double) {
        val list = store.loadRecords()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        list.add(0, ZakatRecord("rec-${System.currentTimeMillis()}", type, title, summary, amountRp, berasKg, false, today))
        store.saveRecords(list)
        toast(title + " disimpan ke tab Alarm Haul")
    }

    private fun shareOrCopy(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ZakatKita", text))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, "Bagikan ringkasan zakat"))
    }

    private fun daysUntilIso(dateIso: String): Int {
        return runCatching {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val target = sdf.parse(dateIso) ?: return 0
            val todayStr = sdf.format(Date())
            val today = sdf.parse(todayStr) ?: return 0
            ((target.time - today.time) / (1000L * 60L * 60L * 24L)).toInt()
        }.getOrDefault(0)
    }

    private fun makeCard(top: Int = 0): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_card)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = matchWrap(top = top)
    }

    private fun titleText(s: String) = TextView(this).apply {
        text = s
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        setTextColor(color(R.color.slate_900))
    }

    private fun mutedText(s: String, top: Int = 0, bottom: Int = 0) = TextView(this).apply {
        text = s
        textSize = 12f
        setTextColor(color(R.color.slate_500))
        layoutParams = matchWrap(top = top, bottom = bottom)
    }

    private fun fieldLabel(s: String, top: Int = 0) = TextView(this).apply {
        text = s
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        setTextColor(color(R.color.slate_800))
        layoutParams = matchWrap(top = top, bottom = dp(2))
    }

    private fun numberEdit(defaultValue: String) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(defaultValue)
        textSize = 14f
        minHeight = dp(44)
    }

    private fun resultBox(label: String, status: String, bigValue: String, subValue: String, positive: Boolean): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@MainActivity, if (positive) R.drawable.bg_result_emerald else R.drawable.bg_result_slate)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = matchWrap(top = dp(12))

            addView(TextView(this@MainActivity).apply {
                text = "$label · $status"
                textSize = 11f
                setTextColor(color(R.color.emerald_100))
            })
            addView(TextView(this@MainActivity).apply {
                text = bigValue
                textSize = 24f
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(R.color.white))
                layoutParams = matchWrap(top = dp(2))
            })
            addView(TextView(this@MainActivity).apply {
                text = subValue
                textSize = 11f
                setTextColor(color(R.color.emerald_100))
            })
        }
    }

    private fun explainBox(textValue: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_info_amber)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = matchWrap(top = dp(10))

            addView(TextView(this@MainActivity).apply {
                text = "Kok angkanya segini?"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(R.color.amber_900))
            })
            addView(TextView(this@MainActivity).apply {
                text = textValue
                textSize = 11.5f
                setTextColor(color(R.color.amber_900))
                layoutParams = matchWrap(top = dp(2))
            })
        }
    }

    private fun actionButtons(onSave: () -> Unit, onShare: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = matchWrap(top = dp(12))

            val btnSave = Button(this@MainActivity).apply {
                text = "Simpan"
                isAllCaps = false
                setTextColor(color(R.color.white))
                setBackgroundColor(color(R.color.emerald_700))
                layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) }
                setOnClickListener { onSave() }
            }
            val btnShare = Button(this@MainActivity).apply {
                text = "Bagikan / WA"
                isAllCaps = false
                setTextColor(color(R.color.emerald_800))
                setBackgroundColor(color(R.color.emerald_50))
                layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                setOnClickListener { onShare() }
            }
            addView(btnSave)
            addView(btnShare)
        }
    }

    private fun matchWrap(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = top
        bottomMargin = bottom
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun color(resId: Int) = ContextCompat.getColor(this, resId)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
