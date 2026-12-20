package com.openstation.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Touch setup for the app-managed daemon. Never populate password fields from status. */
class PortalSetupActivity : Activity() {
    private val modes = listOf("gemini", "openai", "wyoming", "off")
    private val accent = Color.rgb(132, 227, 208)
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private lateinit var provider: Spinner
    private lateinit var apiKey: EditText
    private lateinit var haUrl: EditText
    private lateinit var haToken: EditText
    private lateinit var mqtt: CheckBox
    private lateinit var broker: EditText
    private lateinit var user: EditText
    private lateinit var password: EditText
    private lateinit var airPlay: CheckBox
    private lateinit var airPlay2: CheckBox
    private lateinit var lan: CheckBox
    private lateinit var save: Button
    private var ready = false
    private var previousHa = ""
    private var previousBroker = ""
    private val runtimePrefs by lazy { getSharedPreferences("portal_runtime", MODE_PRIVATE) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun <T : View> add(view: T): T {
        body.addView(view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        return view
    }

    private fun label(value: String, heading: Boolean = false) = add(TextView(this).apply {
        text = value
        textSize = if (heading) 23f else 16f
        setTextColor(if (heading) accent else Color.rgb(198, 211, 227))
        if (heading) {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(4))
        }
    })

    private fun field(title: String, secret: Boolean = false) = add(EditText(this).apply {
        hint = title
        setHintTextColor(Color.rgb(160, 176, 196))
        setTextColor(Color.WHITE)
        setSingleLine()
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.rgb(31, 44, 64))
        }
        inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        if (secret) {
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
    })

    private fun toggle(title: String) = add(CheckBox(this).apply {
        text = title
        setTextColor(Color.WHITE)
        textSize = 17f
    })

