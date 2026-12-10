package app.yahya.player

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.recyclerview.widget.LinearLayoutManager
import app.yahya.player.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private enum class Tab { TV, FILMS, SERIES, SETTINGS }
    private enum class CatMode { SMART, GROUPS }

    private lateinit var b: ActivityMainBinding
    private var player: ExoPlayer? = null
    private lateinit var adapter: ChannelAdapter
    private var httpClientCache: OkHttpClient? = null
    private val userAgent = "VLC/3.0.20 LibVLC/3.0.20"

    private var liveList: List<Channel> = emptyList()
    private var filmsList: List<Channel> = emptyList()
    private var seriesList: List<Channel> = emptyList()

    private var currentTab = Tab.TV
    private var catMode = CatMode.SMART
    private var isFullscreen = false
    private val selLang = HashMap<Tab, String>()
    private val selCat = HashMap<Tab, String>()
    private val favs = HashSet<String>()
    private val hideEpgRunnable = Runnable { b.tvEpg.visibility = View.GONE }

    private var currentChannel: Channel? = null
    private var wasPaused = false
    private var playRetries = 0
    private val maxPlayRetries = 4
    private val retryRunnable = Runnable { retryCurrent() }

    private val prefs by lazy { getSharedPreferences("yahya_player", Context.MODE_PRIVATE) }

    private val fav = "⭐"
    private val langOrder = listOf(
        "Français", "Arabe", "Anglais", "Espagnol", "Italien",
        "Allemand", "Portugais", "Turc", "Autres"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        favs.clear()
        favs.addAll(prefs.getStringSet("favs", emptySet()) ?: emptySet())

        adapter = ChannelAdapter(
            isFav = { favs.contains(it.url) },
            onClick = { play(it) },
            onToggleFav = { toggleFav(it) },
            onDoubleClick = { play(it); toggleFullscreen(true) }
        )
        b.rvChannels.layoutManager = LinearLayoutManager(this)
        b.rvChannels.adapter = adapter
        b.rvChannels.setHasFixedSize(true)

        b.search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (currentTab != Tab.SETTINGS) applyFilter()
            }
        })

        b.tabTv.setOnClickListener { switchTab(Tab.TV) }
        b.tabFilms.setOnClickListener { switchTab(Tab.FILMS) }
        b.tabSeries.setOnClickListener { switchTab(Tab.SERIES) }
        b.tabSettings.setOnClickListener { switchTab(Tab.SETTINGS) }

        updateCatModeButton()
        b.btnCatMode.setOnClickListener {
            catMode = if (catMode == CatMode.SMART) CatMode.GROUPS else CatMode.SMART
            updateCatModeButton()
            if (currentTab != Tab.SETTINGS) {
                selCat[currentTab] = Categorizer.ALL
                rebuildCatBar(currentTab)
                applyFilter()
            }
        }

        b.btnLoad.setOnClickListener {
            val url = b.etUrl.text.toString().trim()
            if (url.isNotEmpty()) {
                hideKeyboard()
                loadPlaylist(url)
            } else {
                b.settingsInfo.text = getString(R.string.enter_url)
            }
        }
        b.btnClear.setOnClickListener { clearPlaylist() }

        b.swEpg.isChecked = prefs.getBoolean("epg_enabled", true)
        b.swEpg.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("epg_enabled", checked).apply()
            if (!checked) {
                b.tvEpg.removeCallbacks(hideEpgRunnable)
                b.tvEpg.visibility = View.GONE
            }
        }

        b.swDoh.isChecked = prefs.getBoolean("doh_enabled", false)
        b.swDoh.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("doh_enabled", checked).apply()
            resetHttp()
        }

        b.tvMac.text = getString(R.string.mac_label, getOrCreateMac())
        b.btnXtream.setOnClickListener {
            val url = buildXtreamUrl()
            if (url != null) {
                hideKeyboard()
                loadPlaylist(url)
            } else {
                b.settingsInfo.text = getString(R.string.enter_url)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isFullscreen) {
                    toggleFullscreen(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        rebuildSources()

        val saved = prefs.getString("m3u_url", "") ?: ""
        b.etUrl.setText(saved)
        prefillXtream(saved)
        if (saved.isNotEmpty()) {
            loadPlaylist(saved)
        } else {
            switchTab(Tab.SETTINGS)
        }
    }

    // ---------- Favorites ----------

    private fun toggleFav(c: Channel) {
        if (favs.contains(c.url)) favs.remove(c.url) else favs.add(c.url)
        prefs.edit().putStringSet("favs", HashSet(favs)).apply()
        if (currentTab != Tab.SETTINGS && (selCat[currentTab] == fav)) applyFilter()
    }

    // ---------- Tabs & filters ----------

    private fun listFor(tab: Tab): List<Channel> = when (tab) {
        Tab.TV -> liveList
        Tab.FILMS -> filmsList
        Tab.SERIES -> seriesList
        Tab.SETTINGS -> emptyList()
    }

    private fun smartLabel(tab: Tab, c: Channel): String =
        if (tab == Tab.TV) Categorizer.category(c) else Categorizer.genre(c)

    private fun labelFor(tab: Tab, c: Channel): String =
        if (catMode == CatMode.GROUPS) c.group.ifEmpty { getString(R.string.no_group) }
        else smartLabel(tab, c)

    private fun availableLangs(list: List<Channel>): List<String> {
        val present = list.map { Categorizer.language(it) }.toSet()
        return listOf(Categorizer.ALL) + langOrder.filter { present.contains(it) }
    }

    private fun availableCats(tab: Tab, list: List<Channel>): List<String> {
        val favChip = if (list.any { favs.contains(it.url) }) listOf(fav) else emptyList()
        return if (catMode == CatMode.GROUPS) {
            val groups = list.map { it.group.ifEmpty { getString(R.string.no_group) } }
                .distinct()
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
            listOf(Categorizer.ALL) + favChip + groups
        } else {
            val base = if (tab == Tab.TV) Categorizer.CATEGORIES else Categorizer.GENRES
            val present = list.map { smartLabel(tab, it) }.toSet()
            listOf(Categorizer.ALL) + favChip + base.drop(1).filter { present.contains(it) }
        }
    }

    private fun switchTab(tab: Tab) {
        currentTab = tab
        b.tabTv.isSelected = tab == Tab.TV
        b.tabFilms.isSelected = tab == Tab.FILMS
        b.tabSeries.isSelected = tab == Tab.SERIES
        b.tabSettings.isSelected = tab == Tab.SETTINGS

        if (tab == Tab.SETTINGS) {
            b.mediaArea.visibility = View.GONE
            b.settingsPanel.visibility = View.VISIBLE
            b.search.visibility = View.GONE
            b.tvEpg.visibility = View.GONE
            rebuildSources()
            updateSettingsInfo()
            refreshAccount()
            return
        }

        b.settingsPanel.visibility = View.GONE
        b.mediaArea.visibility = View.VISIBLE
        b.search.visibility = View.VISIBLE
        if (tab != Tab.TV) b.tvEpg.visibility = View.GONE

        rebuildLangBar(tab)
        rebuildCatBar(tab)
        applyFilter()
    }

    private fun rebuildLangBar(tab: Tab) {
        val langs = availableLangs(listFor(tab))
        if ((selLang[tab] ?: Categorizer.ALL) !in langs) selLang[tab] = Categorizer.ALL
        buildChipBar(b.langBar, langs, selLang[tab] ?: Categorizer.ALL) { picked ->
            selLang[tab] = picked
            refreshChipSelection(b.langBar, picked)
            applyFilter()
        }
    }

    private fun rebuildCatBar(tab: Tab) {
        val cats = availableCats(tab, listFor(tab))
        if ((selCat[tab] ?: Categorizer.ALL) !in cats) selCat[tab] = Categorizer.ALL
        buildChipBar(b.catBar, cats, selCat[tab] ?: Categorizer.ALL) { picked ->
            selCat[tab] = picked
            refreshChipSelection(b.catBar, picked)
            applyFilter()
        }
    }

    private fun applyFilter() {
        val tab = currentTab
        if (tab == Tab.SETTINGS) return
        val lang = selLang[tab] ?: Categorizer.ALL
        val cat = selCat[tab] ?: Categorizer.ALL
        val q = b.search.text?.toString()?.trim()?.lowercase() ?: ""
        val result = listFor(tab).filter { c ->
            val langOk = lang == Categorizer.ALL || Categorizer.language(c) == lang
            val catOk = when (cat) {
                Categorizer.ALL -> true
                fav -> favs.contains(c.url)
                else -> labelFor(tab, c) == cat
            }
            val searchOk = q.isEmpty() ||
                c.name.lowercase().contains(q) || c.group.lowercase().contains(q)
            langOk && catOk && searchOk
        }
        adapter.submit(result)
        b.emptyView.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun buildChipBar(
        container: LinearLayout,
        values: List<String>,
        selected: String,
        onPick: (String) -> Unit
    ) {
        container.removeAllViews()
        for (v in values) container.addView(makeChip(v, v == selected, onPick))
    }

    private fun refreshChipSelection(container: LinearLayout, selected: String) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            child.isSelected = (child is Button && child.text.toString() == selected)
        }
    }

    private fun makeChip(text: String, selected: Boolean, onPick: (String) -> Unit): Button {
        val btn = Button(this)
        btn.text = text
        btn.isAllCaps = false
        btn.setTextColor(0xFFFFFFFF.toInt())
        btn.setBackgroundResource(R.drawable.bg_tab)
        btn.minWidth = 0
        btn.minimumWidth = 0
        btn.minHeight = 0
        btn.minimumHeight = 0
        btn.setPadding(dp(14), dp(6), dp(14), dp(6))
        btn.textSize = 13f
        btn.stateListAnimator = null
        btn.isSelected = selected
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        btn.layoutParams = lp
        btn.setOnClickListener { onPick(text) }
        return btn
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun updateCatModeButton() {
        b.btnCatMode.text = getString(
            if (catMode == CatMode.SMART) R.string.view_categories else R.string.view_groups
        )
    }

    private fun updateSettingsInfo() {
        val total = liveList.size + filmsList.size + seriesList.size
        b.settingsInfo.text = if (total == 0) {
            getString(R.string.info_none) + "\n\n" + getString(R.string.info_version)
        } else {
            getString(R.string.info_counts, liveList.size, filmsList.size, seriesList.size) +
                "\n" + getString(R.string.info_version)
        }
    }

    // ---------- Account / MAC / Xtream ----------

    private data class Account(val expiryMillis: Long?, val status: String?)
    private data class Xc(val base: String, val user: String, val pass: String)

    private fun getOrCreateMac(): String {
        var mac = prefs.getString("mac", null)
        if (mac.isNullOrEmpty()) {
            val r = Random()
            val bytes = IntArray(6) { r.nextInt(256) }
            bytes[0] = (bytes[0] and 0xFE) or 0x02
            mac = bytes.joinToString(":") { String.format("%02X", it) }
            prefs.edit().putString("mac", mac).apply()
        }
        return mac
    }

    private fun parseXtream(url: String): Xc? {
        return try {
            if (!url.contains("username", true) || !url.contains("password", true)) return null
            val uri = URI(url)
            val query = uri.rawQuery ?: return null
            val params = query.split("&").mapNotNull {
                val i = it.indexOf('=')
                if (i < 0) null else it.substring(0, i).lowercase() to
                    runCatching { URLDecoder.decode(it.substring(i + 1), "UTF-8") }.getOrDefault("")
            }.toMap()
            val user = params["username"] ?: return null
            val pass = params["password"] ?: return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            Xc("${uri.scheme}://${uri.host}$port", user, pass)
        } catch (e: Exception) {
            null
        }
    }

    private fun refreshAccount() {
        showAccount(prefs.getLong("exp_millis", 0L), prefs.getString("exp_status", null))
        val url = prefs.getString("m3u_url", "") ?: ""
        if (url.isEmpty()) {
            b.tvExpiry.text = getString(R.string.exp_unknown)
            b.tvAccountStatus.text = ""
            return
        }
        if (prefs.getLong("exp_millis", 0L) == 0L) {
            b.tvExpiry.text = getString(R.string.exp_checking)
        }
        lifecycleScope.launch {
            val acc = fetchAccount(url)
            if (acc != null && acc.expiryMillis != null) {
                prefs.edit()
                    .putLong("exp_millis", acc.expiryMillis)
                    .putString("exp_status", acc.status)
                    .apply()
                showAccount(acc.expiryMillis, acc.status)
            } else if (prefs.getLong("exp_millis", 0L) == 0L) {
                b.tvExpiry.text = getString(R.string.exp_unknown)
            }
        }
    }

    private fun showAccount(millis: Long, status: String?) {
        if (millis > 0L) {
            val date = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE).format(Date(millis))
            val days = ((millis - System.currentTimeMillis()) / 86_400_000L).toInt()
            when {
                days < 0 -> {
                    b.tvExpiry.text = getString(R.string.exp_expired, date)
                    b.tvExpiry.setTextColor(ContextCompat.getColor(this, R.color.pink))
                }
                days <= 7 -> {
                    b.tvExpiry.text = getString(R.string.exp_soon, date, days)
                    b.tvExpiry.setTextColor(ContextCompat.getColor(this, R.color.orange))
                }
                else -> {
                    b.tvExpiry.text = getString(R.string.exp_ok, date, days)
                    b.tvExpiry.setTextColor(ContextCompat.getColor(this, R.color.text))
                }
            }
        }
        b.tvAccountStatus.text =
            if (!status.isNullOrEmpty()) getString(R.string.status_label, status) else ""
    }

    private suspend fun fetchAccount(m3uUrl: String): Account? = withContext(Dispatchers.IO) {
        try {
            val xc = parseXtream(m3uUrl) ?: return@withContext null
            val api = "${xc.base}/player_api.php?username=${URLEncoder.encode(xc.user, "UTF-8")}" +
                "&password=${URLEncoder.encode(xc.pass, "UTF-8")}"
            val json = httpGet(api) ?: return@withContext null
            val ui = JSONObject(json).optJSONObject("user_info") ?: return@withContext null
            val exp = ui.optString("exp_date", "")
            val status = ui.optString("status", "")
            val millis = exp.toLongOrNull()?.let { if (it > 0) it * 1000L else null }
            Account(millis, if (status.isNotEmpty()) status else null)
        } catch (e: Exception) {
            null
        }
    }

    private fun buildXtreamUrl(): String? {
        var server = b.etServer.text.toString().trim()
        val user = b.etUser.text.toString().trim()
        val pass = b.etPass.text.toString().trim()
        if (server.isEmpty() || user.isEmpty() || pass.isEmpty()) return null
        if (!server.startsWith("http://", true) && !server.startsWith("https://", true)) {
            server = "http://$server"
        }
        server = server.trimEnd('/')
        return "$server/get.php?username=${URLEncoder.encode(user, "UTF-8")}" +
            "&password=${URLEncoder.encode(pass, "UTF-8")}&type=m3u_plus&output=ts"
    }

    private fun prefillXtream(m3uUrl: String) {
        val xc = parseXtream(m3uUrl) ?: return
        b.etServer.setText(xc.base)
        b.etUser.setText(xc.user)
        b.etPass.setText(xc.pass)
    }

    // ---------- EPG ----------

    private fun showEpg(channel: Channel) {
        b.tvEpg.removeCallbacks(hideEpgRunnable)
        if (currentTab != Tab.TV || !prefs.getBoolean("epg_enabled", true)) {
            b.tvEpg.visibility = View.GONE
            return
        }
        val xc = parseXtream(prefs.getString("m3u_url", "") ?: "")
        val sid = parseStreamId(channel.url)
        if (xc == null || sid == null) {
            b.tvEpg.visibility = View.GONE
            return
        }
        b.tvEpg.visibility = View.GONE
        lifecycleScope.launch {
            val lines = fetchShortEpg(xc, sid)
            if (lines.isNotEmpty() && currentTab == Tab.TV && !isFullscreen) {
                b.tvEpg.text = lines.joinToString("\n")
                b.tvEpg.removeCallbacks(hideEpgRunnable)
                b.tvEpg.visibility = View.VISIBLE
                b.tvEpg.postDelayed(hideEpgRunnable, 8000)
            } else {
                b.tvEpg.visibility = View.GONE
            }
        }
    }

    private fun parseStreamId(url: String): String? {
        val m = Regex("/(\\d+)\\.(ts|m3u8|mp4|mkv)").find(url.lowercase())
        if (m != null) return m.groupValues[1]
        val seg = url.substringAfterLast('/').substringBefore('?')
        return if (seg.isNotEmpty() && seg.all { it.isDigit() }) seg else null
    }

    private suspend fun fetchShortEpg(xc: Xc, streamId: String): List<String> =
        withContext(Dispatchers.IO) {
            try {
                val api = "${xc.base}/player_api.php?username=${URLEncoder.encode(xc.user, "UTF-8")}" +
                    "&password=${URLEncoder.encode(xc.pass, "UTF-8")}" +
                    "&action=get_short_epg&stream_id=$streamId&limit=2"
                val json = httpGet(api) ?: return@withContext emptyList()
                val arr = JSONObject(json).optJSONArray("epg_listings") ?: return@withContext emptyList()
                val out = ArrayList<String>()
                for (i in 0 until minOf(arr.length(), 2)) {
                    val o = arr.getJSONObject(i)
                    val title = decodeB64(o.optString("title", ""))
                    if (title.isEmpty()) continue
                    val start = hhmm(o)
                    val body = if (start.isEmpty()) title else "$start  $title"
                    out.add(
                        if (i == 0) getString(R.string.epg_current, body)
                        else getString(R.string.epg_next, body)
                    )
                }
                out
            } catch (e: Exception) {
                emptyList()
            }
        }

    private fun hhmm(o: JSONObject): String {
        val ts = o.optString("start_timestamp", "").toLongOrNull()
        if (ts != null && ts > 0) {
            return SimpleDateFormat("HH:mm", Locale.FRANCE).format(Date(ts * 1000L))
        }
        val s = o.optString("start", "")
        val idx = s.indexOf(' ')
        return if (idx >= 0 && s.length >= idx + 6) s.substring(idx + 1, idx + 6) else ""
    }

    private fun decodeB64(s: String): String {
        if (s.isEmpty()) return ""
        return try {
            String(android.util.Base64.decode(s, android.util.Base64.DEFAULT), Charsets.UTF_8).trim()
        } catch (e: Exception) {
            s
        }
    }

    private fun httpGet(apiUrl: String): String? {
        return try {
            val req = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", userAgent)
                .build()
            http().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------- Playback ----------

    private fun initPlayer() {
        if (player == null) {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    15_000, // minBufferMs : garde jusqu'à 15 s en réserve
                    50_000, // maxBufferMs : charge jusqu'à 50 s quand c'est possible
                    500,    // bufferForPlaybackMs : démarre quasi instantanément (0,5 s)
                    1_500   // bufferForPlaybackAfterRebufferMs : 1,5 s après une coupure
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            val dsFactory = OkHttpDataSource.Factory(http())
                .setUserAgent(userAgent)
            val mediaSourceFactory = DefaultMediaSourceFactory(dsFactory)
            player = ExoPlayer.Builder(this)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(loadControl)
                .build().also { p ->
                b.playerView.player = p
                b.playerView.setFullscreenButtonClickListener { fs -> toggleFullscreen(fs) }
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (playRetries < maxPlayRetries && currentChannel != null) {
                            playRetries++
                            b.tvStatus.visibility = View.VISIBLE
                            b.tvStatus.text = getString(R.string.reconnecting, playRetries)
                            b.root.removeCallbacks(retryRunnable)
                            b.root.postDelayed(retryRunnable, 1500)
                        } else {
                            b.tvStatus.visibility = View.VISIBLE
                            b.tvStatus.text = getString(R.string.play_error, error.errorCodeName)
                        }
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            playRetries = 0
                            b.tvStatus.visibility = View.GONE
                        }
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (!playWhenReady) {
                            wasPaused = true
                        } else if (wasPaused) {
                            wasPaused = false
                            val ch = currentChannel
                            // Live: on reprend AU DIRECT ; films/séries (VOD) : on reprend là où on en était.
                            if (ch != null && !ch.isVod) retryCurrent()
                        }
                    }
                })
            }
        }
    }

    private fun buildItem(channel: Channel): MediaItem =
        MediaItem.Builder()
            .setUri(channel.url)
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(3_000)   // rester ~3 s derrière le direct
                    .setMinPlaybackSpeed(0.97f)
                    .setMaxPlaybackSpeed(1.03f)  // accélère un peu pour rattraper le live
                    .build()
            )
            .build()

    private fun play(channel: Channel) {
        initPlayer()
        val p = player ?: return
        currentChannel = channel
        wasPaused = false
        playRetries = 0
        b.root.removeCallbacks(retryRunnable)
        p.setMediaItem(buildItem(channel))
        p.prepare()
        p.playWhenReady = true
        b.tvStatus.visibility = View.GONE
        showEpg(channel)
    }

    private fun retryCurrent() {
        val ch = currentChannel ?: return
        val p = player ?: return
        p.setMediaItem(buildItem(ch))
        p.prepare()
        p.playWhenReady = true
    }

    private fun toggleFullscreen(fs: Boolean) {
        if (currentTab == Tab.SETTINGS) return
        isFullscreen = fs
        val vis = if (fs) View.GONE else View.VISIBLE
        b.header.visibility = vis
        b.langScroll.visibility = vis
        b.catRow.visibility = vis
        b.listContainer.visibility = vis
        if (fs) {
            b.tvEpg.removeCallbacks(hideEpgRunnable)
            b.tvEpg.visibility = View.GONE
        }
        applyImmersive(fs)
        if (fs) b.playerView.requestFocus()
    }

    @Suppress("DEPRECATION")
    private fun applyImmersive(fs: Boolean) {
        window.decorView.systemUiVisibility = if (fs) {
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        } else {
            View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    // ---------- Loading ----------

    private fun loadPlaylist(url: String) {
        lifecycleScope.launch {
            b.settingsInfo.text = getString(R.string.loading)
            b.tvStatus.visibility = View.VISIBLE
            b.tvStatus.text = getString(R.string.loading)

            // Primary source first, then every other saved source as automatic backup.
            val candidates = ArrayList<String>()
            candidates.add(url)
            for (s in loadSources()) if (s.url != url) candidates.add(s.url)

            var lastErr = "?"
            for ((idx, u) in candidates.withIndex()) {
                if (idx > 0) b.settingsInfo.text = getString(R.string.trying_source, hostOf(u))

                // Prefer the lightweight Xtream API (avoids the huge m3u_plus that triggers 502).
                val xc = parseXtream(u)
                if (xc != null) {
                    val apiCh = runCatching { loadXtream(xc) }.getOrNull()
                    if (apiCh != null && apiCh.isNotEmpty()) {
                        applyLoaded(apiCh, u)
                        return@launch
                    }
                }

                // Fallback: plain M3U download.
                val res = runCatching { fetch(u) }
                if (res.isSuccess) {
                    val all = M3uParser.parse(res.getOrThrow())
                    if (all.isNotEmpty()) {
                        applyLoaded(all, u)
                        return@launch
                    }
                    lastErr = getString(R.string.empty_playlist)
                } else {
                    lastErr = res.exceptionOrNull()?.message ?: "?"
                }
            }
            switchTab(Tab.SETTINGS)
            b.settingsInfo.text = if (candidates.size > 1) {
                getString(R.string.all_sources_failed) + "\n" + lastErr
            } else {
                getString(R.string.load_error, lastErr)
            }
        }
    }

    private fun applyLoaded(all: List<Channel>, url: String) {
        liveList = all.filter { !it.isVod }
        val vod = all.filter { it.isVod }
        seriesList = vod.filter { Categorizer.isSeries(it) }
        filmsList = vod.filterNot { Categorizer.isSeries(it) }
        prefs.edit().putString("m3u_url", url).apply()
        addSource(url)
        selLang.clear()
        selCat.clear()
        b.search.setText("")
        b.tvStatus.visibility = View.GONE
        switchTab(Tab.TV)
    }

    // ---------- Xtream API (léger, évite le 502 du m3u_plus) ----------

    private suspend fun loadXtream(xc: Xc): List<Channel> = withContext(Dispatchers.IO) {
        val out = ArrayList<Channel>()
        val liveCats = fetchCats(xc, "get_live_categories")
        parseStreams(httpGet(apiUrl(xc, "get_live_streams")), xc, liveCats, false, out)
        val vodCats = fetchCats(xc, "get_vod_categories")
        parseStreams(httpGet(apiUrl(xc, "get_vod_streams")), xc, vodCats, true, out)
        out
    }

    private fun apiUrl(xc: Xc, action: String): String =
        "${xc.base}/player_api.php?username=${URLEncoder.encode(xc.user, "UTF-8")}" +
            "&password=${URLEncoder.encode(xc.pass, "UTF-8")}&action=$action"

    private fun fetchCats(xc: Xc, action: String): Map<String, String> {
        val json = httpGet(apiUrl(xc, action)) ?: return emptyMap()
        return try {
            val arr = JSONArray(json)
            val m = HashMap<String, String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                m[o.optString("category_id")] = o.optString("category_name")
            }
            m
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun parseStreams(
        json: String?,
        xc: Xc,
        cats: Map<String, String>,
        vod: Boolean,
        out: MutableList<Channel>
    ) {
        if (json.isNullOrEmpty()) return
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("stream_id")
                if (id.isEmpty() || id == "null") continue
                val name = o.optString("name").ifEmpty { "Chaîne" }
                val logo = o.optString("stream_icon")
                val group = cats[o.optString("category_id")] ?: ""
                val url = if (vod) {
                    val ext = o.optString("container_extension", "mp4").ifEmpty { "mp4" }
                    "${xc.base}/movie/${xc.user}/${xc.pass}/$id.$ext"
                } else {
                    "${xc.base}/live/${xc.user}/${xc.pass}/$id.ts"
                }
                out.add(Channel(name = name, url = url, logo = logo, group = group, isVod = vod))
            }
        } catch (e: Exception) {
            // ignore malformed payloads
        }
    }

    // ---------- Sources (multi + auto failover) ----------

    private data class Source(val name: String, val url: String)

    private fun hostOf(url: String): String = try {
        URI(url).host ?: url
    } catch (e: Exception) {
        url
    }

    private fun loadSources(): List<Source> {
        val raw = prefs.getString("sources", "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<Source>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val u = o.optString("u", "")
                if (u.isNotEmpty()) out.add(Source(o.optString("n", hostOf(u)), u))
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveSources(list: List<Source>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(JSONObject().put("n", s.name).put("u", s.url))
        }
        prefs.edit().putString("sources", arr.toString()).apply()
    }

    private fun addSource(url: String) {
        val list = loadSources().toMutableList()
        if (list.none { it.url == url }) {
            list.add(0, Source(hostOf(url), url))
            while (list.size > 6) list.removeAt(list.size - 1)
            saveSources(list)
        }
        rebuildSources()
    }

    private fun removeSource(url: String) {
        val list = loadSources().toMutableList()
        list.removeAll { it.url == url }
        saveSources(list)
        rebuildSources()
    }

    private fun rebuildSources() {
        val list = loadSources()
        b.sourcesBar.removeAllViews()
        if (list.isEmpty()) {
            b.sourcesTitle.visibility = View.GONE
            b.sourcesHint.visibility = View.GONE
            return
        }
        b.sourcesTitle.visibility = View.VISIBLE
        b.sourcesHint.visibility = View.VISIBLE
        val active = prefs.getString("m3u_url", "") ?: ""
        for (s in list) {
            val btn = Button(this)
            btn.text = if (s.url == active) "● ${s.name}" else s.name
            btn.isAllCaps = false
            btn.setTextColor(0xFFFFFFFF.toInt())
            btn.setBackgroundResource(
                if (s.url == active) R.drawable.bg_tab_selected else R.drawable.bg_tab_default
            )
            btn.stateListAnimator = null
            btn.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            btn.setPadding(dp(16), dp(10), dp(16), dp(10))
            btn.textSize = 14f
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(8)
            btn.layoutParams = lp
            btn.setOnClickListener { loadPlaylist(s.url) }
            btn.setOnLongClickListener { removeSource(s.url); true }
            b.sourcesBar.addView(btn)
        }
    }

    private fun clearPlaylist() {
        val active = prefs.getString("m3u_url", "") ?: ""
        prefs.edit().remove("m3u_url").apply()
        if (active.isNotEmpty()) removeSource(active)
        liveList = emptyList()
        filmsList = emptyList()
        seriesList = emptyList()
        selLang.clear()
        selCat.clear()
        currentChannel = null
        b.root.removeCallbacks(retryRunnable)
        player?.stop()
        b.tvEpg.visibility = View.GONE
        b.etUrl.setText("")
        switchTab(Tab.SETTINGS)
    }

    private suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        var lastErr: Exception? = null
        repeat(3) {
            try {
                return@withContext fetchOnce(url)
            } catch (e: Exception) {
                lastErr = e
                try { Thread.sleep(1500L) } catch (_: InterruptedException) {}
            }
        }
        throw lastErr ?: RuntimeException("Erreur inconnue")
    }

    private fun fetchOnce(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .build()
        http().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            return resp.body?.string() ?: ""
        }
    }

    private fun http(): OkHttpClient {
        return httpClientCache
            ?: buildClient(prefs.getBoolean("doh_enabled", false)).also { httpClientCache = it }
    }

    private fun resetHttp() {
        httpClientCache = null
        player?.release()
        player = null
    }

    /** Default: system DNS (exactly like other IPTV players). If the user turns on DoH,
     *  resolve via Cloudflare DNS-over-HTTPS with a fallback to the system DNS. */
    private fun buildClient(useDoh: Boolean): OkHttpClient {
        val base = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
        if (!useDoh) return base
        return try {
            val doh = DnsOverHttps.Builder()
                .client(base)
                .url("https://1.1.1.1/dns-query".toHttpUrl())
                .bootstrapDnsHosts(
                    InetAddress.getByName("1.1.1.1"),
                    InetAddress.getByName("1.0.0.1")
                )
                .build()
            val resilientDns = object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return try {
                        doh.lookup(hostname)
                    } catch (e: Exception) {
                        okhttp3.Dns.SYSTEM.lookup(hostname)
                    }
                }
            }
            base.newBuilder().dns(resilientDns).build()
        } catch (e: Exception) {
            base
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(b.root.windowToken, 0)
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}
