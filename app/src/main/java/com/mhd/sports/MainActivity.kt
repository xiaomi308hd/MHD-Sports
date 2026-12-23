package com.mhd.sports

import android.animation.ObjectAnimator
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var tvDate: TextView
    private lateinit var tvTime: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvHeading: TextView
    private lateinit var content: LinearLayout
    private lateinit var sportBarHost: LinearLayout
    private lateinit var btnReload: ImageView
    private var spinAnim: ObjectAnimator? = null
    private lateinit var pillUpdate: TextView
    private var lastUpdateCheckAt = 0L
    private val navItems = mutableMapOf<String, TextView>()
    private var activeSection = "home"

    private var all: List<Channel> = emptyList()
    private var highlights: List<SportsData.Highlight> = emptyList()
    private var standings: SportsData.StandingsResult? = null
    private var selectedCompetition = ""
    private var loadingStandings = false
    private var lastSportsRefreshAt = 0L
    private var loadingHighlights = false
    private var highlightQuery = ""
    private var highlightSearch: EditText? = null
    private var lastHighlightRefreshAt = 0L
    private var lastSig = ""
    private var secs = 0
    private var loadingData = false
    private var lastDataRefreshAt = 0L
    private var loadedStationNames: List<String> = emptyList()
    private var pending: Updater.Release? = null
    private var downloading = false
    private val adapters = mutableListOf<ChannelAdapter>()

    private val dateFmt = SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi", "VN"))
    private val dateFmtShort = SimpleDateFormat("EEE, dd/MM", Locale("vi", "VN"))
    /** Màn hình hẹp (điện thoại dọc): thu nhỏ thanh trên cùng cho vừa. */
    private val compact get() = resources.configuration.screenWidthDp < 520
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    // Mỗi giây: cập nhật đồng hồ và lọc lại trận theo giờ
    private val tick = object : Runnable {
        override fun run() {
            val now = Date()
            tvDate.text = (if (compact) dateFmtShort else dateFmt).format(now)
            tvTime.text = timeFmt.format(now)
            render()
            secs++
            if (secs % 30 == 0) {
                refreshDataIfDue()
                refreshHighlightsIfDue()
                refreshSportsDataIfDue()
            }
            if (secs % 600 == 0) checkUpdate()              // 10 phút kiểm tra bản APK mới một lần
            ui.postDelayed(this, 1000 - now.time % 1000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("p", MODE_PRIVATE)
        // Xoá link người dùng đã lưu từ các bản cũ (tính năng nhập link đã bị gỡ).
        getSharedPreferences("links", MODE_PRIVATE).edit().clear().apply()

        val root = FrameLayout(this)
        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.bg_stadium); scaleType = ImageView.ScaleType.CENTER_CROP
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x66000000, 0x40000000, 0xCC000000.toInt())
            )
        }, FrameLayout.LayoutParams(MATCH, MATCH))

        // Khung chính: sidebar điều hướng cố định bên trái + nội dung bên phải.
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(if (compact) 8 else 12), dp(8), dp(if (compact) 8 else 12), dp(8))
        }

        val sidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Glass.glass(this@MainActivity, 22f, tint = 0xE9081424.toInt())
            setPadding(dp(if (compact) 8 else 12), dp(14), dp(if (compact) 8 else 12), dp(12))
        }
        val sideWidth = dp(if (compact) 126 else 190)
        val sideLogo = ImageView(this).apply {
            setImageResource(R.drawable.app_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = Config.APP_NAME
        }
        sidebar.addView(sideLogo, LinearLayout.LayoutParams(MATCH, dp(if (compact) 58 else 78)).also {
            it.bottomMargin = dp(8)
        })
        if (!compact) sidebar.addView(TextView(this).apply {
            text = "THỂ THAO TRỰC TUYẾN"
            setTextColor(Glass.TEXT2); textSize = 9f; gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD); letterSpacing = 1.1f
        }, LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(18) })

        fun navButton(key: String, label: String, glyph: String, action: () -> Unit) {
            val button = TextView(this).apply {
                text = if (compact) "$glyph\n$label" else "$glyph   $label"
                gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
                setTextColor(Color.WHITE); textSize = if (compact) 11f else 14f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = if (compact) 2 else 1
                setPadding(dp(if (compact) 4 else 12), dp(if (compact) 9 else 13), dp(6), dp(if (compact) 9 else 13))
                isFocusable = true; isClickable = true
                background = Glass.button(this@MainActivity, 13f)
                setOnClickListener { action() }
            }
            navItems[key] = button
            sidebar.addView(button, LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(6) })
        }
        navButton("home", "Trang chủ", "⌂") { selectSection("home") }
        navButton("live", "Trực tiếp", "▶") { selectSection("live") }
        navButton("highlight", "Highlight", "▣") { selectSection("highlight") }
        navButton("standings", "Bảng xếp hạng", "▤") { selectSection("standings") }

        // Danh mục bộ môn được đưa lên đầu danh sách trận đấu để dễ thao tác trên điện thoại.
        shell.addView(sidebar, LinearLayout.LayoutParams(sideWidth, MATCH).also { it.rightMargin = dp(10) })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Thanh trên của vùng nội dung: tiêu đề + đồng hồ + thao tác.
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Glass.glass(this@MainActivity, 20f, tint = 0xD9101D2D.toInt())
            setPadding(dp(14), dp(9), dp(12), dp(9))
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvHeading = TextView(this).apply {
            text = "TRANG CHỦ"; setTextColor(Color.WHITE)
            textSize = if (compact) 15f else 20f; setTypeface(typeface, Typeface.BOLD)
        }
        heading.addView(tvHeading)
        heading.addView(TextView(this).apply {
            text = "Lịch thi đấu · Kết quả · Highlight"
            setTextColor(Glass.TEXT2); textSize = if (compact) 9f else 11f
        })
        bar.addView(heading, LinearLayout.LayoutParams(0, WRAP, 1f))

        pillUpdate = Glass.chip(this, "Có bản mới · Cập nhật").apply {
            background = Glass.accentButton(this@MainActivity)
            visibility = View.GONE; maxLines = 1
            setOnClickListener { pending?.let { if (!downloading) confirmUpdate(it) } }
        }
        bar.addView(pillUpdate, LinearLayout.LayoutParams(WRAP, WRAP).also { it.rightMargin = dp(8) })

        val clock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        tvDate = TextView(this).apply {
            setTextColor(Glass.TEXT2); textSize = if (compact) 9f else 11f; gravity = Gravity.END; maxLines = 1
        }
        tvTime = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = if (compact) 20f else 26f
            setTypeface(typeface, Typeface.BOLD); gravity = Gravity.END; maxLines = 1
        }
        clock.addView(tvDate); clock.addView(tvTime)
        bar.addView(clock, LinearLayout.LayoutParams(WRAP, WRAP).also { it.rightMargin = dp(10) })
        val iconSize = dp(if (compact) 36 else 42)
        btnReload = iconButton(R.drawable.ic_refresh, "Làm mới") { when (activeSection) { "highlight" -> loadHighlights(); "standings" -> loadStandings(); else -> load() }; checkUpdate(manual = false) }
        val btnSettings = iconButton(R.drawable.ic_settings, "Cài đặt") { openSettings() }
        bar.addView(btnReload, LinearLayout.LayoutParams(iconSize, iconSize))
        bar.addView(btnSettings, LinearLayout.LayoutParams(iconSize, iconSize).also { it.leftMargin = dp(6) })
        col.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))

        tvStatus = TextView(this).apply {
            setTextColor(Glass.TEXT2); textSize = 11f
            setPadding(dp(8), dp(8), 0, dp(4))
        }
        col.addView(tvStatus)
        // Khu vực bộ môn nằm ngoài ScrollView: luôn cố định khi cuộn danh sách trận.
        sportBarHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        col.addView(sportBarHost, LinearLayout.LayoutParams(MATCH, WRAP))
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(40))
        }
        col.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; clipToPadding = false
            addView(content)
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        shell.addView(col, LinearLayout.LayoutParams(0, MATCH, 1f))
        root.addView(shell, FrameLayout.LayoutParams(MATCH, MATCH))
        styleNavigation()

        setContentView(root)
        load()
        checkUpdate()
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
        refreshDataIfDue()
        // quay lại ứng dụng: kiểm tra bản APK mới (cách nhau tối thiểu 60 giây để khỏi gọi GitHub liên tục)
        if (System.currentTimeMillis() - lastUpdateCheckAt > 60_000L) checkUpdate()
    }
    override fun onPause() { super.onPause(); ui.removeCallbacks(tick) }

    private fun currentSport(): Sport? {
        val name = prefs.getString("sport", "") ?: ""
        return Sport.values().firstOrNull { it.name == name }
    }

    private fun selectSport(sport: Sport?) {
        prefs.edit().putString("sport", sport?.name ?: "").putBoolean("live_only", false).apply()
        activeSection = "home"
        updateHeading()
        styleNavigation()
        render(true)
    }

    private fun selectSection(section: String) {
        activeSection = section
        if (section == "highlight") loadHighlights()
        if (section == "standings") loadStandings()
        when (section) {
            "home" -> prefs.edit().putString("sport", "").putBoolean("live_only", false).apply()
            "live" -> prefs.edit().putBoolean("live_only", true).apply()
            else -> prefs.edit().putBoolean("live_only", false).apply()
        }
        updateHeading()
        styleNavigation()
        render(true)
    }

    private fun updateHeading() {
        tvHeading.text = when (activeSection) {
            "live" -> "TRỰC TIẾP HÔM NAY"
            "highlight" -> "HIGHLIGHT"
            "standings" -> "BẢNG XẾP HẠNG"
            else -> currentSport()?.let { it.symbol + "  " + it.label.uppercase(Locale("vi", "VN")) } ?: "TRANG CHỦ"
        }
    }

    private fun styleNavigation() {
        navItems.forEach { (key, button) ->
            val selected = when {
                key == activeSection -> true
                key == "live" && activeSection == "live" -> true
                else -> false
            }
            button.background = if (selected) Glass.accentButton(this, 13f) else Glass.button(this, 13f)
        }
    }

    private fun iconButton(res: Int, desc: String, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(res)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = dp(10); setPadding(pad, pad, pad, pad)
        isFocusable = true; isClickable = true
        background = Glass.button(this@MainActivity, 23f)
        setOnClickListener { onClick() }
    }

    private fun spinReload(on: Boolean) {
        spinAnim?.cancel(); spinAnim = null
        if (on) {
            spinAnim = ObjectAnimator.ofFloat(btnReload, View.ROTATION, 0f, 360f).apply {
                duration = 900; repeatCount = ObjectAnimator.INFINITE; interpolator = LinearInterpolator(); start()
            }
        } else btnReload.rotation = 0f
    }

    // ---------- cài đặt: lọc theo giờ / sắp xếp / cập nhật ----------
    private fun openSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(6))
        }
        lateinit var dialog: AlertDialog
        fun row(text: String, accent: Boolean = false, action: (TextView) -> Unit): TextView {
            val t = TextView(this).apply {
                this.text = text; setTextColor(Color.WHITE); textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                isFocusable = true; isClickable = true
                background = if (accent) Glass.accentButton(this@MainActivity, 16f) else Glass.button(this@MainActivity, 16f)
                setOnClickListener { action(this) }
            }
            box.addView(t, LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(8) })
            return t
        }
        fun filterText() = if (prefs.getBoolean("filter", true)) "Lọc theo giờ: Bật" else "Lọc theo giờ: Tắt"
        row(filterText(), accent = prefs.getBoolean("filter", true)) { t ->
            val on = !prefs.getBoolean("filter", true)
            prefs.edit().putBoolean("filter", on).apply()
            t.text = filterText()
            t.background = if (on) Glass.accentButton(this, 16f) else Glass.button(this, 16f)
            render(true)
        }
        row("Sắp xếp, ẩn/hiện nhóm") { dialog.dismiss(); askOrder() }
                val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        row("Kiểm tra bản cập nhật  ·  đang dùng $ver") { dialog.dismiss(); checkUpdate(manual = true) }
        dialog = AlertDialog.Builder(this)
            .setTitle("Cài đặt")
            .setView(box)
            .setNegativeButton("Đóng", null)
            .showGlass()
    }

    private fun AlertDialog.Builder.showGlass() = create().also { d ->
        d.show()
        d.window?.setBackgroundDrawable(Glass.glass(this@MainActivity, 24f, tint = 0xF2101012.toInt()))
    }

    // ---------- nguồn phát (MiHD Sports 1 / 2) ----------
    private var sourceGen = 0
    private fun sourceIndex() = prefs.getInt("source_idx", 0).coerceIn(0, Config.DATA_SOURCES.lastIndex)
    private fun currentSource() = Config.DATA_SOURCES[sourceIndex()]

    private fun askSource() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(6))
        }
        lateinit var dlg: AlertDialog
        Config.DATA_SOURCES.forEachIndexed { i, src ->
            val on = i == sourceIndex()
            box.addView(TextView(this).apply {
                text = (if (on) "✓  " else "") + src.name
                setTextColor(Color.WHITE); textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                isFocusable = true; isClickable = true
                background = if (on) Glass.accentButton(this@MainActivity, 16f) else Glass.button(this@MainActivity, 16f)
                setOnClickListener { dlg.dismiss(); if (i != sourceIndex()) switchSource(i) }
            }, LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(8) })
        }
        dlg = AlertDialog.Builder(this)
            .setTitle("Chọn nguồn phát")
            .setView(box)
            .setNegativeButton("Đóng", null)
            .showGlass()
    }

    private fun switchSource(i: Int) {
        prefs.edit().putInt("source_idx", i).apply()
        sourceGen++            // bỏ kết quả của lần tải nguồn cũ nếu còn đang chạy
        loadingData = false
        all = emptyList()
        loadedStationNames = emptyList()
        lastSig = ""
        lastDataRefreshAt = 0L
        render(true)
        load()
    }

    private fun refreshDataIfDue() {
        val interval = Config.DATA_REFRESH_MIN * 60_000L
        if (!loadingData && (lastDataRefreshAt == 0L || System.currentTimeMillis() - lastDataRefreshAt >= interval)) {
            load(silent = true)
        }
    }

    private fun load(silent: Boolean = false) {
        if (loadingData) return
        val src = currentSource()
        val url = src.url
        val gen = sourceGen
        loadingData = true
        if (!silent) spinReload(true)
        if (!silent || all.isEmpty()) tvStatus.text = "Đang tải dữ liệu nhà đài…"
        lifecycleScope.launch {
            try {
                val result = SourceLoader.loadCatalog(url)
                if (gen != sourceGen) return@launch
                if (result.channels.isEmpty()) error("Nguồn không có trận đấu hoặc kênh phát hợp lệ")
                all = result.channels
                loadedStationNames = result.stationNames
                lastDataRefreshAt = System.currentTimeMillis()
                lastSig = ""
                render(true)
                tvStatus.text = "${src.name} · Đã cập nhật ${all.size} trận/kênh · ${result.stationCount} nhà đài" +
                    (if (result.failedStations.isNotEmpty()) " · ${result.failedStations.size} nguồn tạm lỗi" else "") +
                    " · Tự làm mới mỗi ${Config.DATA_REFRESH_MIN} phút"
            } catch (e: Exception) {
                if (gen != sourceGen) return@launch
                if (all.isEmpty()) tvStatus.text = "Lỗi tải dữ liệu: ${Config.scrub(e.message)}"
                else tvStatus.text = "Không cập nhật được · Đang dùng dữ liệu đã tải trước đó (${Config.scrub(e.message)})"
            } finally {
                if (gen == sourceGen) {
                    loadingData = false
                    spinReload(false)
                }
            }
        }
    }

    private fun refreshHighlightsIfDue() {
        val interval = 30 * 60_000L
        if (activeSection == "highlight" && !loadingHighlights &&
            (lastHighlightRefreshAt == 0L || System.currentTimeMillis() - lastHighlightRefreshAt >= interval)) loadHighlights(silent = true)
    }

    private fun refreshSportsDataIfDue() {
        val interval = 6 * 60 * 60_000L
        if (System.currentTimeMillis() - lastSportsRefreshAt >= interval) {
            if (activeSection == "standings" && !loadingStandings) loadStandings(silent = true)
            if (activeSection == "highlight" && !loadingHighlights) loadHighlights(silent = true)
        }
    }

    private fun loadHighlights(silent: Boolean = false) {
        if (loadingHighlights) return
        loadingHighlights = true
        lastHighlightRefreshAt = System.currentTimeMillis()
        if (!silent && highlights.isEmpty()) tvStatus.text = "Đang cập nhật Highlight…"
        lifecycleScope.launch {
            try {
                highlights = SportsData.loadHighlights()
                lastHighlightRefreshAt = System.currentTimeMillis(); lastSportsRefreshAt = lastHighlightRefreshAt
                if (activeSection == "highlight") render(true)
            } catch (e: Exception) {
                if (activeSection == "highlight") tvStatus.text = if (highlights.isEmpty()) "Chưa tải được dữ liệu Highlight. Kiểm tra kết nối hoặc chờ lần cập nhật tiếp theo." else "Không cập nhật được · Đang giữ ${highlights.size} video đã tải trước đó"
            } finally { loadingHighlights = false }
        }
    }

    private fun loadStandings(silent: Boolean = false) {
        if (loadingStandings) return
        loadingStandings = true
        lastSportsRefreshAt = System.currentTimeMillis()
        if (!silent && standings == null) tvStatus.text = "Đang tải bảng xếp hạng…"
        lifecycleScope.launch {
            try {
                standings = SportsData.loadStandings(); lastSportsRefreshAt = System.currentTimeMillis()
                if (selectedCompetition.isBlank() || standings?.competitions?.none { it.code == selectedCompetition } == true) selectedCompetition = standings?.competitions?.firstOrNull()?.code.orEmpty()
                if (activeSection == "standings") render(true)
            } catch (e: Exception) {
                if (activeSection == "standings") tvStatus.text = if (standings == null) "Chưa có dữ liệu bảng xếp hạng. Dữ liệu sẽ được đồng bộ khi máy chủ hoàn tất lần cập nhật đầu tiên." else "Không thể làm mới · Đang hiển thị dữ liệu đã tải trước đó"
            } finally { loadingStandings = false }
        }
    }

    private fun renderHighlights() {
        sportBarHost.visibility = View.GONE
        content.removeAllViews(); adapters.clear()
        if (highlights.isEmpty()) {
            tvStatus.text = if (loadingHighlights) "Đang tải danh sách Highlight…" else "Chưa có video Highlight mới."
            if (!loadingHighlights) loadHighlights(silent = true)
            return
        }
        val search = EditText(this).apply {
            hint = "Tìm trận, đội bóng hoặc giải đấu…"; setSingleLine(true); textSize = 14f
            setTextColor(Color.WHITE); setHintTextColor(Glass.TEXT2); setPadding(dp(16), dp(10), dp(16), dp(10))
            background = Glass.glass(this@MainActivity, 16f, tint = 0xD9101D2D.toInt()); setText(highlightQuery)
            setOnEditorActionListener { _, actionId, _ -> if (actionId == EditorInfo.IME_ACTION_SEARCH) { highlightQuery = text?.toString().orEmpty(); render(true); true } else false }
        }
        content.addView(search, LinearLayout.LayoutParams(MATCH, dp(48)).also { it.bottomMargin = dp(10) })
        val filtered = highlights.filter { highlightQuery.isBlank() || (it.title + " " + it.league).contains(highlightQuery, true) }
        filtered.groupBy { it.league.ifBlank { "Highlight bóng đá" } }.forEach { (league, videos) ->
            content.addView(TextView(this).apply { text = "$league  ·  ${videos.size} video"; setTextColor(Color.WHITE); textSize = 18f; setTypeface(typeface, Typeface.BOLD); setPadding(dp(4), dp(14), 0, dp(8)) })
            videos.forEach { video ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(12), dp(8))
                    isFocusable = true
                    isFocusableInTouchMode = false
                    isClickable = true
                    // Focus is applied to these Highlight rows (not ChannelAdapter).
                    // Use a drawable with an explicit stroke so the focused row is
                    // unmistakable on Android TV DPAD navigation.
                    fun cardBackground(focused: Boolean) = GradientDrawable().apply {
                        cornerRadius = dp(16).toFloat()
                        setColor(if (focused) 0xF02B5D86.toInt() else 0xD9101D2D.toInt())
                        setStroke(
                            dp(if (focused) 3 else 1),
                            if (focused) 0xFFFFB347.toInt() else 0x665DA9E8
                        )
                    }
                    background = cardBackground(false)
                    stateListAnimator = null
                    setOnFocusChangeListener { view, hasFocus ->
                        view.background = cardBackground(hasFocus)
                        view.scaleX = if (hasFocus) 1.025f else 1f
                        view.scaleY = if (hasFocus) 1.025f else 1f
                        view.elevation = if (hasFocus) dp(10).toFloat() else dp(2).toFloat()
                    }
                    setOnClickListener {
                        startActivity(Intent(this@MainActivity, PlayerActivity::class.java)
                            .putExtra("url", video.url + "|Referer=https://vebo9.cc/highlights/&Origin=https://vebo9.cc")
                            .putExtra("name", video.title))
                    }
                }
                val thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true }
                if (video.thumbnail.isNotBlank()) thumb.load(video.thumbnail)
                card.addView(thumb, LinearLayout.LayoutParams(dp(if (compact) 112 else 168), dp(82)))
                val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
                textCol.addView(TextView(this).apply { text = video.title; setTextColor(Color.WHITE); textSize = 14f; maxLines = 3; setTypeface(typeface, Typeface.BOLD) })
                textCol.addView(TextView(this).apply { text = "▶  Phát Highlight · Vebo HLS"; setTextColor(Glass.AMBER); textSize = 11f; setPadding(0, dp(6), 0, 0) })
                card.addView(textCol, LinearLayout.LayoutParams(0, WRAP, 1f))
                content.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(9) })
            }
        }
        tvStatus.text = "${filtered.size} video từ Vebo · Tự đồng bộ hằng ngày"
    }

    private fun renderStandings() {
        sportBarHost.visibility = View.GONE
        content.removeAllViews(); adapters.clear()
        val data = standings
        if (data == null || data.competitions.isEmpty()) {
            tvStatus.text = if (loadingStandings) "Đang tải bảng xếp hạng…" else "Chưa có dữ liệu bảng xếp hạng."
            if (!loadingStandings) loadStandings(silent = true)
            return
        }
        val tabs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(12)) }
        data.competitions.forEach { comp ->
            val tab = TextView(this).apply {
                text = comp.name; textSize = 12f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
                tag = comp.code
                setPadding(dp(14), dp(10), dp(14), dp(10)); background = if (comp.code == selectedCompetition) Glass.accentButton(this@MainActivity, 18f) else Glass.button(this@MainActivity, 18f)
                isFocusable = true; isClickable = true
                setOnClickListener {
                    selectedCompetition = comp.code
                    renderStandings()
                    // Sau khi dựng lại tab, trả focus về đúng giải vừa chọn.
                    content.post { content.findViewWithTag<View>(comp.code)?.requestFocus() }
                }
            }
            tabRow.addView(tab, LinearLayout.LayoutParams(WRAP, WRAP).also { it.rightMargin = dp(7) })
        }
        tabs.addView(tabRow); content.addView(tabs)
        val comp = data.competitions.firstOrNull { it.code == selectedCompetition } ?: data.competitions.first()
        content.addView(TextView(this).apply { text = "${comp.name}  ·  ${comp.season}"; setTextColor(Color.WHITE); textSize = 19f; setTypeface(typeface, Typeface.BOLD); setPadding(dp(4), dp(8), 0, dp(10)) })
        fun cell(
            parent: LinearLayout, label: String, width: Int, weight: Float = 0f,
            align: Int = Gravity.CENTER, color: Int = 0xFFF1F6FC.toInt(), size: Float = 12f,
            bold: Boolean = true
        ) {
            parent.addView(TextView(this@MainActivity).apply {
                text = label; setTextColor(color); textSize = size; gravity = align; maxLines = 1
                if (bold) setTypeface(typeface, Typeface.BOLD)
            }, if (weight > 0) LinearLayout.LayoutParams(0, WRAP, weight) else LinearLayout.LayoutParams(dp(width), WRAP))
        }
        // Nền gần như đục để ảnh sân vận động không xuyên qua chữ và số liệu.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Glass.glass(this@MainActivity, 10f, tint = 0xF20A1728.toInt(), stroke = 0x80FFFFFF.toInt(), sheen = 0x16FFFFFF)
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        cell(header, "#", 26, color = 0xFFBFCFE0.toInt(), size = 11f)
        cell(header, "ĐỘI BÓNG", 0, 1f, Gravity.START, color = 0xFFFFFFFF.toInt(), size = 11f)
        cell(header, "TR", 28, color = 0xFFE7EFF8.toInt(), size = 11f)
        cell(header, "T-H-B", 42, color = 0xFFE7EFF8.toInt(), size = 11f)
        cell(header, "HS", 32, color = 0xFFE7EFF8.toInt(), size = 11f)
        cell(header, "Đ", 28, color = 0xFFFFD27A.toInt(), size = 11f)
        content.addView(header)
        comp.rows.forEach { team ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(11), dp(8), dp(11))
                background = Glass.glass(
                    this@MainActivity, 10f,
                    tint = if (team.position <= 4) 0xF01A3552.toInt() else 0xF0122032.toInt(),
                    stroke = if (team.position <= 4) 0x665BADEB.toInt() else 0x55FFFFFF,
                    sheen = 0x12FFFFFF
                )
            }
            cell(row, team.position.toString(), 26, color = 0xFFB8C9DA.toInt(), size = 12f)
            row.addView(TextView(this).apply {
                text = team.team; setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
                maxLines = 2; setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            cell(row, team.played.toString(), 28, color = 0xFFF2F6FC.toInt(), size = 12f)
            cell(row, "${team.won}-${team.drawn}-${team.lost}", 42, color = 0xFFF2F6FC.toInt(), size = 12f)
            cell(row, (if (team.goalDifference > 0) "+" else "") + team.goalDifference, 32, color = 0xFF69D7F2.toInt(), size = 12f)
            row.addView(TextView(this).apply {
                text = team.points.toString(); setTextColor(0xFFFFC45E.toInt()); textSize = 14f
                gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(dp(28), WRAP))
            content.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).also { it.topMargin = dp(4) })
        }
        tvStatus.text = "Cập nhật: ${data.updatedAt.ifBlank { "theo lịch tự động" }} · ${comp.rows.size} đội"
    }

    // ---------- hiển thị ----------
    private fun savedOrder() = (prefs.getString("order", "") ?: "").split("\n").filter { it.isNotBlank() }
    private fun favs(): Set<String> = prefs.getStringSet("fav", emptySet()) ?: emptySet()
    private fun hidden(): Set<String> = prefs.getStringSet("hidden", emptySet()) ?: emptySet()

    /** Nhóm ghim lên đầu, sau đó theo thứ tự người dùng đã sắp; nhóm mới xuất hiện ở cuối. */
    private fun orderedGroups(groups: List<String>): List<String> {
        val o = savedOrder(); val f = favs()
        return groups.sortedWith(compareBy<String>(
            { if (it in f) 0 else 1 },
            { o.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        ))
    }

    private fun render(force: Boolean = false) {
        // Chỉ bỏ qua lần render định kỳ từ tick() để không làm mất focus D-pad.
        // Khi chuyển mục hoặc dữ liệu tải xong (render(true)), vẫn phải dựng đúng màn hình.
        if (!force && (activeSection == "standings" || activeSection == "highlight")) return
        if (activeSection == "standings") { renderStandings(); return }
        if (activeSection == "highlight") { renderHighlights(); return }
        val sourceItems = all
        if (sourceItems.isEmpty()) {
            if (force) content.removeAllViews()
            return
        }
        val now = System.currentTimeMillis()
        val filter = prefs.getBoolean("filter", true)
        val hid = hidden()
        val sport = currentSport()
        val liveOnly = prefs.getBoolean("live_only", false)
        val items = sourceItems.map { it to it.state(now) }
            .filter { !filter || it.second != State.ENDED }
            .filter { it.first.group !in hid }
            .filter { !liveOnly || it.second == State.LIVE }
            .filter { sport == null || it.first.sport == sport }
        val sig = activeSection + filter.toString() + liveOnly.toString() + (sport?.name ?: "") + hid.sorted().joinToString(",") + "#" +
            items.joinToString("|") { it.first.name + it.first.url + it.first.detail + it.second }
        if (!force && sig == lastSig) return
        lastSig = sig
        content.removeAllViews(); adapters.clear()
        tvStatus.text = when {
            items.isEmpty() && activeSection == "highlight" && highlightQuery.isNotBlank() -> "Không tìm thấy video phù hợp với từ khóa “$highlightQuery”."
            items.isEmpty() && liveOnly -> "Hiện chưa có trận đang trực tiếp phù hợp với bộ lọc. Bấm “Trực tiếp” lần nữa để xem tất cả."
            items.isEmpty() && sport != null -> "Chưa có trận/kênh môn ${sport.label}. Chọn “Tất cả” để xem đầy đủ."
            items.isEmpty() && hid.isNotEmpty() -> "Tất cả nhóm đang ẩn. Mở “Sắp xếp” để hiện lại."
            else -> "Đang hiển thị ${items.size}/${sourceItems.size} ${if (activeSection == "highlight") "video" else "trận/kênh"} · ${items.map { it.first.group }.distinct().size} nhóm" +
                if (hid.isNotEmpty()) " · ${hid.size} nhóm đang ẩn" else ""
        }
        if (activeSection == "highlight") {
            val search = EditText(this).apply {
                hint = "Tìm trận, đội bóng hoặc giải đấu…"
                setSingleLine(true)
                textSize = 14f
                setTextColor(Color.WHITE)
                setHintTextColor(Glass.TEXT2)
                inputType = InputType.TYPE_CLASS_TEXT
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = Glass.glass(this@MainActivity, 16f, tint = 0xD9101D2D.toInt())
                setText(highlightQuery)
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        highlightQuery = text?.toString().orEmpty()
                        lastSig = ""
                        render(true)
                        true
                    } else false
                }
            }
            highlightSearch = search
            content.addView(search, LinearLayout.LayoutParams(MATCH, dp(48)).also {
                it.topMargin = dp(8); it.bottomMargin = dp(8)
            })
        } else highlightSearch = null

        // Bộ lọc bộ môn dạng chip cuộn ngang, luôn nằm phía trên các nhóm trận đấu.
        sportBarHost.removeAllViews()
        sportBarHost.visibility = if (activeSection == "home" || activeSection == "live") View.VISIBLE else View.GONE
        if (activeSection == "home" || activeSection == "live") {
            val sportBar = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
            }
            val sportRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(6), dp(2), dp(8))
            }
            fun addSportChip(label: String, glyph: String, selected: Boolean, onClick: () -> Unit) {
                val chip = TextView(this).apply {
                    text = "$glyph  $label"
                    gravity = Gravity.CENTER
                    textSize = if (compact) 12f else 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (selected) Color.WHITE else Glass.TEXT2)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = if (selected) Glass.accentButton(this@MainActivity, 18f)
                        else Glass.button(this@MainActivity, 18f)
                    isFocusable = true
                    isClickable = true
                    setOnClickListener { onClick() }
                }
                sportRow.addView(chip, LinearLayout.LayoutParams(WRAP, dp(40)).also {
                    it.rightMargin = dp(7)
                })
            }
            addSportChip("Tất cả", "✦", currentSport() == null) {
                selectSport(null)
            }
            Sport.values().forEach { sport ->
                addSportChip(sport.label, sport.symbol, currentSport() == sport) {
                    selectSport(if (currentSport() == sport) null else sport)
                }
            }
            sportBar.addView(sportRow)
            sportBarHost.addView(sportBar, LinearLayout.LayoutParams(MATCH, WRAP).also {
                it.topMargin = dp(2)
                it.bottomMargin = dp(4)
            })
        }

        val rank = mapOf(State.LIVE to 0, State.ALWAYS to 1, State.UPCOMING to 2, State.ENDED to 3)
        val grouped = items.groupBy { it.first.group.ifBlank { "Khác" } }
        orderedGroups(grouped.keys.toList()).forEach { g ->
            val list = grouped.getValue(g)
            val head = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(18), 0, dp(10))
            }
            head.addView(View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Glass.AMBER, Glass.ORANGE)
                ).also { it.cornerRadius = dp(2).toFloat() }
            }, LinearLayout.LayoutParams(dp(5), dp(if (compact) 26 else 34)))
            val stationLogo = list.firstOrNull { !it.first.groupLogo.isNullOrBlank() }?.first?.groupLogo
            if (stationLogo != null) {
                val logoView = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                Glass.clipRound(logoView, 10f)
                logoView.load(stationLogo)
                head.addView(logoView, LinearLayout.LayoutParams(dp(40), dp(40)).also { it.leftMargin = dp(10) })
            }
            head.addView(TextView(this).apply {
                text = if (activeSection == "highlight") "$g  ·  ${list.size} video" else g; setTextColor(Color.WHITE); textSize = if (compact) 18f else 22f
                setTypeface(typeface, Typeface.BOLD); setPadding(dp(if (stationLogo == null) 10 else 8), 0, 0, 0)
            })
            content.addView(head)

            val highlightMode = activeSection == "highlight"
            // Highlight: ưu tiên trận mới nhất trước, không giới hạn số lượng; các mục còn lại
            // vẫn giữ thứ tự trạng thái và giờ thi đấu như trước.
            val sorted = if (highlightMode) {
                list.sortedByDescending { it.first.start ?: Long.MIN_VALUE }
            } else {
                list.sortedWith(
                    compareBy<Pair<Channel, State>>({ rank[it.second]!! }, { it.first.start ?: 0L })
                )
            }
            val gridMode = activeSection == "home" || activeSection == "live" || highlightMode
            val ad = ChannelAdapter(sorted, gridMode = gridMode) { openPlayer(it) }
            adapters += ad
            content.addView(RecyclerView(this).apply {
                // Trang chủ, Trực tiếp và Highlight đều hiển thị 3 thẻ mỗi hàng.
                layoutManager = if (gridMode) GridLayoutManager(this@MainActivity, 3)
                    else LinearLayoutManager(this@MainActivity, LinearLayoutManager.HORIZONTAL, false)
                adapter = ad
                itemAnimator = null
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_NEVER
                isNestedScrollingEnabled = false
            }, LinearLayout.LayoutParams(MATCH, WRAP).also { if (highlightMode) it.bottomMargin = dp(12) })
        }
    }

    // ---------- sắp xếp / ghim / ẩn-hiện nhóm ----------
    private fun askOrder() {
        if (all.isEmpty()) { tvStatus.text = "Chưa có danh sách để sắp xếp"; return }
        val fav = favs().toMutableSet()
        val hid = hidden().toMutableSet()
        var cur = orderedGroups(all.map { it.group }.distinct())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        fun rebuild() {
            box.removeAllViews()
            cur.forEachIndexed { i, g ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Glass.glass(this@MainActivity, 16f, tint = 0x40000000)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                item.addView(TextView(this).apply {
                    text = (if (g in fav) "[Ghim] " else "") + g + (if (g in hid) "  (đang ẩn)" else "")
                    setTextColor(if (g in hid) 0x80FFFFFF.toInt() else Color.WHITE)
                    textSize = 15f; setTypeface(typeface, Typeface.BOLD)
                })
                val row = LinearLayout(this).apply { setPadding(0, dp(6), 0, 0) }
                fun add(t: String, a: () -> Unit) {
                    row.addView(Glass.chip(this@MainActivity, t, 12f).apply { setOnClickListener { a() } },
                        LinearLayout.LayoutParams(WRAP, WRAP).also { it.rightMargin = dp(6) })
                }
                add(if (g in hid) "Hiện" else "Ẩn") {
                    if (g in hid) hid.remove(g) else hid.add(g)
                    rebuild()
                }
                add(if (g in fav) "Bỏ ghim" else "Ghim") {
                    if (g in fav) fav.remove(g) else fav.add(g)
                    cur = cur.sortedBy { if (it in fav) 0 else 1 }
                    rebuild()
                }
                add("Lên") {
                    if (i > 0) { cur = cur.toMutableList().also { it.add(i - 1, it.removeAt(i)) }; rebuild() }
                }
                add("Xuống") {
                    if (i < cur.size - 1) { cur = cur.toMutableList().also { it.add(i + 1, it.removeAt(i)) }; rebuild() }
                }
                item.addView(row)
                box.addView(item, LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(8) })
            }
        }
        rebuild()
        AlertDialog.Builder(this)
            .setTitle("Sắp xếp, ẩn/hiện nhóm")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Xong") { _, _ ->
                prefs.edit().putString("order", cur.joinToString("\n"))
                    .putStringSet("fav", HashSet(fav))
                    .putStringSet("hidden", HashSet(hid)).apply()
                lastSig = ""; render(true)
            }
            .setNegativeButton("Huỷ", null)
            .showGlass()
    }

    // ---------- cập nhật: chỉ hiện thông báo ở góc khi có bản mới ----------
    /** Hộp thoại kết quả cho lần kiểm tra thủ công: luôn thấy được, không phụ thuộc dòng trạng thái nhỏ. */
    private fun showCheckResult(message: String) {
        tvStatus.text = message
        AlertDialog.Builder(this)
            .setTitle("Kiểm tra cập nhật")
            .setMessage(message)
            .setPositiveButton("Đóng", null)
            .showGlass()
    }

    private fun friendlyError(e: Exception): String = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException ->
            "Không kết nối được tới GitHub. Kiểm tra lại mạng rồi thử lại."
        is java.net.SocketTimeoutException, is java.io.InterruptedIOException ->
            "GitHub phản hồi quá lâu (hết thời gian chờ). Thử lại sau."
        else -> Config.scrub(e.message)
    }

    /** manual = true: luôn báo kết quả (kể cả lỗi) bằng hộp thoại; tự động: chỉ hiện khi có bản mới. */
    private fun checkUpdate(manual: Boolean = false) {
        if (downloading) {
            if (manual) android.widget.Toast.makeText(this, "Đang tải bản cập nhật…", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        lastUpdateCheckAt = System.currentTimeMillis()
        if (manual) {
            tvStatus.text = "Đang kiểm tra bản cập nhật…"
            android.widget.Toast.makeText(this, "Đang kiểm tra bản cập nhật…", android.widget.Toast.LENGTH_SHORT).show()
        }
        lifecycleScope.launch {
            try {
                val r = Updater.latest(packageName)
                val local = Updater.localCode(this@MainActivity)
                if (r != null && r.code > local) {
                    pending = r
                    pillUpdate.text = if (compact) "Cập nhật" else "Có bản mới · Cập nhật"
                    pillUpdate.visibility = View.VISIBLE
                    if (manual) tvStatus.text = "Có bản mới: build ${r.code} (đang dùng build $local)"
                    // Hiện hộp thoại một lần cho mỗi bản mới để người dùng thấy ngay, không chỉ ở nút nhỏ góc dưới
                    if (manual || prefs.getInt("notified_build", 0) != r.code) {
                        prefs.edit().putInt("notified_build", r.code).apply()
                        confirmUpdate(r)
                    }
                } else {
                    pending = null
                    pillUpdate.visibility = View.GONE
                    if (manual) showCheckResult(
                        if (r == null) "Chưa có bản phát hành nào có file APK trên GitHub.\nKiểm tra repo đã chạy Actions xong và có Release chứa file .apk chưa."
                        else "Bạn đang dùng bản mới nhất (build $local)."
                    )
                }
            } catch (e: Exception) {
                if (manual) showCheckResult("Không kiểm tra được bản cập nhật:\n${friendlyError(e)}")
            }
        }
    }

    private fun confirmUpdate(r: Updater.Release) {
        AlertDialog.Builder(this)
            .setTitle("Có bản mới: build ${r.code}")
            .setMessage(r.notes.take(400).ifBlank { "Bản cập nhật mới đã sẵn sàng." })
            .setPositiveButton("Cập nhật ngay") { _, _ -> doUpdate(r) }
            .setNegativeButton("Để sau", null)
            .showGlass()
    }

    private fun doUpdate(r: Updater.Release) {
        downloading = true
        pillUpdate.text = "Đang tải 0%"
        lifecycleScope.launch {
            try {
                val f = Updater.download(this@MainActivity, r.apkUrl) { pillUpdate.text = "Đang tải $it%" }
                pillUpdate.text = if (Updater.install(this@MainActivity, f)) (if (compact) "Cập nhật" else "Có bản mới · Cập nhật")
                else (if (compact) "Cấp quyền" else "Bật quyền cài đặt rồi bấm lại")
            } catch (e: Exception) {
                // Trước đây lỗi bị nuốt mất, chỉ hiện "Lỗi tải": giờ báo đúng nguyên nhân + đường dự phòng.
                pillUpdate.text = if (compact) "Thử lại" else "Cập nhật lỗi · bấm để thử lại"
                val detail = friendlyError(e).ifBlank { e.javaClass.simpleName }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Cập nhật không thành công")
                    .setMessage("$detail\n\nBạn có thể thử lại, hoặc mở link APK bằng trình duyệt để tải và cài thủ công.")
                    .setPositiveButton("Thử lại") { _, _ -> if (!downloading) doUpdate(r) }
                    .setNeutralButton("Mở bằng trình duyệt") { _, _ ->
                        try { Updater.openInBrowser(this@MainActivity, r.apkUrl) } catch (_: Exception) {}
                    }
                    .setNegativeButton("Đóng", null)
                    .showGlass()
            } finally {
                downloading = false
            }
        }
    }

    private fun openPlayer(ch: Channel) {
        val options = ch.streams
        if (options.isEmpty() && ch.url.isBlank()) {
            android.widget.Toast.makeText(this, "Trận đấu chưa có luồng phát.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (options.size > 1) {
            val labels = options.map { it.label }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("${ch.name}\nChọn bình luận viên / chất lượng")
                .setItems(labels) { _, which -> playStream(ch, options[which]) }
                .setNegativeButton("Đóng", null)
                .showGlass()
        } else if (options.size == 1) {
            playStream(ch, options[0])
        } else {
            playStream(ch, StreamOption("Phát", ch.url, ch.headers))
        }
    }

    private fun playStream(ch: Channel, option: StreamOption) {
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("url", option.url).putExtra("name", ch.name)
            .putExtra("headers", HashMap(option.headers))
            .putExtra("format", option.format)
            .putStringArrayListExtra("alt_labels", ArrayList(option.fallbacks.map { it.label }))
            .putStringArrayListExtra("alt_urls", ArrayList(option.fallbacks.map { it.url }))
            .putExtra("alt_headers", ArrayList(option.fallbacks.map { HashMap(it.headers) })))
    }
}
