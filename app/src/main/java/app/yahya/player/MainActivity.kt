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
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.LinearLayoutManager
import app.yahya.player.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random

class MainActivity : AppCompatActivity() {

    private enum class Tab { TV, FILMS, SERIES, SETTINGS }

    private lateinit var b: ActivityMainBinding
    private var player: ExoPlayer? = null
    private lateinit var adapter: ChannelAdapter

    private var liveList: List<Channel> = emptyList()
    private var filmsList: List<Channel> = emptyList()
    private var seriesList: List<Channel> = emptyList()

    private var currentTab = Tab.TV
    private var isFullscreen = false
    private val selLang = HashMap<Tab, String>()
    private val selCat = HashMap<Tab, String>()

    private val prefs by lazy { getSharedPreferences("yahya_player", Context.MODE_PRIVATE) }

    private val langOrder = listOf(
        "Français", "Arabe", "Anglais", "Espagnol", "Italien",
        "Allemand", "Portugais", "Turc", "Autres"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = ChannelAdapter { channel -> play(channel) }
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

        val saved = prefs.getString("m3u_url", "") ?: ""
        b.etUrl.setText(saved)
        prefillXtream(saved)
        if (saved.isNotEmpty()) {
            loadPlaylist(saved)
        } else {
            switchTab(Tab.SETTINGS)
        }
    }

    // ---------- Tabs & filters ----------

    private fun listFor(tab: Tab): List<Channel> = when (tab) {
        Tab.TV -> liveList
        Tab.FILMS -> filmsList
        Tab.SERIES -> seriesList
        Tab.SETTINGS -> emptyList()
    }

    private fun labelFor(tab: Tab, c: Channel): String =
        if (tab == Tab.TV) Categorizer.category(c) else Categorizer.genre(c)

    private fun availableLangs(list: List<Channel>): List<String> {
        val present = list.map { Categorizer.language(it) }.toSet()
        return listOf(Categorizer.ALL) + langOrder.filter { present.contains(it) }
    }

    private fun availableCats(tab: Tab, list: List<Channel>): List<String> {
        val base = if (tab == Tab.TV) Categorizer.CATEGORIES else Categorizer.GENRES
        val present = list.map { labelFor(tab, it) }.toSet()
        return listOf(Categorizer.ALL) + base.drop(1).filter { present.contains(it) }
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
            updateSettingsInfo()
            refreshAccount()
            return
        }

        b.settingsPanel.visibility = View.GONE
        b.mediaArea.visibility = View.VISIBLE
        b.search.visibility = View.VISIBLE

        val list = listFor(tab)
        val langs = availableLangs(list)
        val cats = availableCats(tab, list)
        if ((selLang[tab] ?: Categorizer.ALL) !in langs) selLang[tab] = Categorizer.ALL
        if ((selCat[tab] ?: Categorizer.ALL) !in cats) selCat[tab] = Categorizer.ALL

