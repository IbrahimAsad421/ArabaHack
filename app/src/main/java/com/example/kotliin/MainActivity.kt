// app/src/main/java/com/example/kotliin/MainActivity.kt
package com.example.kotliin

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    // Prefs keys
    private val prefs by lazy { getSharedPreferences("prefs", MODE_PRIVATE) }
    private val KEY_AUTO = "auto_check_enabled"
    private val KEY_TRIES = "tries_left"

    // Backend
    private val baseUrl = "http://10.80.244.110:8000"
    private val notifyUrl = "$baseUrl/notify"
    private val latestUrl = "$baseUrl/latest"

    private val ui by lazy { Handler(Looper.getMainLooper()) }

    // UI
    private lateinit var rbPrivate: RadioButton
    private lateinit var rbPublic: RadioButton
    private lateinit var rbTrain: RadioButton
    private lateinit var publicTips: LinearLayout
    private lateinit var privateBox: LinearLayout
    private lateinit var analysisSection: LinearLayout
    private lateinit var pasteInput: EditText
    private lateinit var resultBadge: TextView
    private lateinit var msgText: TextView
    private lateinit var geminiText: TextView
    private lateinit var loading: ProgressBar
    private lateinit var triesText: TextView
    private lateinit var tokenInput: EditText
    private lateinit var tokenBtn: Button

    // TRAIN UI
    private lateinit var trainBox: LinearLayout
    private lateinit var trainTitle: TextView
    private lateinit var trainUrl: TextView
    private lateinit var trainHintBtn: Button
    private lateinit var trainHintText: TextView
    private lateinit var trainChoices: RadioGroup
    private lateinit var trainOpt1: RadioButton
    private lateinit var trainOpt2: RadioButton
    private lateinit var trainOpt3: RadioButton
    private lateinit var trainOpt4: RadioButton
    private lateinit var trainSubmit: Button
    private lateinit var trainFeedback: TextView
    private lateinit var trainNext: Button

    // ===== Tries helpers =====
    private fun getTries(): Int = prefs.getInt(KEY_TRIES, 3)
    private fun setTries(v: Int) { prefs.edit().putInt(KEY_TRIES, v.coerceAtLeast(0)).apply() }
    private fun decTryIfPossible(): Boolean {
        val n = getTries()
        return if (n > 0) { setTries(n - 1); true } else false
    }
    private fun addTries(delta: Int) { setTries(getTries() + delta) }
    private fun updateTriesLabel() { triesText.text = "Tries left: ${getTries()}" }

    // ===== TRAIN data =====
    private data class QuizQuestion(
        val url: String,
        val options: List<String>,
        val correct: Int,        // 0..3 index
        val tip: String,         // immediate explanation for the correct choice
        val generalFact: String, // hint/general rule
        val isLegit: Boolean     // true if link is legitimate (training for recognizing safe)
    )

    // Phishing + Legit examples
    private val quizBank = listOf(
        // Phishing: subdomain trick
        QuizQuestion(
            url = "https://paypal.com.secure-auth-login.co/verify",
            options = listOf(
                "Uses HTTPS lock icon",
                "Domain before .com is 'paypal'",
                "Real registrable domain is 'secure-auth-login.co', not paypal.com",
                "Contains the word 'secure', so it's safe"
            ),
            correct = 2,
            tip = "The effective domain (eTLD+1) is 'secure-auth-login.co'; 'paypal.com' is only a subdomain part.",
            generalFact = "Always identify the registrable domain (eTLD+1). It’s the last two parts like example.com or example.co.uk.",
            isLegit = false
        ),
        // Phishing: URL shortener
        QuizQuestion(
            url = "http://bit.ly/3XyZabc",
            options = listOf(
                "Shortened link hides the real destination",
                "All short links are scams",
                "HTTP is faster than HTTPS",
                "Bitly is owned by banks"
            ),
            correct = 0,
            tip = "Shorteners can mask phishing destinations. Preview or expand first.",
            generalFact = "Short links hide the true host. If unexpected, expand via the shortener’s preview feature.",
            isLegit = false
        ),
        // Phishing: typosquatting
        QuizQuestion(
            url = "https://amaz0n-support.com/refund",
            options = listOf(
                "It's spelled like Amazon, so it's legit",
                "Zero instead of 'o' in 'amazon' (typosquatting)",
                "Refund pages are always safe",
                "It ends with '.com', so safe"
            ),
            correct = 1,
            tip = "‘amaz0n’ uses zero instead of letter 'o' to mimic the brand.",
            generalFact = "Look for character swaps (0↔o, l↔I) and extra hyphens — classic typosquatting signs.",
            isLegit = false
        ),
        // Phishing: long subdomain before real domain
        QuizQuestion(
            url = "https://bank.example.com.login.verify.request.ru",
            options = listOf(
                "Starts with 'https', so safe",
                "Has 'bank' and 'login' words",
                "Real domain is 'request.ru'; the rest are subdomains",
                "The URL is long, so safe"
            ),
            correct = 2,
            tip = "Registrable domain is request.ru; brand keywords appear only in subdomains.",
            generalFact = "Words like 'secure' or 'login' in subdomains don’t prove legitimacy. Focus on the registrable domain.",
            isLegit = false
        ),
        // Phishing: brand prefixing on unrelated domain
        QuizQuestion(
            url = "https://support-appleid.com-reset-pass.app",
            options = listOf(
                "Includes 'appleid' so it's official",
                "Top-level domain '.app' means Apple",
                "Brand word appears before an unrelated domain; real Apple domains end with apple.com",
                "Hyphens always mean safe"
            ),
            correct = 2,
            tip = "Official Apple sign-in pages live under apple.com (e.g., appleid.apple.com).",
            generalFact = "Don’t trust brand words at the start; verify the domain ends with the official brand domain.",
            isLegit = false
        ),
        // Legit: PayPal
        QuizQuestion(
            url = "https://www.paypal.com/signin",
            options = listOf(
                "Registrable domain is paypal.com (official)",
                "Contains the word 'signin', so safe",
                "Has 'www' which guarantees safety",
                "Blue color means verified"
            ),
            correct = 0,
            tip = "The registrable domain is paypal.com — PayPal’s official.",
            generalFact = "To verify legitimacy, check the registrable domain matches the brand’s official domain (e.g., paypal.com).",
            isLegit = true
        ),
        // Legit: Apple ID
        QuizQuestion(
            url = "https://appleid.apple.com/",
            options = listOf(
                "‘appleid’ as a subdomain of apple.com (official)",
                "Has the word 'apple', so safe",
                "Short URL equals safe",
                "Uses '/' which means verified"
            ),
            correct = 0,
            tip = "appleid.apple.com is an Apple-owned subdomain under the official apple.com.",
            generalFact = "Legit brand portals are typically subdomains of the brand’s official domain (e.g., something.apple.com).",
            isLegit = true
        ),
        // Legit: Amazon
        QuizQuestion(
            url = "https://www.amazon.com/ap/signin",
            options = listOf(
                "Contains 'signin' and 'ap'",
                "Registrable domain is amazon.com (official)",
                "Long path means safe",
                "It’s popular so it must be safe"
            ),
            correct = 1,
            tip = "The registrable domain is amazon.com — Amazon’s official.",
            generalFact = "Ignore long paths or parameters; verify the registrable domain (amazon.com).",
            isLegit = true
        )
    )

    private var currentQuestion: QuizQuestion? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // find views
        rbPrivate   = findViewById(R.id.rbPrivate)
        rbPublic    = findViewById(R.id.rbPublic)
        rbTrain     = findViewById(R.id.rbTrain)
        publicTips  = findViewById(R.id.publicTips)
        privateBox  = findViewById(R.id.privateBox)
        analysisSection = findViewById(R.id.analysisSection)
        pasteInput  = findViewById(R.id.pasteInput)
        resultBadge = findViewById(R.id.overallBadge)
        msgText     = findViewById(R.id.msgText)
        geminiText  = findViewById(R.id.geminiText)
        loading     = findViewById(R.id.loading)
        triesText   = findViewById(R.id.triesText)
        tokenInput  = findViewById(R.id.tokenInput)
        tokenBtn    = findViewById(R.id.tokenBtn)

        trainBox      = findViewById(R.id.trainBox)
        trainTitle    = findViewById(R.id.trainTitle)
        trainUrl      = findViewById(R.id.trainUrl)
        trainHintBtn  = findViewById(R.id.trainHint)
        trainHintText = findViewById(R.id.trainHintText)
        trainChoices  = findViewById(R.id.trainChoices)
        trainOpt1     = findViewById(R.id.trainOpt1)
        trainOpt2     = findViewById(R.id.trainOpt2)
        trainOpt3     = findViewById(R.id.trainOpt3)
        trainOpt4     = findViewById(R.id.trainOpt4)
        trainSubmit   = findViewById(R.id.trainSubmit)
        trainFeedback = findViewById(R.id.trainFeedback)
        trainNext     = findViewById(R.id.trainNext)

        // init mode from prefs
        val auto = prefs.getBoolean(KEY_AUTO, false)
        rbPublic.isChecked = auto
        rbPrivate.isChecked = !auto
        rbTrain.isChecked = false
        applyMode(if (auto) Mode.PUBLIC else Mode.PRIVATE)

        // tries label
        updateTriesLabel()

        // mode change
        findViewById<RadioGroup>(R.id.modeGroup).setOnCheckedChangeListener { _, _ ->
            when {
                rbPublic.isChecked -> {
                    prefs.edit().putBoolean(KEY_AUTO, true).apply()
                    applyMode(Mode.PUBLIC)
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                rbTrain.isChecked  -> {
                    prefs.edit().putBoolean(KEY_AUTO, false).apply()
                    applyMode(Mode.TRAIN)
                    loadRandomQuestion()
                }
                else -> {
                    prefs.edit().putBoolean(KEY_AUTO, false).apply()
                    applyMode(Mode.PRIVATE)
                }
            }
        }

        // open access (public)
        findViewById<Button>(R.id.openAccessBtn).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        // token: "tok" -> +3 tries
        tokenBtn.setOnClickListener {
            val t = tokenInput.text?.toString()?.trim().orEmpty()
            if (t.equals("tok", ignoreCase = true)) {
                addTries(3)
                updateTriesLabel()
                Toast.makeText(this, "✅ Token applied: +3 tries", Toast.LENGTH_SHORT).show()
                tokenInput.text?.clear()
            } else {
                Toast.makeText(this, "❌ Invalid token", Toast.LENGTH_SHORT).show()
            }
        }

        // Private submit
        findViewById<Button>(R.id.pasteSubmit).setOnClickListener {
            val msg = pasteInput.text?.toString()?.trim().orEmpty()
            if (msg.isEmpty()) {
                Toast.makeText(this, "Paste a message first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!decTryIfPossible()) {
                Toast.makeText(this, "No tries left. Enter token 'tok'.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            updateTriesLabel()

            val payload = JSONObject().apply {
                put("pkg", "com.google.android.apps.messaging")
                put("title", "Manual input")
                put("text", msg)
                put("lines", org.json.JSONArray())
                put("postTime", System.currentTimeMillis())
            }

            postJsonAsync(notifyUrl, payload.toString()) {
                ui.post {
                    Toast.makeText(this, "Submitted", Toast.LENGTH_SHORT).show()
                    pasteInput.text?.clear()
                }
                ui.postDelayed({ fetchLatestAndRender() }, 3500)
            }
        }

        // refresh
        findViewById<Button>(R.id.refreshBtn).setOnClickListener { fetchLatestAndRender() }

        // TRAIN handlers
        trainHintBtn.setOnClickListener {
            currentQuestion?.let { q ->
                trainHintText.text = q.generalFact
            }
        }
        trainSubmit.setOnClickListener { gradeCurrentQuestion() }
        trainNext.setOnClickListener   { loadRandomQuestion() }

        // initial
        fetchLatestAndRender()
    }

    override fun onResume() {
        super.onResume()
        updateTriesLabel()
    }

    // ----- Mode -----
    private enum class Mode { PRIVATE, PUBLIC, TRAIN }
    private fun applyMode(mode: Mode) {
        when (mode) {
            Mode.PRIVATE -> {
                publicTips.visibility = View.GONE
                privateBox.visibility = View.VISIBLE
                trainBox.visibility = View.GONE
                analysisSection.visibility = View.VISIBLE
            }
            Mode.PUBLIC -> {
                publicTips.visibility = View.VISIBLE
                privateBox.visibility = View.GONE
                trainBox.visibility = View.GONE
                analysisSection.visibility = View.VISIBLE
            }
            Mode.TRAIN -> {
                publicTips.visibility = View.GONE
                privateBox.visibility = View.GONE
                trainBox.visibility = View.VISIBLE
                analysisSection.visibility = View.GONE
            }
        }
    }

    // ----- TRAIN -----
    private fun loadRandomQuestion() {
        val q = quizBank[Random.nextInt(quizBank.size)]
        currentQuestion = q

        trainTitle.text = if (q.isLegit) "Why does this link look legitimate?" else "Why is this link suspicious?"
        trainUrl.text = q.url
        trainHintText.text = ""

        val opts = listOf(trainOpt1, trainOpt2, trainOpt3, trainOpt4)
        opts.forEachIndexed { i, rb ->
            rb.isEnabled = true
            rb.isChecked = false
            rb.text = q.options[i]
        }
        trainChoices.clearCheck()
        trainFeedback.text = ""
        trainNext.visibility = View.GONE
    }

    private fun gradeCurrentQuestion() {
        val q = currentQuestion ?: return
        val selectedId = trainChoices.checkedRadioButtonId
        if (selectedId == -1) {
            Toast.makeText(this, "Choose an answer", Toast.LENGTH_SHORT).show()
            return
        }
        val map = mapOf(
            R.id.trainOpt1 to 0,
            R.id.trainOpt2 to 1,
            R.id.trainOpt3 to 2,
            R.id.trainOpt4 to 3
        )
        val chosen = map[selectedId] ?: return
        val correct = (chosen == q.correct)

        val verdict = if (correct) "✅ Correct! " else "❌ Not quite. "
        val detail = "Reason: ${q.options[q.correct]}.\nTip: ${q.tip}"
        trainFeedback.text = "$verdict$detail"

        listOf(trainOpt1, trainOpt2, trainOpt3, trainOpt4).forEach { it.isEnabled = false }
        trainNext.visibility = View.VISIBLE
    }

    // ----- Networking -----
    private fun postJsonAsync(urlStr: String, json: String, onDone: () -> Unit) {
        Thread {
            try {
                val url = URL(urlStr)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    doOutput = true
                    connectTimeout = 15_000
                    readTimeout = 15_000
                }
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                (if (code in 200..299) conn.inputStream else conn.errorStream)?.close()
                conn.disconnect()
            } catch (_: Exception) { }
            onDone()
        }.start()
    }

    private fun fetchLatestAndRender() {
        loading.visibility = View.VISIBLE
        Thread {
            var obj: JSONObject? = null
            try {
                val url = URL(latestUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }
                if (conn.responseCode == 200) {
                    val sb = StringBuilder()
                    BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { br ->
                        var line: String?
                        while (br.readLine().also { line = it } != null) sb.append(line)
                    }
                    obj = JSONObject(sb.toString())
                }
                conn.disconnect()
            } catch (_: Exception) { }
            ui.post {
                loading.visibility = View.GONE
                if (obj == null) {
                    setBadge(null)
                    msgText.text = "(no message)"
                    geminiText.text = "(no analysis yet)"
                } else {
                    val msg = obj!!.optString("text")
                    val pyOut = obj!!.optString("output")
                    val (overall, paragraph) = parseOverallAndParagraph(pyOut)
                    msgText.text = "“$msg”"
                    setBadge(overall)
                    geminiText.text = if (paragraph.isNotBlank()) paragraph else "(no analysis text)"
                }
            }
        }.start()
    }

    private fun parseOverallAndParagraph(pyOut: String?): Pair<String?, String> {
        if (pyOut.isNullOrBlank()) return Pair(null, "")
        val lines = pyOut.replace("\r\n", "\n").split("\n")
        var overall: String? = null
        val sb = StringBuilder()
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (overall == null && line.startsWith("OVERALL ->")) {
                overall = line.substringAfter("OVERALL ->").trim()
                var j = i + 1
                while (j < lines.size && lines[j].trim().isNotEmpty()) j++
                val start = j + 1
                if (start < lines.size) {
                    for (k in start until lines.size) {
                        val t = lines[k]
                        if (t.isNotBlank()) {
                            if (sb.isNotEmpty()) sb.append("\n")
                            sb.append(t)
                        }
                    }
                }
                break
            }
        }
        return Pair(overall, sb.toString().trim())
    }

    private fun setBadge(overall: String?) {
        var text = "OVERALL → —"
        var bg = Color.parseColor("#EEEEEE")
        var fg = Color.BLACK
        when (overall?.uppercase()) {
            "PHISHING" -> { text = "OVERALL → PHISHING"; bg = Color.parseColor("#D32F2F"); fg = Color.WHITE }
            "NOT PHISHING" -> { text = "OVERALL → NOT PHISHING"; bg = Color.parseColor("#2E7D32"); fg = Color.WHITE }
        }
        resultBadge.text = text
        resultBadge.setBackgroundColor(bg)
        resultBadge.setTextColor(fg)
    }
}
