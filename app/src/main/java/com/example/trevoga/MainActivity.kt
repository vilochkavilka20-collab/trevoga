package com.example.trevoga

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var feed: TextView
    private lateinit var regionInput: EditText
    private lateinit var channelsInput: EditText
    private var tts: TextToSpeech? = null
    private var lastAlert: Boolean? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 30_000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        status = TextView(this).apply {
            textSize = 26f; gravity = Gravity.CENTER; setPadding(0, 40, 0, 40)
            setTextColor(Color.WHITE); setBackgroundColor(Color.GRAY); text = "Загрузка…"
        }
        regionInput = EditText(this).apply {
            hint = "Область (например: Дніпропетровська)"
            setText(prefs.getString("region", "Дніпропетровська"))
        }
        channelsInput = EditText(this).apply {
            hint = "Каналы через запятую (например: kpszsu, ukrainenowua)"
            setText(prefs.getString("channels", ""))
        }
        val btn = Button(this).apply {
            text = "Сохранить и обновить"
            setOnClickListener {
                prefs.edit()
                    .putString("region", regionInput.text.toString())
                    .putString("channels", channelsInput.text.toString())
                    .apply()
                refresh()
            }
        }
        feed = TextView(this).apply { textSize = 15f; setPadding(0, 24, 0, 0); setTextIsSelectable(true) }
        val scroll = ScrollView(this).apply { addView(feed) }

        root.addView(status)
        root.addView(regionInput)
        root.addView(channelsInput)
        root.addView(btn)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts?.language = Locale("ru") }
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }
    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }

    private fun refresh() {
        val region = regionInput.text.toString().trim()
        val channels = channelsInput.text.split(",")
            .map { it.trim().removePrefix("https://t.me/").removePrefix("t.me/").removePrefix("@") }
            .filter { it.isNotEmpty() }

        Thread {
            val alert = try { checkAlert(region) } catch (e: Exception) { null }
            val posts = StringBuilder()
            for (ch in channels) {
                try { readChannel(ch, posts) } catch (e: Exception) {
                    posts.append("⚠ @$ch: не удалось загрузить (${e.message})\n\n")
                }
            }
            runOnUiThread {
                showAlert(region, alert)
                feed.text = if (posts.isEmpty()) "Добавь публичные каналы в поле выше." else posts
            }
        }.start()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    // Публичный API без ключа: https://ubilling.net.ua/aerialalerts/
    private fun checkAlert(region: String): Boolean? {
        val states = JSONObject(get("https://ubilling.net.ua/aerialalerts/")).getJSONObject("states")
        val key = states.keys().asSequence().firstOrNull { it.contains(region, ignoreCase = true) } ?: return null
        return states.getJSONObject(key).optBoolean("alertnow")
    }

    // Читает веб-превью публичного канала: https://t.me/s/<канал>
    private fun readChannel(ch: String, out: StringBuilder) {
        val doc = Jsoup.parse(get("https://t.me/s/$ch"))
        val msgs = doc.select(".tgme_widget_message_wrap").takeLast(5).reversed()
        val fmt = DateTimeFormatter.ofPattern("dd.MM HH:mm")
        out.append("📢 @$ch\n")
        if (msgs.isEmpty()) out.append("(нет постов или канал закрыт)\n")
        for (m in msgs) {
            val text = m.selectFirst(".tgme_widget_message_text")?.wholeText()?.trim() ?: continue
            val time = m.selectFirst("time")?.attr("datetime")?.let {
                try { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(fmt) } catch (e: Exception) { "" }
            } ?: ""
            out.append("[$time] $text\n\n")
        }
        out.append("\n")
    }

    private fun showAlert(region: String, alert: Boolean?) {
        when (alert) {
            true -> { status.text = "🚨 ТРЕВОГА\n$region"; status.setBackgroundColor(Color.rgb(200, 30, 30)) }
            false -> { status.text = "✅ Тревоги нет\n$region"; status.setBackgroundColor(Color.rgb(30, 140, 60)) }
            null -> { status.text = "Нет данных\n(проверь название области или интернет)"; status.setBackgroundColor(Color.GRAY) }
        }
        if (alert != null && lastAlert != null && alert != lastAlert) {
            val say = if (alert) "Внимание! Воздушная тревога" else "Отбой тревоги"
            tts?.speak(say, TextToSpeech.QUEUE_FLUSH, null, "alert")
        }
        if (alert != null) lastAlert = alert
    }
}
