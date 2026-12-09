package app.yahya.player

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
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

    private lateinit var b: ActivityMainBinding
    private var player: ExoPlayer? = null
    private lateinit var adapter: ChannelAdapter

    private val prefs by lazy { getSharedPreferences("yahya_player", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = ChannelAdapter { channel -> play(channel) }
        b.rvChannels.layoutManager = LinearLayoutManager(this)
        b.rvChannels.adapter = adapter
        b.rvChannels.setHasFixedSize(true)

        b.search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b2: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                adapter.filter(s?.toString() ?: "")
            }
        })

        b.btnChange.setOnClickListener { showSetup(prefs.getString("m3u_url", "") ?: "") }
        b.btnLoad.setOnClickListener {
            val url = b.etUrl.text.toString().trim()
            if (url.isNotEmpty()) {
                hideKeyboard()
                loadPlaylist(url)
            } else {
                b.tvStatus.text = getString(R.string.enter_url)
            }
        }

        val saved = prefs.getString("m3u_url", "") ?: ""
        if (saved.isNotEmpty()) {
            loadPlaylist(saved)
        } else {
            showSetup("")
        }
    }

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

    private fun showSetup(prefill: String) {
        b.setupPanel.visibility = View.VISIBLE
        b.rvChannels.visibility = View.GONE
        b.etUrl.setText(prefill)
        b.etUrl.requestFocus()
        b.tvStatus.visibility = View.VISIBLE
        b.tvStatus.text = getString(R.string.paste_hint)
    }

    private fun loadPlaylist(url: String) {
        b.tvStatus.visibility = View.VISIBLE
        b.tvStatus.text = getString(R.string.loading)
        lifecycleScope.launch {
            val result = runCatching { fetch(url) }
            result.onSuccess { text ->
                val channels = M3uParser.parse(text)
                if (channels.isEmpty()) {
                    b.tvStatus.text = getString(R.string.empty_playlist)
                    b.setupPanel.visibility = View.VISIBLE
                    b.rvChannels.visibility = View.GONE
                } else {
                    prefs.edit().putString("m3u_url", url).apply()
                    adapter.submit(channels)
                    b.search.setText("")
                    b.setupPanel.visibility = View.GONE
                    b.rvChannels.visibility = View.VISIBLE
                    b.tvStatus.visibility = View.GONE
                    b.rvChannels.requestFocus()
                }
            }.onFailure { e ->
                b.setupPanel.visibility = View.VISIBLE
                b.rvChannels.visibility = View.GONE
                b.tvStatus.visibility = View.VISIBLE
                b.tvStatus.text = getString(R.string.load_error, e.message ?: "?")
            }
        }
    }

    private suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "YahyaPlayer/1.0")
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
