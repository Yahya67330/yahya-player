package app.yahya.player

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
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
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private enum class Tab { TV, FILMS, SERIES, SETTINGS }

    private lateinit var b: ActivityMainBinding
    private var player: ExoPlayer? = null
    private lateinit var adapter: ChannelAdapter

    private var liveList: List<Channel> = emptyList()
    private var filmsList: List<Channel> = emptyList()
    private var seriesList: List<Channel> = emptyList()

    private var currentTab = Tab.TV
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

        val saved = prefs.getString("m3u_url", "") ?: ""
        b.etUrl.setText(saved)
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
            b.etUrl.requestFocus()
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

    // ---------- Playback ----------

    private fun initPlayer() {
        if (player == null) {
            player = ExoPlayer.Builder(this).build().also { p ->
                b.playerView.player = p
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