    private fun action(title: String, run: () -> Unit) = add(Button(this).apply {
        text = title
        isAllCaps = false
        setTextColor(Color.rgb(10, 26, 40))
        backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        setOnClickListener { run() }
    })

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        StationAudioService.ensureStarted(this)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = maxOf(dp(24), (resources.displayMetrics.widthPixels - dp(740)) / 2)
            setPadding(side, dp(22), side, dp(44))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(12, 21, 36))
            addView(body)
        })
        label("OpenStation  ·  СберПортал", true)
        status = label("Запускаем голосовую службу…")
        action("Настройки Wi-Fi") {
            runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                .onFailure { toast("Откройте настройки сети в системе") }
        }
        action("Проверить динамики") {
            thread {
                val ok = runCatching { request("audio/test_tone", JSONObject().put("duration", 350)) }.isSuccess
                if (!ok) runOnUiThread { toast("Служба ещё не готова") }
            }
        }
        label("Голосовой помощник", true)
        provider = add(Spinner(this).apply {
            adapter = ArrayAdapter(this@PortalSetupActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Gemini Live", "OpenAI Realtime", "Home Assistant · Wyoming", "Выключен"))
        })
        apiKey = field("Ключ выбранного голосового сервиса", true)
        label("Оставьте ключ пустым, чтобы сохранить прежний. В режиме Wyoming доступ к микрофону получает сервер Home Assistant по сети на порту 10700.")
        label("Home Assistant", true)
        haUrl = field("Адрес сервера, например http://homeassistant.local:8123")
        haToken = field("Долгосрочный токен доступа", true)
        label("MQTT", true)
        mqtt = toggle("Обнаружение микрофона в Home Assistant")
        broker = field("Адрес брокера MQTT без порта")
        user = field("Пользователь MQTT")
        password = field("Пароль MQTT", true)
        label("AirPlay", true)
        airPlay = toggle("Принимать звук с iPhone или Mac").apply {
            isChecked = runtimePrefs.getBoolean("airplay", false)
        }
        label("В списке AirPlay выберите «SberPortal». Любой в той же сети сможет передавать звук без пароля. Открывать веб-пульт для этого не нужно.")
        airPlay2 = toggle("AirPlay 2 · экспериментальный режим").apply {
            isChecked = runtimePrefs.getBoolean("airplay2", false)
            isEnabled = airPlay.isChecked
        }
        airPlay.setOnCheckedChangeListener { _, enabled -> airPlay2.isEnabled = enabled }
        label("Для AirPlay 2 на СберПортале сначала запустите NQPTP через ADB. Без синхронизации будет работать классический AirPlay.")
        StationAudioService.instance?.airPlay?.request("status")?.optJSONObject("airplay")?.let {
            if (it.optString("state") == "running")
                label(it.optString("message", "Сейчас работает AirPlay " + it.optInt("version")))
        }
        label("Экран и пульт", true)
        label("Яркость меняется по датчику света. Часы появятся через 90 секунд днём или через 30 секунд в темноте.")
        lan = toggle("Открыть веб-пульт в домашней сети").apply { isChecked = PortalRuntime.lanEnabled(context) }
        label("По умолчанию пульт доступен только на устройстве. После включения любой в сети сможет управлять Порталом без пароля. Адрес и QR-код появятся в карточке Портала.")
        action("Открыть пульт на Портале") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8080/"))) }
                .onFailure { toast("Установите браузер или откройте пульт с компьютера через ADB") }
        }
        save = action("Сохранить и вернуться") { confirmSave() }.apply { isEnabled = false }
        action("Обновить состояние") { load() }
        load()
    }

    override fun onResume() { super.onResume(); StationAudioService.setWizardVisible(true) }
    override fun onPause() { StationAudioService.setWizardVisible(false); super.onPause() }

    private fun request(path: String, payload: JSONObject? = null): JSONObject {
        val conn = URL("http://127.0.0.1:8080/api/$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 1500
            conn.readTimeout = 5000
            conn.instanceFollowRedirects = false
            if (payload != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            }
            check(conn.responseCode in 200..299)
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally { conn.disconnect() }
    }

    private fun load() {
        save.isEnabled = false
        thread(isDaemon = true) {
            var cfg: JSONObject? = null
            for (attempt in 1..12) {
                if (isFinishing || isDestroyed) return@thread
                val result = runCatching { request("status") }.getOrNull()
                if (result != null && result.optString("platform") != "sberportal") {
                    runOnUiThread { status.text = "Порт 8080 занят другим сервисом. Сохранение отключено." }
                    return@thread
                }
                cfg = result?.optJSONObject("config")
                if (cfg != null) break
                Thread.sleep(800)
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                val config = cfg ?: run { status.text = "Нет связи с демоном. Проверьте запуск и обновите состояние."; return@runOnUiThread }
                if (!ready) {
                    val assistant = config.optJSONObject("assistant") ?: JSONObject()
                    provider.setSelection(modes.indexOf(assistant.optString("mode")).coerceAtLeast(0))
                    previousHa = config.optJSONObject("homeAssistant")?.optString("url").orEmpty()
                    if (haUrl.text.isEmpty()) haUrl.setText(previousHa)
                    val mq = config.optJSONObject("mqtt") ?: JSONObject()
                    previousBroker = mq.optString("host")
                    mqtt.isChecked = mq.optBoolean("enabled")
                    if (broker.text.isEmpty()) broker.setText(previousBroker)
                    if (user.text.isEmpty()) user.setText(mq.optString("username"))
                }
                ready = true
                status.text = "Служба запущена  ·  v" + BuildConfig.VERSION_NAME + "  ·  " + LocalNetworkAddress.find(this).ifEmpty { "нет Wi-Fi" }
                save.isEnabled = true
            }
        }
    }

    private fun confirmSave() {
        if (lan.isChecked && !PortalRuntime.lanEnabled(this)) {
            AlertDialog.Builder(this).setTitle("Открыть доступ по сети?")
                .setMessage("Пульт без пароля даёт доступ к управлению и настройкам. Включайте только в доверенной сети.")
                .setNegativeButton("Отмена", null).setPositiveButton("Открыть") { _, _ -> submit() }.show()
        } else submit()
    }

    private fun submit() {
        val mode = modes[provider.selectedItemPosition]
        val assistant = JSONObject().put("mode", mode).put("enabled", mode != "off").put("routing", "live")
        val key = apiKey.text.toString().trim()
        if (key.isNotEmpty() && mode in listOf("gemini", "openai")) assistant.put(mode + "ApiKey", key)
        val address = haUrl.text.toString().trim()
        if (address.isNotEmpty() && (Uri.parse(address).scheme !in listOf("http","https") || Uri.parse(address).host == null)) {
            toast("Укажите полный адрес сервера Home Assistant")
            return
        }
        val host = broker.text.toString().trim()
        if (mqtt.isChecked && host.isBlank()) { toast("Укажите адрес брокера"); return }
        if (host != previousBroker && password.text.isEmpty() && previousBroker.isNotBlank() && mqtt.isChecked && user.text.isNotBlank()) {
            toast("Для нового брокера укажите пароль заново"); return
        }
        val ha = JSONObject().put("url", address).put("token", haToken.text.toString().trim())
        if (address != previousHa && haToken.text.isBlank()) ha.put("clearToken", true)
        val mq = JSONObject().put("enabled", mqtt.isChecked).put("host", host)
            .put("username", user.text.toString()).put("password", password.text.toString()).put("discovery", true)
        val patch = JSONObject().put("assistant", assistant).put("homeAssistant", ha).put("mqtt", mq)
            .put("wyoming", JSONObject().put("enabled", mode == "wyoming"))
        save.isEnabled = false
        val remote = lan.isChecked
        val receiveAudio = airPlay.isChecked
        val useAP2 = receiveAudio && airPlay2.isChecked
        thread(isDaemon = true) {
            val ok = runCatching {
                check(request("status").optString("platform") == "sberportal")
                request("config", patch)
                request("setup/complete", JSONObject())
            }.isSuccess
            runOnUiThread {
                if (!ok) { save.isEnabled = true; toast("Не удалось сохранить. Проверьте соединение со службой."); return@runOnUiThread }
                StationAudioService.instance?.airPlay?.configure(receiveAudio, useAP2)
                if (remote != PortalRuntime.lanEnabled(this)) {
                    runtimePrefs.edit().putBoolean("lan", remote).apply()
                    StationAudioService.instance?.portalRuntime?.restart()
                }
                with(SetupWizardActivity) {
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(KEY_WIZARD_DISMISSED_VER, CURRENT_WIZARD_VER).apply()
                }
                finish()
            }
        }
    }
}
