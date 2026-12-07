package com.cinevibebd.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var downloadsContainer: LinearLayout
    private lateinit var downloadsListView: ListView
    private lateinit var statusBanner: TextView
    private lateinit var playerContainer: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var customViewContainer: FrameLayout
    private var exoPlayer: ExoPlayer? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @Volatile private var lastDetectedStreamUrl: String? = null
    @Volatile private var lastDetectedReferer: String = "https://vidlink.pro/"
    private val downloads = mutableListOf<JSONObject>()
    private lateinit var listAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        setupUI()
        loadSavedDownloads()
        setupWebView()
        setupBackPress()
    }

    private fun setupUI() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        statusBanner = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#E11D48"))
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(24, 14, 24, 14)
            visibility = View.GONE
        }

        val contentBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        downloadsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            setPadding(24, 32, 24, 24)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val dlHeader = TextView(this).apply {
            text = "Offline Downloads (ইন্টানেট ছাড়াই দেখুন)"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(0, 0, 0, 20)
        }

        downloadsListView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        listAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        downloadsListView.adapter = listAdapter

        downloadsListView.setOnItemClickListener { _, _, pos, _ ->
            val obj = downloads[pos]
            playOfflineVideo(obj.optString("path"))
        }

        downloadsListView.setOnItemLongClickListener { _, _, pos, _ ->
            val obj = downloads.removeAt(pos)
            File(obj.optString("path")).deleteRecursively()
            saveDownloadsMeta()
            refreshDownloadList()
            Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
            true
        }

        downloadsContainer.addView(dlHeader)
        downloadsContainer.addView(downloadsListView)

        contentBox.addView(webView)
        contentBox.addView(downloadsContainer)

        // Bottom App Bar (Browse | Offline Downloads)
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#111115"))
            setPadding(0, 18, 0, 18)
        }

        val btnBrowse = Button(this).apply {
            text = "🎬 Watch Online"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                webView.visibility = View.VISIBLE
                downloadsContainer.visibility = View.GONE
            }
        }

        val btnDownloads = Button(this).apply {
            text = "⬇ Offline Downloads"
            setTextColor(Color.LTGRAY)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                webView.visibility = View.GONE
                downloadsContainer.visibility = View.VISIBLE
                refreshDownloadList()
            }
        }

        navBar.addView(btnBrowse)
        navBar.addView(btnDownloads)

        mainCol.addView(statusBanner)
        mainCol.addView(contentBox)
        mainCol.addView(navBar)

        // Offline ExoPlayer Overlay
        playerContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val closePlayerBtn = Button(this).apply {
            text = "✕ Close"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#AA000000"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(24, 24, 24, 24) }
            setOnClickListener { closeOfflinePlayer() }
        }
        playerContainer.addView(playerView)
        playerContainer.addView(closePlayerBtn)

        customViewContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }

        root.addView(mainCol)
        root.addView(playerContainer)
        root.addView(customViewContainer)
        setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
        }
        webView.addJavascriptInterface(AppJsBridge(), "CineVibeApp")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                val lower = url.lowercase()
                if (lower.contains(".mp4") || lower.contains(".m3u8")) {
                    lastDetectedStreamUrl = url
                    lastDetectedReferer = request.requestHeaders["Referer"] ?: "https://vidlink.pro/"
                }
                return super.shouldInterceptRequest(view, request)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                customView = view
                customViewCallback = callback
                customViewContainer.addView(view)
                customViewContainer.visibility = View.VISIBLE
            }
            override fun onHideCustomView() {
                customViewContainer.removeAllViews()
                customViewContainer.visibility = View.GONE
                customViewCallback?.onCustomViewHidden()
                customView = null
            }
        }

        webView.loadUrl("https://cinevibebd.pages.dev/?app=1")
    }

    inner class AppJsBridge {
        @JavascriptInterface
        fun download(jsonStr: String) {
            runOnUiThread {
                val data = try { JSONObject(jsonStr) } catch (_: Exception) { JSONObject() }
                val title = data.optString("title", "Video_${System.currentTimeMillis()}")
                val streamUrl = lastDetectedStreamUrl

                if (streamUrl.isNullOrBlank()) {
                    Toast.makeText(
                        this@MainActivity,
                        "প্রথমে ভিডিওটি Play চাপুন (২-৩ সেকেন্ড চলার পর Download চাপুন)!",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                startOfflineDownload(title, streamUrl, lastDetectedReferer)
            }
        }
    }

    private fun startOfflineDownload(title: String, streamUrl: String, referer: String) {
        val safeTitle = title.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val folder = File(filesDir, "offline_${System.currentTimeMillis()}").apply { mkdirs() }

        runOnUiThread {
            statusBanner.text = "Downloading: $title ..."
            statusBanner.visibility = View.VISIBLE
        }

        thread {
            try {
                val outFilePath: String
                if (streamUrl.lowercase().contains(".m3u8")) {
                    outFilePath = downloadHlsPlaylist(streamUrl, referer, folder)
                } else {
                    val mp4File = File(folder, "$safeTitle.mp4")
                    downloadFile(streamUrl, referer, mp4File) { pct ->
                        runOnUiThread { statusBanner.text = "Downloading $title: $pct%" }
                    }
                    outFilePath = mp4File.absolutePath
                }

                val item = JSONObject().apply {
                    put("title", title)
                    put("path", outFilePath)
                }
                runOnUiThread {
                    downloads.add(0, item)
                    saveDownloadsMeta()
                    refreshDownloadList()
                    statusBanner.visibility = View.GONE
                    Toast.makeText(this, "Download Complete! Offline ট্যাবে দেখুন।", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                folder.deleteRecursively()
                runOnUiThread {
                    statusBanner.visibility = View.GONE
                    Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun downloadFile(urlStr: String, referer: String, dest: File, onProgress: ((Int) -> Unit)? = null) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Referer", referer)
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
            connectTimeout = 15000
            readTimeout = 30000
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(16384)
                var downloaded = 0L
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    output.write(buf, 0, r)
                    downloaded += r
                    if (total > 0 && onProgress != null) {
                        onProgress(((downloaded * 100) / total).toInt())
                    }
                }
            }
        }
    }

    private fun downloadHlsPlaylist(m3u8Url: String, referer: String, folder: File): String {
        var playlistUrl = m3u8Url
        var text = fetchText(playlistUrl, referer)

        // Master playlist হলে প্রথম media playlist নেওয়া
        if (text.contains("#EXT-X-STREAM-INF")) {
            val sub = text.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                ?: throw Exception("Empty master playlist")
            playlistUrl = URL(URL(playlistUrl), sub.trim()).toString()
            text = fetchText(playlistUrl, referer)
        }

        val lines = text.lines()
        val segUrls = lines.filter { it.isNotBlank() && !it.startsWith("#") }
        if (segUrls.isEmpty()) throw Exception("No HLS segments found")

        val localLines = mutableListOf<String>()
        var segIdx = 0
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) {
                localLines.add(line)
            } else {
                val absUrl = URL(URL(playlistUrl), line.trim()).toString()
                val segFile = File(folder, "seg_$segIdx.ts")
                downloadFile(absUrl, referer, segFile)
                localLines.add(segFile.name)
                segIdx++
                val pct = (segIdx * 100) / segUrls.size
                runOnUiThread { statusBanner.text = "Saving offline stream: $pct%" }
            }
        }

        val localM3u8 = File(folder, "local.m3u8")
        localM3u8.writeText(localLines.joinToString("\n"))
        return localM3u8.absolutePath
    }

    private fun fetchText(urlStr: String, referer: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Referer", referer)
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
        }
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun playOfflineVideo(path: String) {
        exoPlayer?.release()
        exoPlayer = ExoPlayer.Builder(this).build().also { player ->
            playerView.player = player
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            player.prepare()
            player.playWhenReady = true
        }
        playerContainer.visibility = View.VISIBLE
    }

    private fun closeOfflinePlayer() {
        exoPlayer?.release()
        exoPlayer = null
        playerContainer.visibility = View.GONE
    }

    private fun loadSavedDownloads() {
        val prefs = getSharedPreferences("cinevibebd_offline", Context.MODE_PRIVATE)
        val arr = try { JSONArray(prefs.getString("list", "[]")) } catch (_: Exception) { JSONArray() }
        downloads.clear()
        for (i in 0 until arr.length()) downloads.add(arr.getJSONObject(i))
    }

    private fun saveDownloadsMeta() {
        val arr = JSONArray()
        downloads.forEach { arr.put(it) }
        getSharedPreferences("cinevibebd_offline", Context.MODE_PRIVATE)
            .edit().putString("list", arr.toString()).apply()
    }

    private fun refreshDownloadList() {
        listAdapter.clear()
        downloads.forEach { listAdapter.add("▶  ${it.optString("title")} (Tap to Play · Hold to Delete)") }
        listAdapter.notifyDataSetChanged()
    }

    private fun setupBackPress() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> customViewContainer.removeAllViews()
                    playerContainer.visibility == View.VISIBLE -> closeOfflinePlayer()
                    downloadsContainer.visibility == View.VISIBLE -> {
                        downloadsContainer.visibility = View.GONE
                        webView.visibility = View.VISIBLE
                    }
                    webView.canGoBack() -> webView.goBack()
                    else -> finish()
                }
            }
        })
    }

    override fun onDestroy() {
        exoPlayer?.release()
        super.onDestroy()
    }
}
