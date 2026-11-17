package org.aegisdroid.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PermissionInfo
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.content.ContextCompat
import org.aegisdroid.app.adblock.AegisDroidVpnService
import org.aegisdroid.app.adblock.DomainEntry
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private fun getColorCompat(id: Int): Int = androidx.core.content.ContextCompat.getColor(this, id)

    private lateinit var content: LinearLayout
    private var page = "home"
    private var filter = ""
    private var appFilter = "all"
    private var apps: List<InstalledApp> = emptyList()
    @Volatile private var appsLoaded = false
    @Volatile private var appsLoading = false
    private var appsLoadFailed = false
    @Volatile private var appsLoadGeneration = 0L
    private var appsLoadThread: Thread? = null
    private var activeFilterButtons = mutableListOf<Pair<String, TextView>>()
    private var beforeSnapshot: JSONObject? = null
    private var afterSnapshot: JSONObject? = null
    private var historyRows: List<HistoryRow> = emptyList()
    private var historySource = ""
    private var historyJson = ""
    private var ink: Int = 0
    private var accent: Int = 0
    private var mutedInk: Int = 0
    private var pageBackground: Int = 0
    private val pickHistoryCode = 7101
    private val pickBeforeCode = 7102
    private val pickAfterCode = 7103
    private val pickScanCode = 7104
    private var scanReport: JSONObject? = null
    private var scanSource = ""
    // Ad-blocking (Phase 1-3)
    private var adBlockEnabled = false
    private var adBlockVpnRunning = false
    private var adBlockBlockedCount = 0L
    private var adBlockAllowedCount = 0L
    private var adBlockRecentBlocked = mutableListOf<String>()
    private var adBlockRecentAllowed = mutableListOf<String>()

    // DNS Protection (Private DNS, no VPN)
    private val dnsProtectionHostname = "dns.adguard-dns.com"
    private var dnsProtectionTestResult = "none" // none, running, success, failure, unavailable
    private var dnsProtectionTestMessage = ""
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        val selected = newBase.getSharedPreferences("aegis_settings", MODE_PRIVATE).getString("language", "system")
        val localized = if (selected.isNullOrBlank() || selected == "system") newBase else {
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(Locale.forLanguageTag(selected))
            newBase.createConfigurationContext(config)
        }
        super.attachBaseContext(localized)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ink = this@MainActivity.getColorCompat(R.color.ink)
        accent = this@MainActivity.getColorCompat(R.color.accent)
        mutedInk = this@MainActivity.getColorCompat(R.color.mutedInk)
        pageBackground = this@MainActivity.getColorCompat(R.color.pageBackground)

        page = savedInstanceState?.getString("page") ?: "home"
        filter = savedInstanceState?.getString("filter").orEmpty()
        appFilter = savedInstanceState?.getString("appFilter") ?: "all"
        beforeSnapshot = savedInstanceState?.getString("beforeSnapshot")?.let { JSONObject(it) }
        afterSnapshot = savedInstanceState?.getString("afterSnapshot")?.let { JSONObject(it) }
        historyJson = savedInstanceState?.getString("historyJson").orEmpty()
        historySource = savedInstanceState?.getString("historySource").orEmpty()
        scanReport = savedInstanceState?.getString("scanReport")?.let { JSONObject(it) }
        scanSource = savedInstanceState?.getString("scanSource").orEmpty()
        if (historyJson.isNotBlank()) importHistory(historyJson, historySource)
        requestAppsLoad(force = true)
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        page = "home"
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString("filter", filter)
        outState.putString("appFilter", appFilter)
        outState.putString("beforeSnapshot", beforeSnapshot?.toString())
        outState.putString("afterSnapshot", afterSnapshot?.toString())
        outState.putString("historyJson", historyJson)
        outState.putString("historySource", historySource)
        outState.putString("scanReport", scanReport?.toString())
        outState.putString("scanSource", scanSource)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        appsLoadGeneration++
        appsLoadThread?.interrupt()
        appsLoadThread = null
        super.onDestroy()
    }

    @Deprecated("The system back button returns to the launcher home screen")
    override fun onBackPressed() {
        if (page != "home") {
            page = "home"
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) {
            if (!appsLoaded && !appsLoading) requestAppsLoad(force = false)
            // Avoid unnecessary full rebuild/focus loss on resume; async load completion will render if needed.
        }
    }

    @Synchronized
    private fun requestAppsLoad(force: Boolean = false) {
        if (isFinishing || isDestroyed) return
        if (appsLoading) return
        if (appsLoaded && !force) return
        val generation = ++appsLoadGeneration
        appsLoading = true
        appsLoadFailed = false
        val startNs = System.nanoTime()
        appsLoadThread = Thread {
            var result: List<InstalledApp> = emptyList()
            var failed = false
            try {
                result = installedApps()
            } catch (_: SecurityException) {
                failed = true
            } catch (_: RuntimeException) {
                failed = true
            } catch (_: InterruptedException) {
                return@Thread
            } catch (_: Throwable) {
                failed = true
            }
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            mainHandler.post {
                if (isFinishing || isDestroyed || generation != appsLoadGeneration) return@post
                apps = result
                appsLoadFailed = failed
                appsLoaded = !failed
                appsLoading = false
                android.util.Log.i("AegisDroidPerf", "installedApps_ms=" + elapsedMs + " count=" + result.size + " failed=" + failed)
                if (::content.isInitialized) render()
            }
        }.apply {
            name = "aegis-app-scan"
            isDaemon = true
            start()
        }
    }

    private fun captureFocusKey(): String? {
        val focused = currentFocus ?: return null
        val tag = focused.tag
        return if (tag is String && tag.startsWith("focus:")) tag else null
    }

    private fun restoreFocusByKey(key: String?) {
        if (key.isNullOrBlank()) return
        val root = window?.decorView ?: return
        val target = findViewWithFocusKey(root, key) ?: return
        if (!target.isShown || !target.isFocusable || !target.isEnabled) return
        target.requestFocus()
        if (target is EditText) {
            val len = target.text?.length ?: 0
            target.setSelection(len)
        }
    }

    private fun findViewWithFocusKey(view: View, key: String): View? {
        if (view.tag == key) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findViewWithFocusKey(view.getChildAt(i), key)
                if (found != null) return found
            }
        }
        return null
    }

    private fun render() {
        val focusKey = captureFocusKey()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pageBackground)
            fitsSystemWindows = true
        }
        window.statusBarColor = ink
        window.navigationBarColor = ink
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(createBottomNavigation(), LinearLayout.LayoutParams(-1, dp(66)))
        setContentView(root)
        when (page) {
            "home" -> homePage()
            "dashboard" -> dashboardPage()
            "apps" -> appsPage()
            "drawer" -> appDrawerPage()
            "privacy" -> privacyPage()
            "device" -> devicePage()
            "history" -> historyPage()
            "performance" -> performancePage()
            "adblocking" -> renderAdBlockingPage()
            "oem_protection" -> renderOemProtectionPage()
            "browser_protection" -> renderBrowserProtectionPage()
            "dns_protection" -> renderDnsProtectionPage()
        }
        restoreFocusByKey(focusKey)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun heading(text: String) = content.addView(TextView(this).apply {
        this.text = text
        textSize = 28f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(ink)
        setPadding(0, 0, 0, dp(14))
    })
    private fun card(title: String, body: String) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(16))
            background = roundedBackground(-1, this@MainActivity.getColorCompat(R.color.color_surface_card).toInt(), 16)
        }
        panel.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ink)
        })
        panel.addView(TextView(this).apply {
            text = body
            textSize = 14f
            setTextColor(mutedInk)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(6), 0, 0)
        })
        content.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun roundedBackground(color: Int, stroke: Int? = null, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            stroke?.let { setStroke(dp(1), it) }
        }

    private fun focusAwareBackground(
        normalColor: Int,
        radiusDp: Int = 14,
        normalStroke: Int? = null,
        focusedColor: Int? = null,
        focusedStrokeColor: Int = accent
    ): android.graphics.drawable.Drawable {
        val normal = roundedBackground(normalColor, normalStroke, radiusDp)
        val focused = roundedBackground(focusedColor ?: normalColor, focusedStrokeColor, radiusDp).apply {
            setStroke(dp(3), focusedStrokeColor)
        }
        val pressed = roundedBackground(focusedColor ?: normalColor, focusedStrokeColor, radiusDp).apply {
            setStroke(dp(2), focusedStrokeColor)
        }
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_UP) {
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                android.view.KeyEvent.KEYCODE_ENTER,
                android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    val focused = currentFocus
                    if (focused != null && focused.isClickable) {
                        focused.performClick()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun styleButton(button: Button, primary: Boolean = false) {
        button.isAllCaps = false
        button.textSize = 15f
        button.minHeight = dp(48)
        button.setPadding(dp(16), dp(10), dp(16), dp(10))
        button.isFocusable = true
        button.isFocusableInTouchMode = false
        val base = if (primary) ink else this@MainActivity.getColorCompat(R.color.color_card_light).toInt()
        button.background = focusAwareBackground(base, radiusDp = 14, focusedStrokeColor = accent)
        button.setTextColor(if (primary) -1 else ink)
    }

    private fun createBottomNavigation(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setBackgroundColor(ink)
            elevation = dp(8).toFloat()
        }
        val tabs = listOf(
            Triple(getString(R.string.nav_home), R.drawable.ic_nav_home, "home"),
            Triple(getString(R.string.nav_apps), R.drawable.ic_nav_apps, "apps"),
            Triple(getString(R.string.nav_privacy), R.drawable.ic_nav_privacy, "privacy"),
            Triple(getString(R.string.nav_more), R.drawable.ic_nav_more, "more")
        )
        tabs.forEach { (label, icon, destination) ->
            val selected = if (destination == "more") page in setOf("dashboard", "device", "history", "performance", "dns_protection") else page == destination
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = false
                isSelected = selected
                contentDescription = label
                setPadding(dp(3), dp(4), dp(3), dp(3))
                val normalBg = if (selected) 0xff1c4058.toInt() else android.graphics.Color.TRANSPARENT
                background = focusAwareBackground(normalBg, radiusDp = 12, focusedStrokeColor = accent)
                tag = "focus:nav:$destination"
                setOnClickListener {
                    if (destination == "more") showMoreNavigation()
                    else if (page != destination) { page = destination; render() }
                }
            }
            val iconView = ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(if (selected) accent else this@MainActivity.getColorCompat(R.color.color_on_surface_variant).toInt())
                contentDescription = null
            }
            item.addView(iconView, LinearLayout.LayoutParams(dp(21), dp(21)))
            item.addView(TextView(this).apply {
                text = label
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(if (selected) accent else this@MainActivity.getColorCompat(R.color.color_on_surface_light).toInt())
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                includeFontPadding = false
                setPadding(0, dp(3), 0, 0)
            }, LinearLayout.LayoutParams(-1, -2))
            bar.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        return bar
    }

    private fun showMoreNavigation() {
        val labels = arrayOf(
            getString(R.string.dashboard),
            getString(R.string.app_drawer),
            getString(R.string.device),
            getString(R.string.history),
            getString(R.string.performance),
            getString(R.string.dns_protection_nav)
        )
        val destinations = arrayOf(
            "dashboard",
            "drawer",
            "device",
            "history",
            "performance",
            "dns_protection"
        )
        android.app.AlertDialog.Builder(this).setTitle(R.string.nav_more).setItems(labels) { _, index ->
            page = destinations[index]
            render()
        }.show()
    }

    private fun languageButton() {
        content.addView(Button(this).apply {
            text = getString(R.string.language)
            styleButton(this)
            setOnClickListener { chooseLanguage() }
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
    }



    private fun createSearchField(focusKey: String? = null): EditText = EditText(this).apply {
        hint = getString(R.string.search)
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        textSize = 16f
        setText(filter)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        minHeight = dp(52)
        isFocusable = true
        isFocusableInTouchMode = true
        background = roundedBackground(-1, this@MainActivity.getColorCompat(R.color.color_surface_light).toInt(), 16)
        val searchIcon = getDrawable(android.R.drawable.ic_menu_search)?.mutate()
        searchIcon?.setTint(mutedInk)
        setCompoundDrawablesWithIntrinsicBounds(searchIcon, null, null, null)
        compoundDrawablePadding = dp(10)
        if (focusKey != null) tag = focusKey
        setOnEditorActionListener { view, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(view.windowToken, 0)
                true
            } else false
        }
    }

    private fun addAppFilterControls(parent: LinearLayout, onChanged: (String) -> Unit) {
        activeFilterButtons.clear()
        parent.orientation = LinearLayout.HORIZONTAL
        parent.gravity = Gravity.CENTER
        parent.setPadding(dp(4), dp(4), dp(4), dp(4))
        parent.background = roundedBackground(this@MainActivity.getColorCompat(R.color.color_filter_background).toInt(), radiusDp = 16)
        listOf(getString(R.string.filter_all) to "all", getString(R.string.filter_user) to "user",
            getString(R.string.filter_system) to "system").forEach { (label, value) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                minHeight = dp(42)
                setPadding(dp(5), dp(8), dp(5), dp(8))
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = false
                contentDescription = label
                tag = "focus:filter:$value"
                setOnClickListener {
                    appFilter = value
                    updateFilterStyles()
                    onChanged(filter)
                }
            }
            activeFilterButtons += value to chip
            parent.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        updateFilterStyles()
    }

    private fun updateFilterStyles() {
        activeFilterButtons.forEach { (value, chip) ->
            val selected = appFilter == value
            chip.isSelected = selected
            chip.setTextColor(if (selected) -1 else ink)
            chip.setTypeface(chip.typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            val normal = if (selected) ink else android.graphics.Color.TRANSPARENT
            chip.background = focusAwareBackground(normal, radiusDp = 12, focusedStrokeColor = accent)
        }
    }

    private fun chooseLanguage() {
        val labels = arrayOf(getString(R.string.language_system), getString(R.string.language_english),
            getString(R.string.language_telugu), getString(R.string.language_hindi))
        val values = arrayOf("system", "en", "te", "hi")
        android.app.AlertDialog.Builder(this).setTitle(R.string.language).setItems(labels) { _, which ->
            getSharedPreferences("aegis_settings", MODE_PRIVATE).edit().putString("language", values[which]).apply()
            recreate()
        }.show()
    }

    private fun homePage() {
        heading(getString(R.string.home))
        languageButton()
        homeHero()
        content.addView(Button(this).apply {
            text = getString(R.string.open_app_drawer)
            styleButton(this, primary = true)
            setOnClickListener { page = "drawer"; render() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(14); bottomMargin = dp(8) })
        content.addView(Button(this).apply {
            text = getString(R.string.open_dashboard)
            styleButton(this)
            setOnClickListener { page = "dashboard"; render() }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(8) })
        content.addView(Button(this).apply {
            text = getString(R.string.ad_blocking_title)
            styleButton(this)
            setOnClickListener { page = "adblocking"; render() }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(18) })
        val launchable = apps.filter { it.launchable }
        sectionHeading(getString(R.string.favorites_title), getString(R.string.quick_apps_description))
        when {
            appsLoading && !appsLoaded -> card(getString(R.string.loading_apps_title), getString(R.string.loading_apps_body))
            appsLoadFailed -> card(getString(R.string.app_discovery_error_title), getString(R.string.app_discovery_error))
            launchable.isEmpty() -> card(getString(R.string.no_launchable_apps_title), getString(R.string.no_launchable_apps_body))
            else -> addAppGrid(launchable.take(12))
        }
        safetyCard()
    }

    private fun homeHero() {
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(22))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(ink, 0xff1c4058.toInt())).apply { cornerRadius = dp(22).toFloat() }
        }
        hero.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 25f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(-1)
        })
        hero.addView(TextView(this).apply {
            text = getString(R.string.home_intro_body)
            textSize = 15f
            setTextColor(this@MainActivity.getColorCompat(R.color.color_on_surface_light).toInt())
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(7), 0, 0)
        })
        content.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
    }

    private fun sectionHeading(title: String, subtitle: String) {
        content.addView(TextView(this).apply {
            text = title
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ink)
        })
        content.addView(TextView(this).apply {
            text = subtitle
            textSize = 14f
            setTextColor(mutedInk)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(4), 0, dp(10))
        })
    }

    private fun appsPage() {
        heading(getString(R.string.apps))
        languageButton()
        content.addView(Button(this).apply {
            text = getString(R.string.open_app_drawer)
            styleButton(this)
            setOnClickListener { page = "drawer"; render() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
        val search = createSearchField("focus:search:$page")
        content.addView(search, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val filters = LinearLayout(this).apply { gravity = Gravity.CENTER }
        content.addView(filters)
        val count = TextView(this).apply { textSize = 13f; setTextColor(mutedInk); setPadding(dp(2), dp(10), dp(2), dp(6)) }
        content.addView(count)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)
        fun populate(query: String) {
            list.removeAllViews()
            if (appsLoading && !appsLoaded) {
                list.addView(TextView(this).apply { text = getString(R.string.loading_apps_title) + "\n" + getString(R.string.loading_apps_body); setPadding(dp(8), dp(20), dp(8), dp(20)); setTextColor(mutedInk) })
                count.text = ""
                return
            }
            if (appsLoadFailed) {
                list.addView(TextView(this).apply { text = getString(R.string.app_discovery_error); setPadding(dp(8), dp(20), dp(8), dp(20)) })
                return
            }
            val filtered = apps.filter { app ->
                (appFilter == "all" || (appFilter == "system") == app.system) &&
                    (app.label.contains(query, true) || app.packageName.contains(query, true))
            }
            count.text = resources.getQuantityString(
                R.plurals.visible_app_count,
                filtered.size,
                filtered.size,
            )
            if (filtered.isEmpty()) {
                list.addView(TextView(this).apply { text = getString(R.string.no_matching_apps); setPadding(dp(8), dp(20), dp(8), dp(20)) })
            } else filtered.forEach { app -> addInventoryRow(list, app) }
        }
        addAppFilterControls(filters) { populate(it) }
        populate(filter)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter = s?.toString().orEmpty(); populate(filter)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun appDrawerPage() {
        heading(getString(R.string.app_drawer)); languageButton()
        val search = createSearchField("focus:search:$page")
        content.addView(search, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val filters = LinearLayout(this).apply { gravity = Gravity.CENTER }
        content.addView(filters)
        val count = TextView(this).apply { textSize = 13f; setTextColor(mutedInk); setPadding(dp(2), dp(10), dp(2), dp(6)) }
        content.addView(count)
        val drawer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(drawer)
        fun populate(query: String) {
            drawer.removeAllViews()
            if (appsLoading && !appsLoaded) {
                drawer.addView(TextView(this).apply { text = getString(R.string.loading_apps_title) + "\n" + getString(R.string.loading_apps_body); setPadding(dp(8), dp(20), dp(8), dp(20)); setTextColor(mutedInk) })
                count.text = ""
                return
            }
            if (appsLoadFailed) {
                drawer.addView(TextView(this).apply { text = getString(R.string.app_discovery_error); setPadding(dp(8), dp(20), dp(8), dp(20)) })
                return
            }
            val filtered = apps.filter { app -> app.launchable &&
                (appFilter == "all" || (appFilter == "system") == app.system) &&
                (app.label.contains(query, true) || app.packageName.contains(query, true))
            }
            count.text = resources.getQuantityString(
                R.plurals.visible_app_count,
                filtered.size,
                filtered.size,
            )
            if (filtered.isEmpty()) drawer.addView(TextView(this).apply {
                text = getString(R.string.no_matching_apps); setPadding(dp(8), dp(20), dp(8), dp(20))
            }) else addAppGrid(filtered, drawer)
        }
        addAppFilterControls(filters) { populate(it) }
        populate(filter)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter = s?.toString().orEmpty(); populate(filter)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun addInventoryRow(parent: LinearLayout, app: InstalledApp) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        row.addView(ImageView(this).apply { setImageDrawable(app.icon); contentDescription = null }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        text.addView(TextView(this).apply {
            this.text = app.label
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ink)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        text.addView(TextView(this).apply {
            this.text = getString(R.string.app_inventory_detail, app.packageName,
                if (app.system) getString(R.string.filter_system) else getString(R.string.filter_user))
            textSize = 12f
            setTextColor(mutedInk)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        if (!app.launchable) text.addView(TextView(this).apply {
            this.text = getString(R.string.not_launchable); textSize = 12f; setTextColor(mutedInk)
        })
        row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        row.isClickable = app.launchable
        row.isFocusable = app.launchable
        row.isFocusableInTouchMode = false
        row.background = if (app.launchable) focusAwareBackground(-1, radiusDp = 16, focusedStrokeColor = accent) else roundedBackground(-1, this@MainActivity.getColorCompat(R.color.color_surface_card).toInt(), 16)
        row.contentDescription = if (app.launchable) getString(R.string.open_app_accessibility, app.label) else app.label
        row.tag = "focus:app:${app.packageName}"
        if (app.launchable) row.setOnClickListener { launchApp(app.packageName) }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
    }

    private fun addAppGrid(items: List<InstalledApp>, parent: LinearLayout = content) {
        val columns = (resources.configuration.screenWidthDp / 112).coerceIn(3, 5)
        val grid = GridLayout(this).apply { columnCount = columns; alignmentMode = GridLayout.ALIGN_BOUNDS }
        items.forEachIndexed { index, app ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = false
                background = focusAwareBackground(-1, radiusDp = 16, focusedStrokeColor = accent)
                setPadding(dp(5), dp(10), dp(5), dp(9))
                contentDescription = getString(R.string.open_app_accessibility, app.label)
                tag = "focus:app:${app.packageName}"
                setOnClickListener { launchApp(app.packageName) }
                val icon = ImageView(this@MainActivity).apply {
                    setImageDrawable(app.icon); contentDescription = null; scaleType = ImageView.ScaleType.FIT_CENTER
                }
                addView(icon, LinearLayout.LayoutParams(dp(52), dp(52)))
                addView(TextView(this@MainActivity).apply {
                    text = app.label; textSize = 12f; gravity = Gravity.CENTER; setTextColor(ink)
                    setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL))
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            }
            val row = index / columns
            val column = index % columns
            val params = GridLayout.LayoutParams(GridLayout.spec(row), GridLayout.spec(column, 1f)).apply {
                width = 0; height = dp(106); setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            grid.addView(tile, params)
        }
        parent.addView(grid, LinearLayout.LayoutParams(-1, -2))
    }

    private fun launchApp(packageName: String) {
        try {
            val intent = packageManager.getLaunchIntentForPackage(packageName)
            if (intent == null) Toast.makeText(this, R.string.app_not_launchable, Toast.LENGTH_SHORT).show()
            else startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.app_not_launchable, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.app_not_launchable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun dashboardPage() {
        heading(getString(R.string.dashboard)); languageButton()
        card(getString(R.string.at_a_glance), getString(R.string.dashboard_device_summary,
            Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT))
        val overview = when {
            appsLoading && !appsLoaded -> getString(R.string.loading_apps_body)
            appsLoadFailed -> getString(R.string.app_discovery_error)
            else -> resources.getQuantityString(R.plurals.dashboard_app_count, apps.size, apps.size)
        }
        card(getString(R.string.application_overview), overview)
        val permissionReport = loadPermissionReport()
        val privacySummary = permissionReport?.let { summarizePermissions(it) }
            ?: getString(R.string.permission_report_unavailable)
        card(getString(R.string.privacy_status), privacySummary)
        content.addView(Button(this).apply {
            text = getString(R.string.review_permissions)
            styleButton(this)
            setOnClickListener { page = "privacy"; render() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
        card(getString(R.string.desktop_toolkit), getString(R.string.dashboard_desktop))
        card(getString(R.string.home_launcher_status), getString(R.string.home_launcher_explanation))
        safetyCard()
    }

    private fun devicePage() {
        heading(getString(R.string.device)); languageButton()
        listOf(getString(R.string.manufacturer) to Build.MANUFACTURER, getString(R.string.model) to Build.MODEL,
            getString(R.string.device_name) to Build.DEVICE, getString(R.string.android_version) to Build.VERSION.RELEASE,
            getString(R.string.sdk_level) to Build.VERSION.SDK_INT.toString(), getString(R.string.build) to Build.DISPLAY)
            .forEach { (key, value) -> card(key, value) }
        card(getString(R.string.availability), getString(R.string.device_availability))
    }

    private fun privacyPage() {
        heading(getString(R.string.privacy)); languageButton()
        val details = loadPermissionReport()
        if (details != null) {
            card(getString(R.string.permission_review), summarizePermissions(details))
        }
        card(getString(R.string.permission_scope_title), getString(R.string.permission_scope_body))
        if (details == null) {
            card(getString(R.string.permission_report_unavailable_title), getString(R.string.permission_report_unavailable))
        } else if (details.isEmpty()) {
            card(getString(R.string.no_permission_data), getString(R.string.no_permission_data_body))
        }
        details.orEmpty().forEach { info ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(-1); setPadding(dp(14), dp(12), dp(14), dp(8)) }
            row.addView(TextView(this).apply { text = info.label; textSize = 17f; setTextColor(ink) })
            row.addView(TextView(this).apply { text = info.packageName; textSize = 12f; setTextColor(this@MainActivity.getColorCompat(R.color.mutedInk).toInt()); setPadding(0, dp(2), 0, dp(8)) })
            info.permissions.forEach { permission ->
                val permissionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setBackgroundColor(if (permission.granted) this@MainActivity.getColorCompat(R.color.color_success_background).toInt() else this@MainActivity.getColorCompat(R.color.color_success_background2).toInt())
                }
                val permissionLabel = TextView(this).apply {
                    text = permissionDisplayName(permission.name)
                    textSize = 13f
                    setTextColor(ink)
                }
                permissionRow.addView(permissionLabel, LinearLayout.LayoutParams(0, -2, 1f))
                permissionRow.addView(TextView(this).apply {
                    text = getString(if (permission.granted) R.string.permission_granted else R.string.permission_denied_status)
                    textSize = 12f
                    setTextColor(if (permission.granted) this@MainActivity.getColorCompat(R.color.color_primary_dark).toInt() else this@MainActivity.getColorCompat(R.color.color_danger).toInt())
                })
                row.addView(permissionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
            }
            row.addView(Button(this).apply {
                text = getString(R.string.review_in_settings)
                styleButton(this)
                setOnClickListener { openAppSettings(info.packageName) }
            })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        card(getString(R.string.special_access_title), getString(R.string.special_access_body))
        content.addView(Button(this).apply {
            text = getString(R.string.open_accessibility_settings)
            styleButton(this)
            setOnClickListener { openSettingsPage(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        })
        content.addView(Button(this).apply {
            text = getString(R.string.open_notification_access_settings)
            styleButton(this)
            setOnClickListener { openSettingsPage(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
        })
        content.addView(Button(this).apply {
            text = getString(R.string.open_usage_access_settings)
            styleButton(this)
            setOnClickListener { openSettingsPage(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        })
        card(getString(R.string.security_scan_title), getString(R.string.security_scan_scope))
        content.addView(Button(this).apply {
            text = getString(R.string.import_scan_report)
            styleButton(this)
            setOnClickListener { openJsonDocument(pickScanCode) }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(12) })
        renderSecurityScanReport()
    }

    private fun renderSecurityScanReport() {
        val report = scanReport
        if (report == null) {
            card(getString(R.string.security_scan_empty), getString(R.string.security_scan_empty_body))
            return
        }
        if (report.optString("intelligence_status", "loaded") != "loaded") {
            card(getString(R.string.security_scan_empty), getString(R.string.security_rules_unavailable))
            return
        }
        val device = report.optJSONObject("device") ?: JSONObject()
        val packages = report.optJSONArray("packages") ?: org.json.JSONArray()
        val observations = mutableListOf<Pair<String, JSONObject>>()
        for (index in 0 until packages.length()) {
            val pkg = packages.optJSONObject(index) ?: continue
            val findings = pkg.optJSONArray("privacy_indicators") ?: continue
            for (findingIndex in 0 until findings.length()) {
                val finding = findings.optJSONObject(findingIndex) ?: continue
                observations += pkg.optString("package") to finding
            }
        }
        val packageCount = resources.getQuantityString(
            R.plurals.security_scan_package_count,
            packages.length(),
            packages.length(),
        )
        val observationCount = resources.getQuantityString(
            R.plurals.security_scan_observation_count,
            observations.size,
            observations.size,
        )
        card(
            scanSource.ifBlank { getString(R.string.security_scan_title) },
            "$packageCount · $observationCount\n" + getString(
                R.string.security_scan_device,
                device.optString("manufacturer", getString(R.string.unknown_value)),
                device.optString("model", getString(R.string.unknown_value)),
                device.optString("android_version", getString(R.string.unknown_value)),
            ),
        )
        val hasSdkScanStatus = (0 until packages.length()).any { index ->
            packages.optJSONObject(index)?.has("sdk_scan_status") == true
        }
        if (!hasSdkScanStatus) {
            card(
                getString(R.string.sdk_signature_scan_title),
                getString(R.string.sdk_signature_scan_not_requested),
            )
        } else {
            val incomplete = (0 until packages.length()).count { index ->
                val status = packages.optJSONObject(index)?.optString("sdk_scan_status")
                status != null && status != "complete"
            }
            if (incomplete > 0) {
                card(
                    getString(R.string.sdk_signature_scan_title),
                    resources.getQuantityString(
                        R.plurals.sdk_signature_scan_partial,
                        incomplete,
                        incomplete,
                    ),
                )
            }
        }
        if (observations.isEmpty()) {
            card(getString(R.string.security_scan_empty), getString(R.string.security_scan_no_findings))
            return
        }
        observations.forEach { (packageName, finding) ->
            val type = when (finding.optString("category")) {
                "telemetry" -> getString(R.string.security_type_telemetry)
                "advertising_service" -> getString(R.string.security_type_advertising_service)
                "advertising_framework" -> getString(R.string.security_type_advertising_framework)
                "advertising_sdk" -> getString(R.string.security_type_advertising_sdk)
                "analytics_sdk" -> getString(R.string.security_type_analytics_sdk)
                "attribution_sdk" -> getString(R.string.security_type_attribution_sdk)
                else -> getString(R.string.security_type_other)
            }
            val confidence = when (finding.optString("confidence")) {
                "low" -> getString(R.string.confidence_low)
                "medium" -> getString(R.string.confidence_medium)
                "high" -> getString(R.string.confidence_high)
                else -> getString(R.string.unknown_value)
            }
            val evidence = getString(
                R.string.security_finding_body,
                type,
                confidence,
                localizedFindingText(finding, "explanation"),
                finding.optString("source_name"),
                finding.optString("source_url"),
            )
            card("${localizedFindingText(finding, "label")}\n$packageName", evidence)
        }
    }

    @Suppress("DEPRECATION")
    private fun localizedFindingText(finding: JSONObject, field: String): String {
        val language = if (Build.VERSION.SDK_INT >= 24) {
            resources.configuration.locales[0].language
        } else {
            resources.configuration.locale.language
        }
        val translated = finding.optJSONObject("translations")
            ?.optJSONObject(language)
            ?.optString(field)
            .orEmpty()
        return translated.ifBlank { finding.optString(field) }
    }

    private fun openAppSettings(packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        try { startActivity(intent) } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSettingsPage(action: String) {
        try { startActivity(Intent(action)) } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadPermissionReport(): List<AppPermissionInfo>? = try {
        readDangerousPermissionStates()
    } catch (_: SecurityException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun summarizePermissions(report: List<AppPermissionInfo>): String {
        val granted = report.sumOf { app -> app.permissions.count { it.granted } }
        val denied = report.sumOf { app -> app.permissions.count { !it.granted } }
        return resources.getQuantityString(
            R.plurals.permission_overview_summary,
            report.size,
            report.size,
            granted,
            denied,
        )
    }

    private fun permissionDisplayName(permission: String): String {
        val category = when {
            permission == "android.permission.CAMERA" -> R.string.sensitive_camera
            permission == "android.permission.RECORD_AUDIO" -> R.string.sensitive_microphone
            permission.contains("LOCATION") -> R.string.sensitive_location
            permission.contains("CONTACT") || permission == "android.permission.GET_ACCOUNTS" -> R.string.sensitive_contacts
            permission.contains("CALENDAR") -> R.string.sensitive_calendar
            permission.contains("CALL_LOG") || permission == "android.permission.PROCESS_OUTGOING_CALLS" -> R.string.sensitive_call_history
            permission.contains("PHONE") || permission == "android.permission.CALL_PHONE" -> R.string.sensitive_phone
            permission.contains("SMS") || permission.contains("MMS") -> R.string.sensitive_messages
            permission.contains("BODY_SENSORS") -> R.string.sensitive_body_sensors
            permission.contains("ACTIVITY_RECOGNITION") -> R.string.sensitive_activity
            permission.contains("BLUETOOTH") || permission.contains("NEARBY_WIFI") -> R.string.sensitive_nearby_devices
            permission.contains("NOTIFICATION") -> R.string.sensitive_notifications
            permission.contains("MEDIA_IMAGES") || permission.contains("MEDIA_VIDEO") || permission.contains("VISUAL_USER_SELECTED") -> R.string.sensitive_photos_videos
            permission.contains("MEDIA_AUDIO") -> R.string.sensitive_music_audio
            permission.contains("STORAGE") || permission.contains("MEDIA") -> R.string.sensitive_files_media
            else -> R.string.sensitive_other
        }
        val rawName = permission.substringAfterLast('.').lowercase().replace('_', ' ')
        return getString(R.string.permission_name_with_category, getString(category), rawName)
    }

    @Suppress("DEPRECATION")
    private fun readDangerousPermissionStates(): List<AppPermissionInfo> {
        val permissionFlag = android.content.pm.PackageManager.GET_PERMISSIONS
        val packageInfos = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getInstalledPackages(android.content.pm.PackageManager.PackageInfoFlags.of(permissionFlag.toLong()))
        } else packageManager.getInstalledPackages(permissionFlag)
        return packageInfos.mapNotNull { info ->
            val requested = info.requestedPermissions ?: return@mapNotNull null
            val dangerous = requested.filter { permission ->
                try {
                    val permissionInfo = packageManager.getPermissionInfo(permission, 0)
                    permissionInfo.protectionLevel and PermissionInfo.PROTECTION_DANGEROUS != 0
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
                catch (_: SecurityException) { false }
            }
            if (dangerous.isEmpty()) return@mapNotNull null
            val applicationInfo = info.applicationInfo ?: return@mapNotNull null
            val states = dangerous.map { permission ->
                PermissionState(permission, packageManager.checkPermission(permission, info.packageName) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            }
            AppPermissionInfo(packageManager.getApplicationLabel(applicationInfo).toString(), info.packageName, states)
        }.sortedBy { it.label.lowercase() }
    }

    private fun historyPage() {
        heading(getString(R.string.history)); languageButton()
        card(getString(R.string.history_explanation_title), getString(R.string.history_explanation_body))
        content.addView(Button(this).apply {
            text = getString(R.string.import_history)
            styleButton(this)
            setOnClickListener { openJsonDocument(pickHistoryCode) }
        })
        if (historyRows.isEmpty()) {
            card(getString(R.string.no_history_loaded), getString(R.string.no_history_loaded_body))
        } else {
            card(getString(R.string.imported_file), historySource)
            historyRows.forEach { row ->
                val details = buildString {
                    append(getString(R.string.action_label, row.action))
                    append("\n")
                    append(getString(R.string.device_serial, row.serial.ifBlank { getString(R.string.unknown_value) }))
                    append("\n")
                    append(getString(R.string.timestamp_label, row.timestamp))
                    row.snapshotPath?.let { append("\n"); append(getString(R.string.snapshot_path, it)) }
                }
                card(row.packageName, details)
            }
        }
        card(getString(R.string.desktop_handoff_title), getString(R.string.desktop_handoff_body))
    }

    private fun performancePage() {
        heading(getString(R.string.performance)); languageButton()
        card(getString(R.string.live_snapshot_title), livePerformanceSnapshot())
        card(getString(R.string.performance_scope_title), getString(R.string.performance_scope_body))
        content.addView(Button(this).apply {
            text = getString(R.string.import_before)
            styleButton(this)
            setOnClickListener { openJsonDocument(pickBeforeCode) }
        })
        content.addView(Button(this).apply {
            text = getString(R.string.import_after)
            styleButton(this)
            setOnClickListener { openJsonDocument(pickAfterCode) }
        })
        beforeSnapshot?.let { card(getString(R.string.before_measurement), describeSnapshot(it)) }
        afterSnapshot?.let { card(getString(R.string.after_measurement), describeSnapshot(it)) }
        val before = beforeSnapshot
        val after = afterSnapshot
        if (before != null && after != null) {
            card(getString(R.string.raw_comparison), compareSnapshotText(before, after))
        }
    }

    private fun livePerformanceSnapshot(): String {
        val memory = android.app.ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
        val dataStats = android.os.StatFs(android.os.Environment.getDataDirectory().absolutePath)
        val locale = if (Build.VERSION.SDK_INT >= 24) resources.configuration.locales[0] else resources.configuration.locale
        val captured = DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.DEFAULT, locale).format(Date())
        return getString(
            R.string.live_snapshot_values,
            captured,
            formatGib(memory.availMem),
            formatGib(memory.totalMem),
            formatGib(dataStats.availableBytes),
            formatGib(dataStats.totalBytes),
            Build.MANUFACTURER,
            Build.MODEL,
            Build.VERSION.SDK_INT
        )
    }

    private fun describeSnapshot(snapshot: JSONObject): String {
        val device = snapshot.optJSONObject("device") ?: JSONObject()
        val ram = snapshot.optJSONObject("ram_bytes") ?: JSONObject()
        val storage = snapshot.optJSONObject("storage_bytes") ?: JSONObject()
        val launch = snapshot.optJSONObject("app_launch")
        val timings = launch?.optJSONObject("timings_ms")
        return buildString {
            append(getString(R.string.measurement_device, device.optString("manufacturer"), device.optString("model"), device.optString("android_version"), device.optInt("sdk")))
            append("\n"); append(getString(R.string.measurement_time, snapshot.optString("captured_at", getString(R.string.unknown_value))))
            append("\n"); append(getString(R.string.conditions_label, snapshot.optString("conditions", getString(R.string.unknown_value))))
            append("\n"); append(getString(R.string.ram_available, if (ram.has("MemAvailable")) formatGib(ram.optLong("MemAvailable")) else getString(R.string.not_available)))
            append("\n"); append(getString(R.string.storage_available, if (storage.has("available_bytes")) formatGib(storage.optLong("available_bytes")) else getString(R.string.not_available)))
            if (timings != null && timings.has("totaltime")) append("\n").append(getString(R.string.app_launch_time, launch?.optString("package"), timings.optInt("totaltime")))
        }
    }

    private fun compareSnapshotText(before: JSONObject, after: JSONObject): String {
        val beforeDevice = before.optJSONObject("device") ?: JSONObject()
        val afterDevice = after.optJSONObject("device") ?: JSONObject()
        val beforeSerial = beforeDevice.optString("serial")
        if (beforeSerial.isBlank() || beforeSerial != afterDevice.optString("serial")) return getString(R.string.different_devices)
        val beforeRamData = before.optJSONObject("ram_bytes")
        val afterRamData = after.optJSONObject("ram_bytes")
        val beforeDiskData = before.optJSONObject("storage_bytes")
        val afterDiskData = after.optJSONObject("storage_bytes")
        if (beforeRamData == null || afterRamData == null || beforeDiskData == null || afterDiskData == null ||
            !beforeRamData.has("MemAvailable") || !afterRamData.has("MemAvailable") ||
            !beforeDiskData.has("available_bytes") || !afterDiskData.has("available_bytes")) {
            return getString(R.string.incomplete_measurements)
        }
        val beforeRam = beforeRamData.optLong("MemAvailable")
        val afterRam = afterRamData.optLong("MemAvailable")
        val beforeDisk = beforeDiskData.optLong("available_bytes")
        val afterDisk = afterDiskData.optLong("available_bytes")
        val launchDelta = launchDelta(before, after)
        val beforeConditions = before.optString("conditions")
        val afterConditions = after.optString("conditions")
        val deviceFields = listOf("manufacturer", "model", "android_version", "sdk")
        val deviceContextMatches = deviceFields.all { field ->
            beforeDevice.optString(field) == afterDevice.optString(field)
        }
        return buildString {
            append(getString(R.string.delta_ram, formatGib(afterRam - beforeRam))); append("\n")
            append(getString(R.string.delta_storage, formatGib(afterDisk - beforeDisk)))
            if (launchDelta != null) { append("\n"); append(getString(R.string.delta_launch, launchDelta)) }
            append("\n\n"); append(getString(R.string.raw_delta_warning))
            if (beforeConditions.isBlank() || beforeConditions != afterConditions) {
                append("\n\n"); append(getString(R.string.benchmark_conditions_differ))
            }
            if (!deviceContextMatches) {
                append("\n\n"); append(getString(R.string.benchmark_device_context_differs))
            }
        }
    }

    private fun launchDelta(before: JSONObject, after: JSONObject): Int? {
        val beforeLaunch = before.optJSONObject("app_launch") ?: return null
        val afterLaunch = after.optJSONObject("app_launch") ?: return null
        if (beforeLaunch.optString("package") != afterLaunch.optString("package")) return null
        val beforeTime = beforeLaunch.optJSONObject("timings_ms")?.optInt("totaltime", -1) ?: -1
        val afterTime = afterLaunch.optJSONObject("timings_ms")?.optInt("totaltime", -1) ?: -1
        return if (beforeTime >= 0 && afterTime >= 0) afterTime - beforeTime else null
    }

    private fun formatGib(bytes: Long): String = getString(R.string.gibibytes, bytes / 1073741824.0)

    private fun openJsonDocument(requestCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
        }
        try { startActivityForResult(intent, requestCode) } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.file_picker_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun readSelectedJson(uri: Uri): String {
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not read selected JSON file")
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (output.size() + count > 10 * 1024 * 1024) {
                    throw IllegalArgumentException(getString(R.string.import_too_large))
                }
                output.write(buffer, 0, count)
            }
            String(output.toByteArray(), Charsets.UTF_8)
        }
    }

    @Deprecated("Uses the platform document picker for API 23 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 9001) {
            if (resultCode == RESULT_OK) onVpnPermissionGranted()
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val text = readSelectedJson(uri)
            when (requestCode) {
                pickHistoryCode -> importHistory(text, displayName(uri))
                pickBeforeCode -> beforeSnapshot = parseMeasurementSnapshot(text)
                pickAfterCode -> afterSnapshot = parseMeasurementSnapshot(text)
                pickScanCode -> {
                    scanReport = parseScanReport(text)
                    scanSource = displayName(uri)
                }
                else -> return
            }
            render()
        } catch (error: Exception) {
            Toast.makeText(this, getString(R.string.import_failed, error.localizedMessage ?: error.javaClass.simpleName), Toast.LENGTH_LONG).show()
        }
    }

    private fun importHistory(text: String, source: String) {
        historyJson = text
        historySource = source
        val state = JSONObject(text)
        val rows = mutableListOf<HistoryRow>()
        val keys = state.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entries = state.optJSONArray(key) ?: continue
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                val pkg = entry.optString("package", key.substringAfter(':'))
                val details = entry.optJSONObject("details")
                val epoch = entry.optDouble("timestamp", 0.0)
                rows += HistoryRow(pkg, entry.optString("action", getString(R.string.unknown_value)),
                    entry.optString("device_serial", key.substringBefore(':').takeIf { ':' in key }.orEmpty()),
                    formatTimestamp(epoch), (epoch * 1000).toLong(),
                    details?.optString("metadata_snapshot_path")?.takeIf { !it.isNullOrBlank() })
            }
        }
        historyRows = rows.sortedByDescending { it.timestampMillis }
    }

    private fun parseMeasurementSnapshot(text: String): JSONObject {
        val snapshot = JSONObject(text)
        val device = snapshot.optJSONObject("device")
        val ram = snapshot.optJSONObject("ram_bytes")
        val storage = snapshot.optJSONObject("storage_bytes")
        if (snapshot.optInt("schema_version", 0) != 1 || device == null || ram == null || storage == null ||
            device.optString("serial").isBlank() || snapshot.optString("captured_at").isBlank() ||
            snapshot.optString("conditions").isBlank() || !ram.has("MemAvailable") ||
            ram.optLong("MemAvailable", -1) < 0 || !storage.has("available_bytes") ||
            storage.optLong("available_bytes", -1) < 0) {
            throw IllegalArgumentException(getString(R.string.invalid_measurement_file))
        }
        return snapshot
    }

    private fun parseScanReport(text: String): JSONObject {
        if (text.length > 10 * 1024 * 1024) {
            throw IllegalArgumentException(getString(R.string.invalid_scan_report))
        }
        val report = JSONObject(text)
        val device = report.optJSONObject("device")
        val packages = report.optJSONArray("packages")
        if (report.optInt("schema_version", 0) != 1 || device == null ||
            device.optString("serial").isBlank() || packages == null ||
            report.optString("intelligence_status", "loaded") !in setOf("loaded", "unavailable")) {
            throw IllegalArgumentException(getString(R.string.invalid_scan_report))
        }
        for (index in 0 until packages.length()) {
            val packageInfo = packages.optJSONObject(index)
            if (packageInfo == null || packageInfo.optString("package").isBlank()) {
                throw IllegalArgumentException(getString(R.string.invalid_scan_report))
            }
            val scanStatus = packageInfo.optString("sdk_scan_status", "")
            if (scanStatus.isNotEmpty() && scanStatus !in setOf("complete", "partial", "unavailable")) {
                throw IllegalArgumentException(getString(R.string.invalid_scan_report))
            }
            val findings = packageInfo.optJSONArray("privacy_indicators")
                ?: if (packageInfo.has("privacy_indicators")) {
                    throw IllegalArgumentException(getString(R.string.invalid_scan_report))
                } else null
            for (findingIndex in 0 until (findings?.length() ?: 0)) {
                val finding = findings?.optJSONObject(findingIndex)
                if (finding == null || listOf("category", "label", "confidence", "explanation", "source_name", "source_url")
                        .any { finding.optString(it).isBlank() }) {
                    throw IllegalArgumentException(getString(R.string.invalid_scan_report))
                }
                if (finding.optString("confidence") !in setOf("low", "medium", "high")) {
                    throw IllegalArgumentException(getString(R.string.invalid_scan_report))
                }
                val sourceUrl = finding.optString("source_url")
                if (!sourceUrl.startsWith("https://") && !sourceUrl.startsWith("http://")) {
                    throw IllegalArgumentException(getString(R.string.invalid_scan_report))
                }
            }
        }
        return report
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return uri.lastPathSegment ?: getString(R.string.unknown_value)
    }

    @Suppress("DEPRECATION")
    private fun formatTimestamp(epochSeconds: Double): String {
        if (epochSeconds <= 0) return getString(R.string.unknown_value)
        val locale = if (Build.VERSION.SDK_INT >= 24) resources.configuration.locales[0] else resources.configuration.locale
        return DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.DEFAULT, locale)
            .format(Date((epochSeconds * 1000).toLong()))
    }

    private fun safetyCard() = card(getString(R.string.safety_title), getString(R.string.safety))

    @Suppress("DEPRECATION")
    private fun installedApps(): List<InstalledApp> {
        val manager = packageManager
        val applications = if (Build.VERSION.SDK_INT >= 33) manager.getInstalledApplications(
            android.content.pm.PackageManager.ApplicationInfoFlags.of(0)) else manager.getInstalledApplications(0)
        return applications.mapNotNull { app ->
            // A package can disappear while the list is being read (for example, during
            // an update). Keep the inventory usable if its icon or label races that change.
            try {
            val system = app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val launchIntent = manager.getLaunchIntentForPackage(app.packageName)
            InstalledApp(manager.getApplicationLabel(app).toString(), app.packageName, system,
                manager.getApplicationIcon(app), launchIntent != null)
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }


    /* ============================================================
       Ad Blocking Screen (Phase 1-3)
       ============================================================ */

    private fun renderAdBlockingPage() {
        heading(getString(R.string.ad_blocking_title))
        languageButton()

        adBlockEnabled = AegisDroidVpnService.isProtectionEnabled()
        adBlockVpnRunning = AegisDroidVpnService.isVpnRunning()
        adBlockBlockedCount = AegisDroidVpnService.getBlockCount()
        adBlockAllowedCount = AegisDroidVpnService.getAllowCount()
        adBlockRecentBlocked = AegisDroidVpnService.getRecentBlocked().toMutableList()
        adBlockRecentAllowed = AegisDroidVpnService.getRecentAllowed().toMutableList()

        val toggleBtn = Button(this).apply {
            text = if (adBlockEnabled) getString(R.string.ad_blocking_protection_on) else getString(R.string.ad_blocking_protection_off)
            styleButton(this, primary = adBlockEnabled)
            setOnClickListener {
                if (adBlockEnabled) stopAdBlocking() else requestVpnPermission()
            }
        }
        content.addView(toggleBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })

        val vpnPermissionNeeded = VpnService.prepare(this) != null
        val vpnStatus = when {
            adBlockEnabled && adBlockVpnRunning -> getString(R.string.ad_blocking_vpn_connected) + "\n" + getString(R.string.ad_blocking_protection_on)
            adBlockEnabled && !adBlockVpnRunning -> getString(R.string.ad_blocking_vpn_disconnected)
            vpnPermissionNeeded -> getString(R.string.ad_blocking_vpn_permission) + ": " + getString(R.string.ad_blocking_protection_off)
            else -> getString(R.string.ad_blocking_protection_off)
        }
        card(getString(R.string.ad_blocking_vpn_permission), vpnStatus)

        val dohEnabled = AegisDroidVpnService.isBlockDohEnabled()
        val dohBtn = Button(this).apply {
            text = if (dohEnabled) getString(R.string.ad_blocking_doh_blocking_on) else getString(R.string.ad_blocking_doh_blocking_off)
            styleButton(this, primary = dohEnabled)
            setOnClickListener {
                val intent = Intent(this@MainActivity, org.aegisdroid.app.adblock.AegisDroidVpnService::class.java)
                intent.action = "org.aegisdroid.app.adblock.TOGGLE_DOH"
                startService(intent)
                render()
            }
        }
        content.addView(dohBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        card(getString(R.string.ad_blocking_doh_title), getString(R.string.ad_blocking_doh_description))
        card(getString(R.string.ad_blocking_bypass_limitations_title), getString(R.string.ad_blocking_bypass_limitations))

        // Protection profile (Phase G)
        val currentProfile = AegisDroidVpnService.getFilterProfile()
        content.addView(TextView(this).apply { text = "Protection profile: ${currentProfile.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString() }}"; textSize = 14f; setTextColor(mutedInk); setPadding(0, 0, 0, dp(8)) })
        val profileRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("balanced" to "Balanced", "aggressive" to "Aggressive", "privacy" to "Privacy").forEach { (key, label) ->
            val btn = Button(this).apply {
                text = label
                styleButton(this, primary = currentProfile == key)
                setOnClickListener {
                    AegisDroidVpnService.setFilterProfile(key)
                    Toast.makeText(this@MainActivity, "Profile: $label", Toast.LENGTH_SHORT).show()
                    render()
                }
            }
            profileRow.addView(btn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        content.addView(profileRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        card(getString(R.string.ad_blocking_profile_guide_title), getString(R.string.ad_blocking_profile_guide))

        if (!adBlockEnabled) {
            content.addView(Button(this).apply {
                text = getString(R.string.ad_blocking_grant_vpn)
                styleButton(this)
                setOnClickListener { requestVpnPermission() }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
        }

        val statsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val blockedCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBackground(this@MainActivity.getColorCompat(R.color.color_error_background).toInt(), radiusDp = 12)
        }
        blockedCard.addView(TextView(this).apply { text = getString(R.string.ad_blocking_total_blocked); textSize = 12f; setTextColor(this@MainActivity.getColorCompat(R.color.color_error).toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        blockedCard.addView(TextView(this).apply { text = adBlockBlockedCount.toString(); textSize = 24f; setTextColor(this@MainActivity.getColorCompat(R.color.color_error).toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        statsRow.addView(blockedCard, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        val allowedCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBackground(this@MainActivity.getColorCompat(R.color.color_allowed_background).toInt(), radiusDp = 12)
        }
        allowedCard.addView(TextView(this).apply { text = getString(R.string.ad_blocking_total_allowed); textSize = 12f; setTextColor(this@MainActivity.getColorCompat(R.color.color_allowed_text).toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        allowedCard.addView(TextView(this).apply { text = adBlockAllowedCount.toString(); textSize = 24f; setTextColor(this@MainActivity.getColorCompat(R.color.color_allowed_text).toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        statsRow.addView(allowedCard, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        content.addView(statsRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        content.addView(TextView(this).apply { text = getString(R.string.ad_blocking_recently_blocked); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(ink); setPadding(0, dp(8), 0, dp(4)) })
        if (adBlockRecentBlocked.isEmpty()) {
            card(getString(R.string.ad_blocking_no_blocks), "")
        } else {
            adBlockRecentBlocked.takeLast(10).asReversed().forEach { label ->
                val domainOnly = label.substringBefore(" [").trim()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    background = roundedBackground(-1, this@MainActivity.getColorCompat(R.color.color_surface_card).toInt(), 16)
                    isClickable = true
                    setOnClickListener {
                        if (domainOnly.isNotEmpty()) {
                            android.app.AlertDialog.Builder(this@MainActivity)
                                .setTitle(domainOnly)
                                .setMessage("Blocked: $label\n\nAdd this domain to allowlist (exception) if an app/game needs it?")
                                .setPositiveButton("Allow domain") { _, _ ->
                                    AegisDroidVpnService.addToAllowlist(domainOnly)
                                    Toast.makeText(this@MainActivity, "Added to allowlist", Toast.LENGTH_SHORT).show()
                                    render()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    }
                }
                row.addView(TextView(this).apply { text = label; textSize = 14f; setTextColor(ink); setTypeface(typeface, android.graphics.Typeface.BOLD) })
                row.addView(TextView(this).apply { text = "Tap to allow (exception)"; textSize = 12f; setTextColor(mutedInk); setPadding(0, dp(4), 0, 0) })
                content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }

        content.addView(TextView(this).apply { text = getString(R.string.ad_blocking_recently_allowed); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(ink); setPadding(0, dp(8), 0, dp(4)) })
        if (adBlockRecentAllowed.isEmpty()) card(getString(R.string.ad_blocking_no_allows), "")
        else adBlockRecentAllowed.takeLast(10).asReversed().forEach { domain -> card(domain, getString(R.string.ad_blocking_allowed)) }

        content.addView(Button(this).apply { text = getString(R.string.ad_blocking_blocklist); styleButton(this); setOnClickListener { showBlocklistDialog() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        content.addView(Button(this).apply { text = getString(R.string.ad_blocking_allowlist); styleButton(this); setOnClickListener { showAllowlistDialog() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        content.addView(Button(this).apply { text = getString(R.string.ad_blocking_clear_logs); styleButton(this); setOnClickListener { clearAdBlockLogs() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })

        content.addView(TextView(this).apply { text = getString(R.string.ad_blocking_diagnostics_title); textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(ink); setPadding(0, dp(8), 0, dp(8)) })
        val statusSummary = AegisDroidVpnService.getBlocklistStatusSummary().ifBlank { getString(R.string.ad_blocking_status_unavailable) }
        val diag = AegisDroidVpnService.getDiagnosticsSnapshot().ifBlank { getString(R.string.ad_blocking_diagnostics_unavailable) }
        val source = AegisDroidVpnService.getConfiguredUpdateSource().ifBlank { "(none)" }
        val updateEnabled = AegisDroidVpnService.isUpdateEnabled()
        card(getString(R.string.ad_blocking_trusted_source_title),
            "Configured source: $source\nUpdates enabled: $updateEnabled\nLast update: ${AegisDroidVpnService.getLastUpdateStatus()}" +
                (AegisDroidVpnService.getLastUpdateError().takeIf { it.isNotBlank() }?.let { "\nError: $it" } ?: "") +
                "\n\n$statusSummary")
        card(getString(R.string.ad_blocking_dns_diagnostics_title), getString(R.string.ad_blocking_dns_diagnostics_note) + "\n\n" + diag)
        val hist = AegisDroidVpnService.getUpdateHistory()
        card(getString(R.string.ad_blocking_update_history_title), if (hist.isEmpty()) getString(R.string.ad_blocking_no_update_history) else hist.takeLast(8).joinToString("\n"))

        content.addView(Button(this).apply { text = getString(R.string.ad_blocking_manage_trusted_source); styleButton(this); setOnClickListener { showTrustedSourceDialog() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        content.addView(Button(this).apply { text = getString(R.string.ad_blocking_refresh_blocklist); styleButton(this); setOnClickListener { AegisDroidVpnService.triggerBlocklistRefresh(true); Toast.makeText(this@MainActivity, "Refresh requested (if trusted source enabled)", Toast.LENGTH_SHORT).show(); render() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        content.addView(Button(this).apply { text = getString(R.string.ad_blocking_rollback_blocklist); styleButton(this); setOnClickListener { val ok = AegisDroidVpnService.rollbackBlocklist(); Toast.makeText(this@MainActivity, if (ok) "Rollback applied" else "Rollback failed", Toast.LENGTH_SHORT).show(); render() } }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })

        card(getString(R.string.ad_blocking_limitations_title), getString(R.string.ad_blocking_limitations))
        card(getString(R.string.ad_blocking_list_updated), getString(R.string.ad_blocking_never_block_essential))

        content.addView(Button(this).apply {
            text = getString(R.string.ad_blocking_oem_protection)
            styleButton(this)
            setOnClickListener { page = "oem_protection"; render() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4); bottomMargin = dp(8) })

        content.addView(Button(this).apply {
            text = "Browser Ad Protection"
            styleButton(this)
            setOnClickListener { page = "browser_protection"; render() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })

        // Phase F: Promotional notification filtering (opt-in)
        val notifFilterEnabled = getSharedPreferences("aegis_settings", MODE_PRIVATE).getBoolean("notif_filter_enabled", false)
        org.aegisdroid.app.adblock.PromotionalNotificationListener.enabled = notifFilterEnabled
        val notifBtn = Button(this).apply {
            text = if (notifFilterEnabled) "Notification Filter: ON (opt-in)" else "Notification Filter: OFF (opt-in)"
            styleButton(this, primary = notifFilterEnabled)
            setOnClickListener {
                val newVal = !getSharedPreferences("aegis_settings", MODE_PRIVATE).getBoolean("notif_filter_enabled", false)
                getSharedPreferences("aegis_settings", MODE_PRIVATE).edit().putBoolean("notif_filter_enabled", newVal).apply()
                org.aegisdroid.app.adblock.PromotionalNotificationListener.enabled = newVal
                if (newVal) {
                    Toast.makeText(this@MainActivity, "Enable Notification Access for AegisDroid in system settings", Toast.LENGTH_LONG).show()
                    try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } catch (_: Exception) {}
                }
                render()
            }
        }
        content.addView(notifBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(4) })
        card("Promotional notification filtering (Phase F)",
            "Opt-in, conservative filter for obvious promotional notifications. Requires Notification Access permission (system setting). " +
            "Never removes calls, messages, banking/OTP, security alerts, or ongoing system notifications. " +
            "Limitations: keyword-based classification may miss or misclassify notifications; disabled by default for safety.")
    }

    private fun renderBrowserProtectionPage() {
        heading("Browser Ad Protection")
        languageButton()

        card("Why DNS alone is not enough in browsers",
            "AegisDroid's DNS VPN blocks many ad/tracker domains system-wide, but browsers can still show cosmetic ads, pop-ups, cookie banners, and first-party ads. For full browser protection, use a browser that supports content-blocking extensions.")

        card("Supported browsers (recommended)",
            "• Firefox for Android — supports uBlock Origin (full extension) for network + cosmetic filtering, pop-up blocking, and element hiding.\n" +
            "• Kiwi Browser / other Chromium forks with extension support — may support uBlock Origin or similar extensions (availability varies).\n\n" +
            "Unsupported for extensions: Google Chrome, Microsoft Edge, Samsung Internet (limited content blocker API only). AegisDroid cannot add extension-based cosmetic filtering to unsupported browsers.")

        card("Setup steps (Firefox + uBlock Origin)",
            "1) Install Firefox for Android from Play Store or F-Droid.\n" +
            "2) In Firefox: Menu → Add-ons → find and install 'uBlock Origin'.\n" +
            "3) Open uBlock Origin settings and keep recommended filter lists enabled (EasyList, EasyPrivacy, uBlock filters). Add regional/annoyance lists if desired.\n" +
            "4) Keep AegisDroid VPN protection ON for system-wide DNS blocking in apps and browsers.")

        card("Limitations",
            "• Cosmetic filtering and pop-up blocking are browser-specific and only work in supported browsers with extensions.\n" +
            "• AegisDroid does not bundle or redistribute uBlock Origin or third-party filter lists; install/update them through the browser.\n" +
            "• No guarantee of blocking all ads, especially first-party ads, anti-adblock pages, or ads served from app content domains.")

        content.addView(Button(this).apply {
            text = "Open Firefox in Play Store"
            styleButton(this)
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=org.mozilla.firefox"))) }
                catch (_: Exception) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=org.mozilla.firefox"))) } catch (_: Exception) { Toast.makeText(this@MainActivity, "Could not open store", Toast.LENGTH_SHORT).show() } }
            }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
    }

    private fun renderOemProtectionPage() {
        heading("OEM & Home-screen Ad Protection")
        languageButton()

        card("AegisDroid launcher", "AegisDroid's own home screen/launcher UI is ad-free. You can set AegisDroid as your default Home app in Android Settings to avoid OEM launcher ads and recommendations.")

        card("DNS protection (automatic, best-effort)", "When VPN protection is ON, AegisDroid blocks known OEM advertising and recommendation domains (e.g. MIUI/Xiaomi, Samsung, OPPO/HeyTap, Vivo) where they use separate ad endpoints. DNS filtering cannot remove ads served from essential/system domains or embedded directly in system apps.")

        card("Xiaomi / Redmi / MIUI / HyperOS (manual steps)",
            "1) Settings > Passwords & security > Authorization & revocation: disable 'msa' (MIUI System Ads) if available.\n" +
            "2) Settings > Passwords & security > Privacy: disable 'Personalized ad recommendations' / 'User Experience Program' as desired.\n" +
            "3) Settings > Home screen: disable 'Show suggestions' / 'App vault recommendations' if present.\n" +
            "4) In Security, Cleaner, Themes, Music, Browser, Downloads apps: open their Settings and disable recommendations/ads/promotions where available.\n" +
            "5) Use AegisDroid's ADB desktop toolkit (companion, not in APK) for reversible allowlist-gated package disabling only after review. Do not disable essential system packages.")

        card("Samsung One UI (manual steps)",
            "1) Settings > Privacy > Customization Service / Ads: disable personalized ads and customization where available.\n" +
            "2) Home screen settings: disable suggestions/recommendations if present.\n" +
            "3) Galaxy Store / Samsung apps: disable marketing notifications and recommendations in app settings.\n" +
            "4) ADB toolkit (companion) can assist with reversible, reviewed disabling of known ad packages; never disable system/security/update services.")

        card("OPPO / Realme / OnePlus (ColorOS/Realme UI/OxygenOS)",
            "1) Settings > Additional settings (or Privacy) > disable 'Personalized recommendations/ads' if available.\n" +
            "2) App Market / Theme Store / Browser: disable recommendations and notifications in app settings.\n" +
            "3) DNS protection may block known HeyTap ad endpoints; some OEM recommendations are embedded and cannot be removed by DNS.")

        card("Vivo (Funtouch OS/OriginOS) & others",
            "1) Settings > Privacy / Security: disable personalized ads/recommendations if available.\n" +
            "2) V-Appstore / Browser / iManager: disable promotions in app settings.\n" +
            "3) For other manufacturers, look for 'Ads', 'Recommendations', 'Personalized services', and disable in system/app settings.")

        card("Important limitations",
            "• APK cannot silently disable system apps. No root required; no pm disable from the app.\n" +
            "• OEM ads embedded in system apps/launchers may not be removable without ADB/root (risky) — AegisDroid will not do this automatically.\n" +
            "• DNS blocking is best-effort; essential connectivity and system functions take priority.\n" +
            "• Some changes may reappear after OEM updates; review settings after updates.")
    }

    private fun showTrustedSourceDialog() {
        val current = AegisDroidVpnService.getConfiguredUpdateSource()
        val enabled = AegisDroidVpnService.isUpdateEnabled()
        val builder = android.app.AlertDialog.Builder(this)
        builder.setTitle("Trusted blocklist source")
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val info = TextView(this).apply {
            text = "Only trusted HTTPS sources are allowed. No redirects. Downloaded configs are validated before use; failures keep/rollback to last known-good config. Do not add unverified third-party lists without verified licensing/permission."
            textSize = 13f; setTextColor(mutedInk); setLineSpacing(dp(2).toFloat(), 1f)
        }
        container.addView(info)
        val input = EditText(this).apply { hint = "https://trusted.example/ad_domains.json"; setText(current); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        container.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val enableCheck = CheckBox(this).apply { text = "Enable automatic/triggered updates from this source"; isChecked = enabled || current.startsWith("https://") }
        container.addView(enableCheck, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        builder.setView(container)
        builder.setPositiveButton("Save") { _, _ ->
            val url = input.text.toString().trim()
            val en = enableCheck.isChecked
            if (url.isNotEmpty() && !url.startsWith("https://")) {
                Toast.makeText(this, "Only https:// URLs are allowed", Toast.LENGTH_LONG).show()
                return@setPositiveButton
            }
            AegisDroidVpnService.setTrustedUpdateSource(if (url.isBlank()) null else url, en)
            Toast.makeText(this, "Trusted source updated", Toast.LENGTH_SHORT).show()
            render()
        }
        builder.setNeutralButton("Clear/Disable") { _, _ ->
            AegisDroidVpnService.setTrustedUpdateSource(null, false)
            Toast.makeText(this, "Trusted source cleared", Toast.LENGTH_SHORT).show()
            render()
        }
        builder.setNegativeButton("Cancel", null)
        builder.show()
    }

    private fun requestVpnPermission() {
        val intent = VpnService.prepare(this)
        if (intent != null) startActivityForResult(intent, 9001) else onVpnPermissionGranted()
    }

    private fun onVpnPermissionGranted() {
        val intent = Intent(this, org.aegisdroid.app.adblock.AegisDroidVpnService::class.java)
        intent.action = "org.aegisdroid.app.adblock.START"
        startService(intent)
        adBlockEnabled = true
        adBlockVpnRunning = true
        render()
    }

    private fun stopAdBlocking() {
        val intent = Intent(this, org.aegisdroid.app.adblock.AegisDroidVpnService::class.java)
        intent.action = "org.aegisdroid.app.adblock.STOP"
        startService(intent)
        adBlockEnabled = false
        adBlockVpnRunning = false
        render()
    }

    private fun clearAdBlockLogs() {
        AegisDroidVpnService.clearLogs()
        adBlockRecentBlocked.clear()
        adBlockRecentAllowed.clear()
        adBlockBlockedCount = 0
        adBlockAllowedCount = 0
        render()
        Toast.makeText(this, "Logs cleared", Toast.LENGTH_SHORT).show()
    }

    private fun showBlocklistDialog() {
        val builder = android.app.AlertDialog.Builder(this)
        builder.setTitle(getString(R.string.ad_blocking_blocklist))
        val entries = AegisDroidVpnService.getBlocklist()
        if (entries.isEmpty()) {
            builder.setMessage("No blocked domains.")
            builder.setPositiveButton("OK") { _, _ -> }
        } else {
            val items = entries.map { it.domain }.toTypedArray()
            builder.setItems(items) { _, which ->
                val domain = items[which]
                AegisDroidVpnService.removeFromBlocklist(domain)
                Toast.makeText(this, getString(R.string.ad_blocking_removed), Toast.LENGTH_SHORT).show()
                showBlocklistDialog()
            }
        }
        builder.setNegativeButton("Cancel") { _, _ -> }
        builder.setNeutralButton("Add Domain") { _, _ -> showAddDomainDialog(true) }
        builder.show()
    }

    private fun showAllowlistDialog() {
        val builder = android.app.AlertDialog.Builder(this)
        builder.setTitle(getString(R.string.ad_blocking_allowlist))
        val entries = AegisDroidVpnService.getAllowlist()
        if (entries.isEmpty()) {
            builder.setMessage("No allowed domains.")
            builder.setPositiveButton("OK") { _, _ -> }
        } else {
            val items = entries.map { it.domain }.toTypedArray()
            builder.setItems(items) { _, which ->
                val domain = items[which]
                AegisDroidVpnService.removeFromAllowlist(domain)
                Toast.makeText(this, getString(R.string.ad_blocking_removed), Toast.LENGTH_SHORT).show()
                showAllowlistDialog()
            }
        }
        builder.setNegativeButton("Cancel") { _, _ -> }
        builder.setNeutralButton("Add Domain") { _, _ -> showAddDomainDialog(false) }
        builder.show()
    }

    // ============================================================
    // DNS Protection (Private DNS, no VPN) - AdGuard DNS
    // ============================================================

    private fun getDnsProtectionPrefs() = getSharedPreferences("aegis_settings", MODE_PRIVATE)

    private fun getDnsProtectionStatus(): String =
        getDnsProtectionPrefs().getString("dns_protection_status", "setup_required") ?: "setup_required"

    private fun setDnsProtectionStatus(status: String) {
        getDnsProtectionPrefs().edit().putString("dns_protection_status", status).apply()
    }

    private fun dnsProtectionStatusLabel(status: String): String = when (status) {
        "instructions_shown" -> getString(R.string.dns_protection_status_instructions_shown)
        "user_confirmed_enabled" -> getString(R.string.dns_protection_status_user_confirmed)
        else -> getString(R.string.dns_protection_status_setup_required)
    }

    private fun renderDnsProtectionPage() {
        heading(getString(R.string.dns_protection_title))
        languageButton()

        val status = getDnsProtectionStatus()

        // Status card - always visible
        card(getString(R.string.dns_protection_status_label), dnsProtectionStatusLabel(status))

        // Provider info
        val providerBody = "${getString(R.string.dns_protection_provider_label)}: ${getString(R.string.dns_protection_provider_name)}\n" +
            "${getString(R.string.dns_protection_hostname_label)}: $dnsProtectionHostname\n\n" +
            getString(R.string.dns_protection_description)
        card(getString(R.string.dns_protection_provider_name), providerBody)

        // No VPN + limitations + manual confirmation notice
        card(getString(R.string.dns_protection_no_vpn),
            getString(R.string.dns_protection_manual_notice) + "\n\n" + getString(R.string.dns_protection_limitations))

        when (status) {
            "user_confirmed_enabled" -> renderDnsProtectionEnabled()
            "instructions_shown" -> renderDnsProtectionSetupPending()
            else -> renderDnsProtectionSetupRequired()
        }

        // Test result (if any)
        val testResultText = when (dnsProtectionTestResult) {
            "running" -> getString(R.string.dns_protection_test_running)
            "success" -> dnsProtectionTestMessage.ifBlank { getString(R.string.dns_protection_test_success) }
            "failure" -> dnsProtectionTestMessage.ifBlank { getString(R.string.dns_protection_test_failure) }
            "unavailable" -> getString(R.string.dns_protection_test_unavailable)
            else -> null
        }
        if (testResultText != null) {
            card(getString(R.string.dns_protection_test), testResultText)
        }
    }

    private fun renderDnsProtectionSetupRequired() {
        // First-time: simple Enable Ad Blocking flow
        card(getString(R.string.dns_protection_enable), getString(R.string.dns_protection_first_use_guide))
        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_enable)
            styleButton(this, primary = true)
            setOnClickListener { enableDnsProtection() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
    }

    private fun renderDnsProtectionSetupPending() {
        // Guided setup in progress: hostname shown for one-time copy, confirm when done
        val hostnameCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBackground(-1, this@MainActivity.getColorCompat(R.color.color_surface_card).toInt(), 16)
        }
        hostnameCard.addView(TextView(this).apply {
            text = getString(R.string.dns_protection_hostname_label)
            textSize = 12f
            setTextColor(mutedInk)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        hostnameCard.addView(TextView(this).apply {
            text = dnsProtectionHostname
            textSize = 18f
            setTextColor(ink)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(8))
        })
        content.addView(hostnameCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        card(getString(R.string.dns_protection_setup_instructions_title), getString(R.string.dns_protection_setup_instructions))

        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_copy_hostname)
            styleButton(this)
            setOnClickListener { copyDnsHostname() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })

        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_open_settings)
            styleButton(this)
            setOnClickListener { openPrivateDnsSettings() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })

        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_confirm)
            styleButton(this, primary = true)
            setOnClickListener { confirmDnsProtectionSetup() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })

        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_test)
            styleButton(this)
            setOnClickListener { testDnsConnection() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
    }

    private fun renderDnsProtectionEnabled() {
        // After setup: show status and Test Connection; hostname not needed again
        card(getString(R.string.dns_protection_enabled_info_title), getString(R.string.dns_protection_enabled_info))

        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_test)
            styleButton(this, primary = true)
            setOnClickListener { testDnsConnection() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })

        content.addView(Button(this).apply {
            text = getString(R.string.dns_protection_disable)
            styleButton(this)
            setOnClickListener { disableDnsProtection() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(12) })
    }

    private fun enableDnsProtection() {
        // First use: guide user to configure dns.adguard-dns.com once - does NOT start VPN or auto-configure
        setDnsProtectionStatus("instructions_shown")
        Toast.makeText(this, getString(R.string.dns_protection_setup_instructions), Toast.LENGTH_LONG).show()
        openPrivateDnsSettings()
        render()
    }

    private fun confirmDnsProtectionSetup() {
        // User attestation only - app cannot verify system Private DNS
        setDnsProtectionStatus("user_confirmed_enabled")
        Toast.makeText(this, getString(R.string.dns_protection_status_user_confirmed), Toast.LENGTH_SHORT).show()
        render()
    }

    // Keep setupDnsProtection as alias for backward compatibility with any references
    private fun setupDnsProtection() {
        val current = getDnsProtectionStatus()
        if (current == "instructions_shown") {
            confirmDnsProtectionSetup()
        } else {
            enableDnsProtection()
        }
    }

    private fun copyDnsHostname() {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("DNS Hostname", dnsProtectionHostname))
            Toast.makeText(this, getString(R.string.dns_protection_hostname_copied), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.settings_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPrivateDnsSettings() {
        // Try specific Private DNS settings intents with fallbacks (API/device dependent)
        val intents = mutableListOf<Intent>()
        // Android 9+ may support this action string on some devices
        intents.add(Intent("android.settings.PRIVATE_DNS_SETTINGS"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Some devices route wireless settings to network; try network settings
            intents.add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
        intents.add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        intents.add(Intent(Settings.ACTION_SETTINGS))
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            } catch (_: Exception) { }
        }
        Toast.makeText(this, getString(R.string.dns_protection_open_settings_failed), Toast.LENGTH_LONG).show()
    }

    private fun testDnsConnection() {
        dnsProtectionTestResult = "running"
        dnsProtectionTestMessage = ""
        render()
        Thread({
            var result = "failure"
            var message = ""
            try {
                // Check general network connectivity hint
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val hasNetwork = if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val network = cm.activeNetwork
                    val caps = if (network != null) cm.getNetworkCapabilities(network) else null
                    caps != null && (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                } else {
                    @Suppress("DEPRECATION")
                    cm?.activeNetworkInfo?.isConnected == true
                }

                // DNS resolution check (general connectivity, cannot verify system Private DNS provider)
                try {
                    val addresses = InetAddress.getAllByName("google.com")
                    if (addresses.isNotEmpty()) {
                        result = "success"
                        message = getString(R.string.dns_protection_test_success)
                    } else {
                        result = "failure"
                        message = getString(R.string.dns_protection_test_failure)
                    }
                } catch (_: Exception) {
                    result = if (hasNetwork) "failure" else "failure"
                    message = getString(R.string.dns_protection_test_failure)
                }
            } catch (_: Exception) {
                result = "unavailable"
                message = getString(R.string.dns_protection_test_unavailable)
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                dnsProtectionTestResult = result
                dnsProtectionTestMessage = message
                // Do NOT set status to verified/active - cannot confirm system Private DNS
                render()
            }
        }, "aegis-dns-test").apply { isDaemon = true; start() }
    }

    private fun disableDnsProtection() {
        // Guide user to disable in system settings; clear in-app confirmation
        // Does NOT start or stop any VPN service
        setDnsProtectionStatus("setup_required")
        Toast.makeText(this, getString(R.string.dns_protection_disable_instructions), Toast.LENGTH_LONG).show()
        openPrivateDnsSettings()
        render()
    }

    private fun showAddDomainDialog(isBlocklist: Boolean) {
        val builder = android.app.AlertDialog.Builder(this)
        builder.setTitle(if (isBlocklist) getString(R.string.ad_blocking_add_to_blocklist) else getString(R.string.ad_blocking_add_to_allowlist))
        val input = EditText(this)
        input.hint = getString(R.string.ad_blocking_domain_hint)
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        builder.setView(input)
        builder.setPositiveButton(getString(R.string.ad_blocking_add)) { _, _ ->
            val domain = input.text.toString().trim()
            if (domain.isNotEmpty()) {
                if (isBlocklist) AegisDroidVpnService.addToBlocklist(domain) else AegisDroidVpnService.addToAllowlist(domain)
                Toast.makeText(this, getString(R.string.ad_blocking_added), Toast.LENGTH_SHORT).show()
                if (isBlocklist) showBlocklistDialog() else showAllowlistDialog()
            }
        }
        builder.setNegativeButton(getString(R.string.ad_blocking_cancel)) { _, _ -> }
        builder.show()
    }


    private data class InstalledApp(val label: String, val packageName: String, val system: Boolean,
                                    val icon: android.graphics.drawable.Drawable, val launchable: Boolean)
    private data class AppPermissionInfo(val label: String, val packageName: String,
                                        val permissions: List<PermissionState>)
    private data class PermissionState(val name: String, val granted: Boolean)
    private data class HistoryRow(val packageName: String, val action: String, val serial: String,
                                  val timestamp: String, val timestampMillis: Long, val snapshotPath: String?)
}
