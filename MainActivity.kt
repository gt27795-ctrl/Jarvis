package com.jarvis.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.util.Locale

enum class Mode {
    IDLE, LISTENING, THINKING, SPEAKING
}

class MainActivity : ComponentActivity() {

    private var mode by mutableStateOf(Mode.IDLE)
    private var heard by mutableStateOf("Нажмите на ядро, чтобы начать")
    private var lang by mutableStateOf("ru-RU")

    private val log = mutableStateListOf<Pair<String, String>>()

    private var active = false
    private var armed = false

    private var recognizer: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech

    private val prefs by lazy {
        getSharedPreferences("jarvis", MODE_PRIVATE)
    }

    private val askMic =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) {
            if (it) start()
            else heard = "Без доступа к микрофону я вас не услышу"
        }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)

        val saved = JSONArray(prefs.getString("log", "[]"))

        for (i in 0 until saved.length()) {
            saved.getJSONArray(i).let {
                log.add(it.getString(0) to it.getString(1))
            }
        }

        tts = TextToSpeech(this) {}

        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {

                override fun onStart(id: String?) {}

                override fun onDone(id: String?) {
                    runOnUiThread { resume() }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    runOnUiThread { resume() }
                }
            }
        )

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF22D3EE)
                )
            ) {
                Screen()
            }
        }
    }

    private fun toggle() {
        if (active) {
            stop()
            return
        }

        if (
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            start()
        } else {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            heard = "На телефоне нет службы распознавания речи"
            return
        }

        active = true
        armed = true
        listen()
    }

    private fun stop() {
        active = false
        recognizer?.destroy()
        recognizer = null
        tts.stop()
        mode = Mode.IDLE
    }

    private fun resume() {
        if (active) listen()
        else mode = Mode.IDLE
    }

    private fun listen() {
        recognizer?.destroy()

        mode = Mode.LISTENING

        recognizer = SpeechRecognizer
            .createSpeechRecognizer(this)
            .apply {

                setRecognitionListener(
                    object : RecognitionListener {

                        override fun onResults(r: Bundle) {
                            handle(
                                r.getStringArrayList(
                                    SpeechRecognizer.RESULTS_RECOGNITION
                                )?.firstOrNull().orEmpty()
                            )
                        }

                        override fun onError(e: Int) {
                            if (
                                e == SpeechRecognizer.ERROR_NO_MATCH ||
                                e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                                e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                            ) {
                                lifecycleScope.launch {
                                    delay(600)

                                    if (
                                        active &&
                                        mode == Mode.LISTENING
                                    ) {
                                        listen()
                                    }
                                }
                            } else {
                                stop()
                                heard =
                                    "Ошибка распознавания ($e). Проверьте интернет и язык"
                            }
                        }

                        override fun onReadyForSpeech(p: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(v: Float) {}
                        override fun onBufferReceived(b: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(p: Bundle?) {}
                        override fun onEvent(t: Int, p: Bundle?) {}
                    }
                )

                startListening(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(
                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                        )
                        .putExtra(
                            RecognizerIntent.EXTRA_LANGUAGE,
                            lang
                        )
                )
            }
    }

    private fun handle(text: String) {

        val wake = Regex(
            "(джарвис|жарвис|jarvis)[,.!]?",
            RegexOption.IGNORE_CASE
        ).find(text)

        if (wake == null && !armed) {
            listen()
            return
        }

        val command = (
            if (wake != null)
                text.substring(wake.range.last + 1)
            else
                text
        ).trim()

        recognizer?.destroy()
        recognizer = null

        if (command.isEmpty()) {
            armed = true
            say("Слушаю.")
            return
        }

        armed = false
        heard = command
        mode = Mode.THINKING

        lifecycleScope.launch {

            val answer = try {
                ask(command)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Нет связи с сервером. Проверьте интернет и настройки."
            }

            log.add(command to answer)

            while (log.size > 30) {
                log.removeAt(0)
            }

            prefs.edit()
                .putString(
                    "log",
                    JSONArray(
                        log.map {
                            JSONArray(listOf(it.first, it.second))
                        }
                    ).toString()
                )
                .apply()

            if (answer.trim().endsWith("?")) {
                armed = true
            }

            say(answer)
        }
    }

    private suspend fun ask(command: String): String {

        val messages = JSONArray()

        fun msg(role: String, t: String) {
            messages.put(
                JSONObject()
                    .put("role", role)
                    .put("content", t)
            )
        }

        log.takeLast(10).forEach {
            msg("user", it.first)
            msg("assistant", it.second)
        }

        msg("user", command)

        val url = prefs.getString("url", "")!!
        val token = prefs.getString("token", "")!!

        val reply = withContext(Dispatchers.IO) {

            val c = URL(url).openConnection()
                as HttpURLConnection

            try {
                c.connectTimeout = 10000
                c.readTimeout = 30000
                c.doOutput = true

                c.setRequestProperty(
                    "content-type",
                    "application/json"
                )

                c.setRequestProperty(
                    "x-app-token",
                    token
                )

                val body = JSONObject()
                    .put("messages", messages)
                    .put("now", LocalDateTime.now().toString())

                c.outputStream.use {
                    it.write(body.toString().toByteArray())
                }

                JSONObject(
                    c.inputStream.bufferedReader().use {
                        it.readText()
                    }
                )

            } finally {
                c.disconnect()
            }
        }

        val out = mutableListOf<String>()
        val content = reply.getJSONArray("content")

        for (i in 0 until content.length()) {

            val block = content.getJSONObject(i)

            when (block.getString("type")) {

                "text" -> {
                    out.add(block.getString("text"))
                }

                "tool_use" -> {
                    out.add(
                        execute(
                            this,
                            block.getString("name"),
                            block.getJSONObject("input")
                        )
                    )
                }
            }
        }

        return out.joinToString(" ")
            .ifBlank { "Повторите, пожалуйста?" }
    }

    private fun say(t: String) {

        mode = Mode.SPEAKING

        val tag = when {
            t.any { it in "әғқңөұүһі" } -> "kk-KZ"
            t.any { it in 'а'..'я' } -> "ru-RU"
            else -> "en-US"
        }

        tts.language = Locale.forLanguageTag(tag)

        if (
            tts.speak(
                t,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "j"
            ) != TextToSpeech.SUCCESS
        ) {
            resume()
        }
    }

    @Composable
    private fun Screen() {

        var settings by remember {
            mutableStateOf(
                prefs.getString("url", "")!!.isEmpty()
            )
        }

        var url by remember {
            mutableStateOf(
                prefs.getString("url", "")!!
            )
        }

        var token by remember {
            mutableStateOf(
                prefs.getString("token", "")!!
            )
        }

        val cyan = Color(0xFF22D3EE)

        val spin by rememberInfiniteTransition(
            label = "core"
        ).animateFloat(
            0f,
            360f,
            infiniteRepeatable(
                tween(
                    if (mode == Mode.THINKING) 900 else 6000,
                    easing = LinearEasing
                )
            ),
            label = "spin"
        )

        Column(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .safeDrawingPadding()
                .padding(20.dp),

            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Row {

                listOf(
                    "ru-RU" to "Рус",
                    "kk-KZ" to "Қаз",
                    "en-US" to "Eng"
                ).forEach { (code, label) ->

                    TextButton({
                        lang = code

                        if (mode == Mode.LISTENING) {
                            listen()
                        }
                    }) {
                        Text(
                            label,
                            color = if (lang == code)
                                cyan
                            else
                                Color.Gray
                        )
                    }
                }

                TextButton({
                    settings = !settings
                }) {
                    Text("Настройки")
                }
            }

            if (settings) {

                OutlinedTextField(
                    url,
                    { url = it },
                    label = {
                        Text("Адрес сервера (https://…)")
                    }
                )

                OutlinedTextField(
                    token,
                    { token = it },
                    label = {
                        Text("Пароль приложения")
                    }
                )

                Button({

                    prefs.edit()
                        .putString("url", url.trim())
                        .putString("token", token.trim())
                        .apply()

                    settings = false

                }) {
                    Text("Сохранить")
                }
            }

            Canvas(
                Modifier
                    .size(220.dp)
                    .clickable { toggle() }
            ) {

                val r = size.minDimension / 2

                val pulse =
                    if (
                        mode == Mode.LISTENING ||
                        mode == Mode.SPEAKING
                    ) {
                        kotlin.math.sin(spin * 0.2f) * 0.06f
                    } else {
                        0f
                    }

                drawCircle(
                    cyan.copy(alpha = 0.12f),
                    r * (0.9f + pulse)
                )

                drawCircle(
                    cyan.copy(alpha = 0.3f),
                    r * (0.55f + pulse)
                )

                drawCircle(
                    if (mode == Mode.IDLE)
                        Color(0xFF155E75)
                    else
                        Color(0xFFCFFAFE),
                    r * 0.28f
                )

                for (i in 0 until 8) {

                    drawArc(
                        cyan,
                        spin + i * 45f,
                        28f,
                        false,
                        style = Stroke(r * 0.08f),
                        topLeft = center * 0.2f,
                        size = size * 0.8f
                    )
                }
            }

            Text(
                mapOf(
                    Mode.IDLE to "Ожидаю",
                    Mode.LISTENING to "Слушаю",
                    Mode.THINKING to "Думаю",
                    Mode.SPEAKING to "Отвечаю"
                )[mode]!!,
                color = cyan
            )

            Text(
                heard,
                color = Color.White,
                modifier = Modifier.padding(12.dp)
            )

            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                reverseLayout = true
            ) {

                items(log.reversed()) { (q, a) ->

                    Text(
                        q,
                        color = cyan,
                        modifier = Modifier.padding(top = 12.dp)
                    )

                    Text(
                        a,
                        color = Color.LightGray
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        stop()
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}