        buildChipBar(b.langBar, langs, selLang[tab] ?: Categorizer.ALL) { picked ->
            selLang[tab] = picked
            refreshChipSelection(b.langBar, picked)
            applyFilter()
        }
        buildChipBar(b.catBar, cats, selCat[tab] ?: Categorizer.ALL) { picked ->
            selCat[tab] = picked
            refreshChipSelection(b.catBar, picked)
            applyFilter()
        }
        applyFilter()
    }

    private fun applyFilter() {
        val tab = currentTab
        if (tab == Tab.SETTINGS) return
        val lang = selLang[tab] ?: Categorizer.ALL
        val cat = selCat[tab] ?: Categorizer.ALL
        val q = b.search.text?.toString()?.trim()?.lowercase() ?: ""
        val result = listFor(tab).filter { c ->
            (lang == Categorizer.ALL || Categorizer.language(c) == lang) &&
                (cat == Categorizer.ALL || labelFor(tab, c) == cat) &&
                (q.isEmpty() || c.name.lowercase().contains(q) || c.group.lowercase().contains(q))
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
        for (v in values) {
            container.addView(makeChip(v, v == selected, onPick))
        }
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

    private fun getOrCreateMac(): String {
        var mac = prefs.getString("mac", null)
        if (mac.isNullOrEmpty()) {
            val r = Random()
            val bytes = IntArray(6) { r.nextInt(256) }
            bytes[0] = (bytes[0] and 0xFE) or 0x02 // locally administered, unicast
            mac = bytes.joinToString(":") { String.format("%02X", it) }
            prefs.edit().putString("mac", mac).apply()
        }
        return mac
    }

    private fun refreshAccount() {
        // Show cached value instantly.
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
        b.tvAccountStatus.text = if (!status.isNullOrEmpty()) getString(R.string.status_label, status) else ""
    }

    private suspend fun fetchAccount(m3uUrl: String): Account? = withContext(Dispatchers.IO) {
        try {
            val uri = URI(m3uUrl)
            val query = uri.rawQuery ?: return@withContext null
            val params = query.split("&").mapNotNull {
                val i = it.indexOf('=')
                if (i < 0) null else it.substring(0, i) to
                    runCatching { URLDecoder.decode(it.substring(i + 1), "UTF-8") }.getOrDefault("")
            }.toMap()
            val user = params["username"] ?: return@withContext null
            val pass = params["password"] ?: return@withContext null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            val base = "${uri.scheme}://${uri.host}$port"
            val api = "$base/player_api.php?username=${URLEncoder.encode(user, "UTF-8")}" +
                "&password=${URLEncoder.encode(pass, "UTF-8")}"
            val conn = (URL(api).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "YahyaPlayer/1.2")
            }
            val json = try {
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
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
        try {
            if (m3uUrl.isEmpty() || !m3uUrl.contains("get.php", true)) return
            val uri = URI(m3uUrl)
            val query = uri.rawQuery ?: return
            val params = query.split("&").mapNotNull {
                val i = it.indexOf('=')
                if (i < 0) null else it.substring(0, i) to
                    runCatching { URLDecoder.decode(it.substring(i + 1), "UTF-8") }.getOrDefault("")
            }.toMap()
            val port = if (uri.port > 0) ":${uri.port}" else ""
            b.etServer.setText("${uri.scheme}://${uri.host}$port")
            b.etUser.setText(params["username"] ?: "")
            b.etPass.setText(params["password"] ?: "")
        } catch (e: Exception) {
            // ignore
        }
    }

    // ---------- Playback ----------

    private fun initPlayer() {
        if (player == null) {
            player = ExoPlayer.Builder(this).build().also { p ->
                b.playerView.player = p
                b.playerView.setFullscreenButtonClickListener { fs -> toggleFullscreen(fs) }
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        b.tvStatus.visibility = View.VISIBLE
                        b.tvStatus.text = getString(R.string.play_error, error.errorCodeName)
                    }
                })
            }
        }
    }

    private fun play(channel: Channel) {
        initPlayer()
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(channel.url))
        p.prepare()
        p.playWhenReady = true
        b.tvStatus.visibility = View.GONE
    }

    private fun toggleFullscreen(fs: Boolean) {
        if (currentTab == Tab.SETTINGS) return
        isFullscreen = fs
        val vis = if (fs) View.GONE else View.VISIBLE
        b.header.visibility = vis
        b.langScroll.visibility = vis
        b.catScroll.visibility = vis
        b.listContainer.visibility = vis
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
        b.settingsInfo.text = getString(R.string.loading)
        b.tvStatus.visibility = View.VISIBLE
        b.tvStatus.text = getString(R.string.loading)
        lifecycleScope.launch {
            val result = runCatching { fetch(url) }
            result.onSuccess { text ->
                val all = M3uParser.parse(text)
                if (all.isEmpty()) {
                    switchTab(Tab.SETTINGS)
                    b.settingsInfo.text = getString(R.string.empty_playlist)
                } else {
                    liveList = all.filter { !it.isVod }
                    val vod = all.filter { it.isVod }
                    seriesList = vod.filter { Categorizer.isSeries(it) }
                    filmsList = vod.filterNot { Categorizer.isSeries(it) }
                    prefs.edit().putString("m3u_url", url).apply()
                    selLang.clear()
                    selCat.clear()
                    b.search.setText("")
                    b.tvStatus.visibility = View.GONE
                    switchTab(Tab.TV)
                }
            }.onFailure { e ->
                switchTab(Tab.SETTINGS)
                b.settingsInfo.text = getString(R.string.load_error, e.message ?: "?")
            }
        }
    }

    private fun clearPlaylist() {
        prefs.edit().remove("m3u_url").apply()
        liveList = emptyList()
        filmsList = emptyList()
        seriesList = emptyList()
        selLang.clear()
        selCat.clear()
        player?.stop()
        b.etUrl.setText("")
        switchTab(Tab.SETTINGS)
    }

    private suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "YahyaPlayer/1.1")
        }
        try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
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
