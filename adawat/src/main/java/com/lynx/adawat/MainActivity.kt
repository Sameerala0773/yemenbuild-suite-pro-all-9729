package com.lynx.adawat

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import android.accounts.Account
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.lynx.adawat.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences("adawat_prefs", Context.MODE_PRIVATE) }

    private var activeClientName = ""
    private var activeProjectId = ""
    private var activeDbUrl = ""
    private var activeApiKey = ""
    private var activeAdminEmail = ""
    private var activeWebClientId = ""

    private var pendingGoogleServicesContent = ""
    private val createGoogleServicesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null && pendingGoogleServicesContent.isNotBlank()) {
            try {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(pendingGoogleServicesContent.toByteArray(Charsets.UTF_8))
                }
                toast("تم حفظ google-services.json بنجاح!")
            } catch (e: Exception) {
                toast("فشل الحفظ: ${e.message}")
            }
        }
    }

    private val importGoogleServicesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importGoogleServicesJson(uri)
        }
    }

    private var googleOAuthToken = ""
    private var googleAccount: Account? = null
    private val oauthScopes = "oauth2:https://www.googleapis.com/auth/cloud-platform https://www.googleapis.com/auth/userinfo.email"

    private val googleConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val acc = googleAccount
            if (acc != null) {
                fetchGoogleOAuthTokenAndProjects(acc, activeAdminEmail)
            }
        } else {
            toast("لم يتم منح صلاحيات قوقل")
        }
    }

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            val email = account.email ?: ""
            val acc = account.account ?: if (email.isNotBlank()) Account(email, "com.google") else null
            if (acc == null) {
                toast("تعذر تحديد حساب قوقل")
                return@registerForActivityResult
            }
            googleAccount = acc
            fetchGoogleOAuthTokenAndProjects(acc, email)
        } catch (e: ApiException) {
            val reason = when (e.statusCode) {
                7 -> "خطأ شبكة (7): تعذر الوصول لخوادم قوقل، تأكد من الإنترنت أو جرّب VPN"
                10 -> "خطأ إعداد (10): تأكد من أن عميل Android في Google Cloud يطابق SHA-1 واسم الحزمة"
                12500 -> "خطأ موافقة (12500): تأكد من إضافة بريدك في Test users داخل Audience"
                12501 -> "تم إلغاء تسجيل الدخول"
                else -> "فشل تسجيل الدخول بقوقل (كود ${e.statusCode})"
            }
            toast(reason)
        }
    }

    private var adminIdToken = ""
    private var adminRefreshToken = ""
    private var tokenExpiresAt = 0L

    private var lastSecurityOk: Boolean? = null
    private var lastAnonOk: Boolean? = null

    private var lastLoadedJson = ""
    private var lastLoadedPath = "/"
    private var lastAuditReport = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        activeProjectId = prefs.getString("active_project_id", "") ?: ""
        loadActiveProjectIntoUi()
        setupTabs()
        setupAiTab()
        setupProjectTab()
        setupDataTab()
        setupRulesTab()
        setupAuditTab()
        setupLinksTab()

        b.etRulesJson.setText(buildSecureRulesTemplate(activeAdminEmail))
        updateChecklistUi()
        switchTab(0)
        silentGoogleReconnect()
        b.btnQuickHelp.setOnClickListener { showQuickHelpDialog() }
        b.btnSmartNextStep.setOnClickListener { runSmartNextStep() }
        b.btnAiAutoSetup.setOnClickListener { switchTab(0) }
        b.tvAuthStatus.setOnClickListener {
            if (googleOAuthToken.isNotBlank() || adminIdToken.isNotBlank()) {
                AlertDialog.Builder(this)
                    .setTitle("حالة الاتصال")
                    .setMessage("متصل حالياً بـ: ${activeAdminEmail.ifBlank { "حساب المدير" }}")
                    .setPositiveButton("تبديل حساب قوقل") { _, _ ->
                        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                            .requestEmail()
                            .build()
                        GoogleSignIn.getClient(this, gso).signOut().addOnCompleteListener {
                            googleOAuthToken = ""
                            googleAccount = null
                            b.btnGoogleLogin.performClick()
                        }
                    }
                    .setNegativeButton("تسجيل الخروج") { _, _ ->
                        googleOAuthToken = ""
                        googleAccount = null
                        adminIdToken = ""
                        adminRefreshToken = ""
                        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).build()
                        GoogleSignIn.getClient(this, gso).signOut()
                        updateAuthBadge(false, "غير متصل")
                        updateChecklistUi()
                        toast("تم تسجيل الخروج")
                    }
                    .setNeutralButton("إغلاق", null)
                    .show()
            } else {
                b.btnGoogleLogin.performClick()
            }
        }
    }

    private fun getSavedProjects(): JSONArray {
        val raw = prefs.getString("projects_json", "[]") ?: "[]"
        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun loadActiveProjectIntoUi() {
        val arr = getSavedProjects()
        var found: JSONObject? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("projectId") == activeProjectId) {
                found = obj
                break
            }
        }
        if (found == null && arr.length() > 0) {
            found = arr.optJSONObject(0)
            activeProjectId = found?.optString("projectId") ?: ""
        }
        if (found != null) {
            activeClientName = found.optString("clientName", activeProjectId).ifBlank { activeProjectId }
            activeDbUrl = found.optString("dbUrl", "").trimEnd('/')
            activeApiKey = found.optString("apiKey", "")
            activeWebClientId = found.optString("webClientId", "").ifBlank { prefs.getString("default_web_client_id", "") ?: "" }
            activeAdminEmail = found.optString("adminEmail", "")
            b.etDbSecret.setText(found.optString("dbSecret", ""))
            b.tvActiveProject.text = "العميل النشط: $activeClientName ($activeProjectId)"
        } else {
            activeClientName = ""
            activeProjectId = ""
            activeDbUrl = ""
            activeApiKey = ""
            activeWebClientId = prefs.getString("default_web_client_id", "") ?: ""
            activeAdminEmail = ""
            b.etDbSecret.setText("")
            b.tvActiveProject.text = "لم يتم إضافة عميل بعد — أضف أول عميل بالأسفل"
        }
        b.etClientName.setText(activeClientName)
        b.etProjectId.setText(activeProjectId)
        b.etDbUrl.setText(activeDbUrl)
        b.etApiKey.setText(activeApiKey)
        b.etWebClientId.setText(activeWebClientId)
        b.etAdminEmail.setText(activeAdminEmail)
        renderSavedProjectsList()
        updateChecklistUi()
    }

    private fun renderSavedProjectsList() {
        b.llSavedProjects.removeAllViews()
        val arr = getSavedProjects()
        if (arr.length() == 0) {
            val emptyTv = TextView(this).apply {
                text = "لا توجد مشاريع عملاء محفوظة حالياً. أدخل بيانات العميل بالأسفل واضغط «حفظ العميل»."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                textSize = 12f
                setPadding(8, 8, 8, 8)
            }
            b.llSavedProjects.addView(emptyTv)
            return
        }
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val pid = obj.optString("projectId")
            val cname = obj.optString("clientName", pid).ifBlank { pid }
            val isCurrent = pid == activeProjectId

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isCurrent) R.drawable.bg_pill_gold else R.drawable.bg_input)
                setPadding(22, 16, 22, 16)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            val tv = TextView(this).apply {
                text = if (isCurrent) "● $cname ($pid) — نشط" else "$cname ($pid)"
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isCurrent) R.color.gold_soft else R.color.text_light
                    )
                )
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btnDel = TextView(this).apply {
                text = "حذف"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.rose_alert))
                textSize = 11f
                setPadding(16, 6, 10, 6)
                setOnClickListener { deleteClientProject(pid, cname) }
            }
            row.addView(tv)
            row.addView(btnDel)
            row.setOnClickListener {
                activeProjectId = pid
                adminIdToken = ""
                adminRefreshToken = ""
                tokenExpiresAt = 0L
                lastSecurityOk = null
                lastAnonOk = null
                if (googleOAuthToken.isNotBlank()) {
                    updateAuthBadge(true, "متصل بقوقل (صلاحيات كاملة)")
                } else {
                    updateAuthBadge(false, "غير متصل")
                }
                prefs.edit().putString("active_project_id", pid).apply()
                loadActiveProjectIntoUi()
                b.etRulesJson.setText(buildSecureRulesTemplate(activeAdminEmail))
                toast("تم التبديل إلى $cname")
            }
            b.llSavedProjects.addView(row)
        }
    }

    private fun deleteClientProject(pid: String, cname: String) {
        AlertDialog.Builder(this)
            .setTitle("حذف مشروع عميل")
            .setMessage("هل تريد إزالة «$cname» من القائمة المحفوظة؟ (لن تُحذف البيانات من Firebase)")
            .setPositiveButton("حذف") { _, _ ->
                val arr = getSavedProjects()
                val nextArr = JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("projectId") != pid) nextArr.put(o)
                }
                prefs.edit().putString("projects_json", nextArr.toString()).apply()
                if (activeProjectId == pid) {
                    activeProjectId = if (nextArr.length() > 0) {
                        nextArr.optJSONObject(0)?.optString("projectId") ?: ""
                    } else ""
                    prefs.edit().putString("active_project_id", activeProjectId).apply()
                }
                loadActiveProjectIntoUi()
                toast("تم حذف $cname من القائمة")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun setupTabs() {
        b.tabAi.setOnClickListener { switchTab(0) }
        b.tabProject.setOnClickListener { switchTab(1) }
        b.tabData.setOnClickListener { switchTab(2) }
        b.tabRules.setOnClickListener { switchTab(3) }
        b.tabAudit.setOnClickListener { switchTab(4) }
        b.tabLinks.setOnClickListener { switchTab(5) }
    }

    private fun switchTab(idx: Int) {
        val sections = listOf(b.secAi, b.secProject, b.secData, b.secRules, b.secAudit, b.secLinks)
        val tabs = listOf(b.tabAi, b.tabProject, b.tabData, b.tabRules, b.tabAudit, b.tabLinks)
        sections.forEachIndexed { i, v -> v.visibility = if (i == idx) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { i, tv ->
            val selected = i == idx
            tv.setBackgroundResource(
                when {
                    selected && i == 0 -> R.drawable.bg_pill_emerald
                    selected -> R.drawable.bg_pill_gold
                    else -> R.drawable.bg_pill_dark
                }
            )
            tv.setTextColor(
                ContextCompat.getColor(
                    this,
                    when {
                        selected && i == 0 -> R.color.emerald_accent
                        selected -> R.color.gold_soft
                        else -> R.color.text_light
                    }
                )
            )
        }
        val hasDb = b.etDbUrl.text.toString().trim().isNotBlank()
        if (hasDb && idx == 2 && lastLoadedJson.isBlank()) {
            loadDataPath(lastLoadedPath)
        } else if (hasDb && idx == 4 && lastSecurityOk == null) {
            runFullAudit()
        }
    }

    private fun setupAiTab() {
        appendAiBubble(
            "مرحباً! أنا المساعد الذكي داخل «أدوات» وأعمل مباشرة بدون أي مفتاح API.\n" +
                "اكتب لي ما تريد بالعربية (مثل: «تهيئة المشروع»، «أنشئ مشروع متجر»، «افحص الأمان»، «عميل جديد»، أو اكتب معرف المشروع مثل studio-wu6gy) وسأنفذه فوراً.",
            isUser = false
        )

        b.btnGeminiApiKey.setOnClickListener {
            b.llAiChatMessages.removeAllViews()
            appendAiBubble(
                "تم مسح المحادثة. اكتب أي أمر أو اختر من الأزرار السريعة أعلاه للتنفيذ الفوري بدون مفتاح.",
                isUser = false
            )
        }

        b.chipGemCreateStore.setOnClickListener { sendGeminiChat("أنشئ مشروع متجر إلكتروني متكامل") }
        b.chipGemAudit.setOnClickListener { sendGeminiChat("افحص أمان وحجم قاعدة البيانات الآن") }
        b.chipGemFetchData.setOnClickListener { sendGeminiChat("اجلب البيانات الحالية واعرضها") }
        b.chipGemSecureRules.setOnClickListener { sendGeminiChat("أمّن قواعد قاعدة البيانات وانشرها") }
        b.chipGemDownloadJson.setOnClickListener { sendGeminiChat("نزّل ملف google-services.json") }

        b.btnAiSend.setOnClickListener {
            val msg = b.etAiChatInput.text.toString().trim()
            if (msg.isBlank()) return@setOnClickListener
            b.etAiChatInput.setText("")
            sendGeminiChat(msg)
        }
    }

    private fun appendAiBubble(text: String, isUser: Boolean, actionLabel: String = "", onAction: (() -> Unit)? = null) {
        val tv = TextView(this).apply {
            this.text = if (isUser) text else "✨ $text"
            setBackgroundResource(if (isUser) R.drawable.bg_pill_gold else R.drawable.bg_card)
            setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isUser) R.color.gold_soft else R.color.text_light
                )
            )
            textSize = 12.5f
            setPadding(24, 16, 24, 16)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 12
                if (isUser) marginStart = 48 else marginEnd = 24
            }
            layoutParams = lp
        }
        b.llAiChatMessages.addView(tv)
        if (actionLabel.isNotBlank() && onAction != null) {
            val btn = TextView(this).apply {
                this.text = actionLabel
                setBackgroundResource(R.drawable.bg_pill_emerald)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.emerald_accent))
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(24, 12, 24, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 14 }
                setOnClickListener { onAction() }
            }
            b.llAiChatMessages.addView(btn)
        }
        b.svAiChat.post { b.svAiChat.fullScroll(View.FOCUS_DOWN) }
    }

    private fun sendGeminiChat(msg: String) {
        appendAiBubble(msg, isUser = true)
        val lower = msg.lowercase(Locale.ROOT).trim()
        val existingInput = b.etAiExistingProject.text.toString().trim()
        val existingPid = if (existingInput.isNotBlank()) extractProjectIdFromAnyInput(existingInput) else ""
        val msgPid = extractProjectIdFromAnyInput(msg)
        val looksLikeProjectId = Regex("^[a-z0-9-]{6,35}$").matches(lower)

        when {
            lower.contains("google-services") || lower.contains("ملف قوقل") || lower.contains("نزّل") || lower.contains("نزل") || lower.contains("تحميل") -> {
                val pid = existingPid.ifBlank { currentProjectId() }
                if (pid.isBlank()) {
                    appendAiBubble("اختر مشروعاً أولاً أو اطلب مني إنشاء مشروع جديد.", isUser = false, actionLabel = "📁 فتح تبويب المشروع") {
                        switchTab(1)
                    }
                } else {
                    appendAiBubble("جاري تنزيل ملف google-services.json لمشروع $pid...", isUser = false)
                    downloadGoogleServicesJson(pid)
                }
            }
            lower.contains("ملف جديد") || lower.contains("عميل جديد") || lower.contains("اضافة عميل") || lower.contains("إضافة عميل") || lower.contains("ملف شخصي") -> {
                switchTab(1)
                b.btnNewProject.performClick()
                appendAiBubble("فتحت لك نموذج إنشاء ملف عميل/مشروع جديد في تبويب المشروع. اكتب الاسم واضغط حفظ.", isUser = false)
            }
            lower.contains("أنشئ") || lower.contains("انشئ") || lower.contains("سوي") || lower.contains("اعمل") || lower.contains("مشروع جديد") || lower.contains("اصنع") -> {
                if (googleOAuthToken.isBlank()) {
                    appendAiBubble("تحتاج أولاً لتسجيل الدخول بحساب قوقل لمنحي صلاحية إنشاء المشروع:", isUser = false, actionLabel = "🔑 دخول بحساب قوقل") {
                        b.btnGoogleLogin.performClick()
                    }
                } else {
                    appendAiBubble("حاضر! سأبدأ الآن بإنشاء المشروع وتجهيز قاعدة البيانات والجداول والقواعد الآمنة...", isUser = false)
                    runAiCreateAndProvision(existingPid, msg, true)
                }
            }
            lower.contains("تهيئة") || lower.contains("جود كارد") || lower.contains("هيكلة") || lower.contains("ربط") || lower.contains("تجهيز") || lower.contains("مدير") || lower.contains("ادمن") || lower.contains("أدمن") -> {
                val targetPid = existingPid.ifBlank { currentProjectId() }
                if (targetPid.isBlank()) {
                    appendAiBubble("اختر مشروعاً أولاً أو اكتب معرف المشروع (مثل studio-wu6gy) وسأربطه وأهيّئه فوراً.", isUser = false, actionLabel = "📁 فتح تبويب المشروع") {
                        switchTab(1)
                    }
                } else {
                    appendAiBubble("جاري تشغيل التهيئة الشاملة لمشروع $targetPid (القاعدة + المصادقة + المدير + القواعد)...", isUser = false)
                    quickInitClientDatabase()
                }
            }
            lower.contains("قواعد") || lower.contains("أمّن") || lower.contains("امن") || lower.contains("حماية") || lower.contains("rules") -> {
                if (b.etDbUrl.text.toString().trim().isBlank()) {
                    appendAiBubble("اختر مشروعاً أولاً لتأمين قواعده.", isUser = false, actionLabel = "📁 اختيار مشروع") {
                        switchTab(1)
                    }
                } else {
                    appendAiBubble("سأفتح لك تأمين القواعد لنشرها بضغطة واحدة:", isUser = false)
                    quickFixSecurityRules()
                }
            }
            lower.contains("افحص") || lower.contains("فحص") || lower.contains("حجم") || lower.contains("أمان") || lower.contains("امان") || lower.contains("تدقيق") -> {
                if (b.etDbUrl.text.toString().trim().isBlank()) {
                    appendAiBubble("لا يوجد مشروع نشط حالياً. يمكنك جلب مشاريعك أو إنشاء مشروع جديد.", isUser = false, actionLabel = "☁️ جلب مشاريعي") {
                        b.btnFetchMyProjects.performClick()
                    }
                } else {
                    appendAiBubble("جاري فحص أمان قاعدة البيانات وحساب الحجم...", isUser = false, actionLabel = "📊 عرض تبويب الفحص") {
                        switchTab(4)
                    }
                    runFullAudit()
                }
            }
            lower.contains("اجلب") || lower.contains("جلب") || lower.contains("بيانات") || lower.contains("عرض") || lower.contains("جداول") -> {
                if (b.etDbUrl.text.toString().trim().isBlank()) {
                    appendAiBubble("أدخل أو اختر مشروعاً أولاً لعرض بياناته.", isUser = false, actionLabel = "📁 فتح تبويب المشروع") {
                        switchTab(1)
                    }
                } else {
                    appendAiBubble("جاري جلب البيانات من قاعدة البيانات...", isUser = false, actionLabel = "🗂️ فتح مستعرض البيانات") {
                        switchTab(2)
                    }
                    loadDataPath("/")
                }
            }
            lower.contains("قوقل") || lower.contains("جوجل") || lower.contains("دخول") || lower.contains("تبديل") || lower.contains("بريد") -> {
                appendAiBubble("سأفتح لك نافذة اختيار حساب قوقل (تستطيع اختيار أي بريد):", isUser = false, actionLabel = "🔑 اختيار حساب قوقل") {
                    b.btnGoogleLogin.performClick()
                }
            }
            lower.contains("حالة") || lower.contains("ملخص") || lower.contains("معلومات") || lower.contains("وضع") -> {
                val pid = currentProjectId().ifBlank { "غير محدد" }
                val db = b.etDbUrl.text.toString().trim().ifBlank { "غير محدد" }
                val admin = b.etAdminEmail.text.toString().trim().ifBlank { "غير محدد" }
                val oauth = if (googleOAuthToken.isNotBlank()) "متصل ✅" else "غير متصل ⚠️"
                appendAiBubble(
                    "ملخص الحالة الحالية:\n" +
                        "• المشروع النشط: ${activeClientName.ifBlank { "بدون اسم" }} ($pid)\n" +
                        "• رابط القاعدة: $db\n" +
                        "• بريد المدير: $admin\n" +
                        "• اتصال قوقل: $oauth",
                    isUser = false,
                    actionLabel = "🚀 تهيئة المشروع الآن"
                ) {
                    quickInitClientDatabase()
                }
            }
            looksLikeProjectId && msgPid.isNotBlank() -> {
                b.etAiExistingProject.setText(msgPid)
                if (googleOAuthToken.isNotBlank()) {
                    appendAiBubble("تم تحديد المعرف $msgPid. جاري جلب تفاصيله وربطه مباشرة...", isUser = false)
                    autoFillProjectDetails(msgPid, msgPid, "")
                } else {
                    appendAiBubble("تم وضع المعرف $msgPid في الحقل. سجّل الدخول بحساب قوقل لتهيئته أو جلب مفاتيحه تلقائياً:", isUser = false, actionLabel = "🔑 دخول بحساب قوقل") {
                        b.btnGoogleLogin.performClick()
                    }
                }
            }
            else -> {
                appendAiBubble(
                    "أنا أعمل مباشرة بدون الحاجة لأي مفتاح! يمكنك كتابة:\n" +
                        "• «تهيئة المشروع» لإنشاء القاعدة + تفعيل المصادقة + إضافة المدير + نشر القواعد.\n" +
                        "• «عميل جديد» لفتح ملف مشروع جديد فوراً.\n" +
                        "• «أنشئ مشروع متجر» لإنشاء مشروع Firebase جديد بالكامل.\n" +
                        "• «افحص الأمان» أو «اجلب البيانات» أو «نزّل ملف قوقل» أو «حالة».",
                    isUser = false,
                    actionLabel = "🚀 تهيئة المشروع النشط"
                ) {
                    quickInitClientDatabase()
                }
            }
        }
    }

    private fun updateAiLiveSteps(step: Int) {
        val msg = when (step) {
            1 -> "⏳ 1/4: تم إنشاء مشروع Google Cloud وربطه بـ Firebase..."
            2 -> "⏳ 2/4: تم تجهيز قاعدة البيانات ومفاتيح الويب..."
            3 -> "⏳ 3/4: تم إنشاء الجداول وبذر البيانات الأولية..."
            4 -> "✅ 4/4: اكتمل كل شيء! تم نشر القواعد الآمنة وجلب البيانات."
            else -> return
        }
        appendAiBubble(msg, isUser = false)
    }

    private fun setupProjectTab() {
        b.etDbUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val url = s?.toString()?.trim() ?: ""
                val extracted = extractProjectIdFromDbUrl(url)
                if (extracted.isNotBlank()) {
                    b.etProjectId.setText(extracted)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        b.btnNewProject.setOnClickListener {
            activeClientName = ""
            activeProjectId = ""
            activeDbUrl = ""
            b.etClientName.setText("")
            b.etProjectId.setText("")
            b.etDbUrl.setText("")
            b.etApiKey.setText("")
            b.etWebClientId.setText(prefs.getString("default_web_client_id", "") ?: "")
            b.etAdminEmail.setText("")
            b.etAdminPassword.setText("")
            b.etDbSecret.setText("")
            toast("تم تجهيز ملف جديد — أدخل اسم العميل أو معرف المشروع ثم اضغط حفظ")
        }

        b.btnSaveProject.setOnClickListener {
            saveCurrentProjectFromForm(true)
        }

        b.btnAdminLogin.setOnClickListener {
            val email = b.etAdminEmail.text.toString().trim()
            val pass = b.etAdminPassword.text.toString()
            val key = b.etApiKey.text.toString().trim()
            if (email.isBlank() || pass.isBlank() || key.isBlank()) {
                toast("أدخل Web API Key وبريد المدير وكلمة المرور")
                return@setOnClickListener
            }
            activeApiKey = key
            activeAdminEmail = email
            lifecycleScope.launch {
                val (ok, msg) = signInAdmin(email, pass, key)
                toast(msg)
                if (ok) {
                    updateAuthBadge(true, "متصل كمدير")
                    updateChecklistUi()
                }
            }
        }

        b.btnImportGoogleServices.setOnClickListener {
            importGoogleServicesLauncher.launch(arrayOf("application/json", "*/*"))
        }

        b.btnAutoWebClientId.setOnClickListener {
            autoFetchWebClientId()
        }

        b.btnGoogleLogin.setOnClickListener {
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .build()
            val client = GoogleSignIn.getClient(this, gso)
            client.signOut().addOnCompleteListener {
                googleSignInLauncher.launch(client.signInIntent)
            }
        }

        b.btnFetchMyProjects.setOnClickListener {
            if (googleOAuthToken.isBlank()) {
                toast("سجّل الدخول بصلاحيات قوقل أولاً")
                b.btnGoogleLogin.performClick()
            } else {
                fetchAndPickUserFirebaseProject()
            }
        }

        b.btnQuickInitDb.setOnClickListener { quickInitClientDatabase() }

        b.btnTestAnon.setOnClickListener {
            val key = b.etApiKey.text.toString().trim()
            if (key.isBlank()) {
                toast("أدخل Web API Key أولاً")
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val (ok, msg) = testAnonymousAuth(key)
                lastAnonOk = ok
                updateChecklistUi()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (ok) "المصادقة المجهولة مفعّلة" else "تنبيه المصادقة")
                    .setMessage(msg)
                    .setPositiveButton("حسناً", null)
                    .show()
            }
        }

        b.btnDownloadGoogleServices.setOnClickListener {
            downloadGoogleServicesJson(currentProjectId())
        }

        b.btnShareClientSummary.setOnClickListener {
            if (currentProjectId().isBlank()) {
                toast("أضف مشروع عميل أولاً")
                return@setOnClickListener
            }
            val secTxt = when (lastSecurityOk) {
                true -> "آمنة ومقفلة (401)"
                false -> "مفتوحة للعامة (تحتاج نشر قواعد)"
                null -> "لم يُفحص بعد"
            }
            val summary = "ملخص مشروع العميل: ${activeClientName.ifBlank { currentProjectId() }}\n" +
                "• Project ID: ${currentProjectId()}\n" +
                "• Database URL: ${b.etDbUrl.text.toString().trim()}\n" +
                "• Admin Email: ${b.etAdminEmail.text.toString().trim()}\n" +
                "• حالة الأمان: $secTxt\n" +
                "• رابط القواعد: https://console.firebase.google.com/project/${currentProjectId()}/database/rules"
            copyToClipboard("ملخص العميل", summary)
            toast("تم نسخ ملخص العميل للحافظة")
        }
    }

    private fun quickInitClientDatabase() {
        val pid = currentProjectId()
        if (pid.isBlank()) {
            toast("اختر أو أدخل معرف المشروع (Project ID) أولاً")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("التهيئة الشاملة للمشروع (بدون متصفح)")
            .setMessage("سيتم تلقائياً لأي مشروع «${activeClientName.ifBlank { pid }}»:\n1) تفعيل Realtime Database\n2) تفعيل المصادقة (Email/Password + Anonymous)\n3) إنشاء حساب المدير (إن أدخلت البريد وكلمة السر)\n4) بذر الجداول المناسبة ونشر قواعد الأمان.")
            .setPositiveButton("تهيئة كاملة الآن") { _, _ ->
                lifecycleScope.launch {
                    updateAiLiveSteps(1)
                    val oauthTok = googleOAuthToken
                    if (oauthTok.isNotBlank()) {
                        // 1) التأكد من وجود Realtime Database
                        var dbUrl = b.etDbUrl.text.toString().trim()
                        if (dbUrl.isBlank()) {
                            val (dbCode, dbBody) = googleGet("https://firebasedatabase.googleapis.com/v1beta/projects/$pid/locations/-/instances")
                            if (dbCode in 200..299) {
                                val insts = try { JSONObject(dbBody).optJSONArray("instances") } catch (_: Exception) { null }
                                if (insts != null && insts.length() > 0) {
                                    dbUrl = insts.optJSONObject(0)?.optString("databaseUrl", "") ?: ""
                                }
                            }
                            if (dbUrl.isBlank()) {
                                val createDbUrl = "https://firebasedatabase.googleapis.com/v1beta/projects/$pid/locations/us-central1/instances?databaseId=${pid}-default-rtdb"
                                val (cCode, cBody) = googlePost(createDbUrl, "{\"type\":\"DEFAULT_DATABASE\"}")
                                if (cCode in 200..299) {
                                    dbUrl = try { JSONObject(cBody).optString("databaseUrl", "") } catch (_: Exception) { "" }
                                }
                                if (dbUrl.isBlank()) dbUrl = "https://${pid}-default-rtdb.firebaseio.com"
                            }
                            b.etDbUrl.setText(dbUrl)
                            activeDbUrl = dbUrl.trimEnd('/')
                        }

                        // 2) تفعيل طرق الدخول (Email/Password + Anonymous)
                        try {
                            val authCfgPayload = JSONObject().apply {
                                put("signIn", JSONObject().apply {
                                    put("email", JSONObject().apply {
                                        put("enabled", true)
                                        put("passwordRequired", true)
                                    })
                                    put("anonymous", JSONObject().apply {
                                        put("enabled", true)
                                    })
                                })
                            }.toString()
                            googlePatch(
                                "https://identitytoolkit.googleapis.com/admin/v2/projects/$pid/config?updateMask=signIn.email.enabled,signIn.email.passwordRequired,signIn.anonymous.enabled",
                                authCfgPayload
                            )
                        } catch (_: Exception) {}

                        // 3) إنشاء حساب المدير تلقائياً
                        val admEmail = b.etAdminEmail.text.toString().trim().ifBlank { activeAdminEmail }
                        val admPass = b.etAdminPassword.text.toString()
                        if (admEmail.contains("@") && admPass.length >= 6) {
                            try {
                                val accPayload = JSONObject().apply {
                                    put("email", admEmail)
                                    put("password", admPass)
                                    put("emailVerified", true)
                                }.toString()
                                googlePost("https://identitytoolkit.googleapis.com/v1/projects/$pid/accounts", accPayload)
                            } catch (_: Exception) {}
                        }
                    }

                    updateAiLiveSteps(2)
                    val tok = oauthTok.ifBlank { ensureFreshToken() }
                    if (tok.isBlank()) {
                        toast("سجّل الدخول بحساب قوقل أولاً لإتمام التهيئة بدون متصفح")
                        return@launch
                    }

                    // 4) بذر القاعدة بهيكلة جود كارد الكاملة
                    val seedJson = buildAiSeedJson(pid, activeClientName.ifBlank { "جود كارد" })
                    val (seedCode, seedResp) = fbRequest(".json", "PATCH", seedJson.toString(), tok)

                    // 5) نشر قواعد الأمان الدقيقة
                    updateAiLiveSteps(3)
                    val admEmail = b.etAdminEmail.text.toString().trim().ifBlank { activeAdminEmail }
                    val rulesText = buildSecureRulesTemplate(admEmail)
                    val (rCode, _) = fbRequest(".settings/rules.json", "PUT", rulesText, tok)
                    if (rCode in 200..299) {
                        b.etRulesJson.setText(rulesText)
                        lastSecurityOk = true
                    }
                    updateAiLiveSteps(4)
                    if (seedCode in 200..299 && rCode in 200..299) {
                        saveCurrentProjectFromForm(false)
                        toast("✅ تمت تهيئة المشروع والمصادقة والقواعد بالكامل بدون متصفح!")
                    } else {
                        toast("⚠️ حالة البذر ($seedCode) | القواعد ($rCode): ${seedResp.take(60)}")
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun importGoogleServicesJson(uri: Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            val root = JSONObject(raw)
            val pInfo = root.optJSONObject("project_info")
            val pid = pInfo?.optString("project_id", "") ?: ""
            val dbUrl = pInfo?.optString("firebase_url", "") ?: ""

            var apiKey = ""
            var webClientId = ""
            val clients = root.optJSONArray("client")
            if (clients != null && clients.length() > 0) {
                val c0 = clients.optJSONObject(0)
                val apiKeys = c0?.optJSONArray("api_key")
                if (apiKeys != null && apiKeys.length() > 0) {
                    apiKey = apiKeys.optJSONObject(0)?.optString("current_key", "") ?: ""
                }
                val oauthList = c0?.optJSONArray("oauth_client")
                if (oauthList != null) {
                    for (i in 0 until oauthList.length()) {
                        val oc = oauthList.optJSONObject(i) ?: continue
                        if (oc.optInt("client_type") == 3) {
                            webClientId = oc.optString("client_id", "")
                            break
                        }
                    }
                }
            }

            if (dbUrl.isNotBlank()) b.etDbUrl.setText(dbUrl)
            if (pid.isNotBlank()) {
                updateAiLiveSteps(1)
            b.etProjectId.setText(pid)
                if (b.etClientName.text.toString().trim().isBlank()) {
                    b.etClientName.setText(pid)
                }
            }
            if (apiKey.isNotBlank()) b.etApiKey.setText(apiKey)
            if (webClientId.isNotBlank()) {
                b.etWebClientId.setText(webClientId)
                prefs.edit().putString("default_web_client_id", webClientId).apply()
                toast("تم استيراد جميع البيانات بما فيها Web Client ID بنجاح!")
            } else {
                toast("تم استيراد بيانات المشروع، لكن Web Client ID غير موجود بالملف (فعّل Google ثم أعد تنزيل الملف)")
            }
        } catch (e: Exception) {
            toast("تعذر قراءة ملف google-services.json: ${e.message}")
        }
    }

    private fun autoFetchWebClientId() {
        val dbUrl = b.etDbUrl.text.toString().trim()
        val savedDefault = prefs.getString("default_web_client_id", "") ?: ""
        if (dbUrl.isNotBlank()) {
            lifecycleScope.launch {
                val tok = ensureFreshToken()
                val (code, body) = fbRequest("system_config/web_client_id.json", "GET", null, tok)
                val remoteVal = body.trim().trim('"')
                if (code in 200..299 && remoteVal.isNotBlank() && remoteVal != "null" && remoteVal.endsWith(".apps.googleusercontent.com")) {
                    b.etWebClientId.setText(remoteVal)
                    prefs.edit().putString("default_web_client_id", remoteVal).apply()
                    toast("تم جلب Web Client ID من قاعدة بيانات العميل")
                    return@launch
                }
                if (savedDefault.isNotBlank()) {
                    b.etWebClientId.setText(savedDefault)
                    toast("تمت التعبئة بالمعرّف الافتراضي المحفوظ")
                } else {
                    val pid = currentProjectId().ifBlank { "_" }
                    toast("لم يُحفظ Web Client ID بعد — افتح Sign-in method لنسخه مرة واحدة أو استورد google-services.json")
                    openUrl("https://console.firebase.google.com/project/$pid/authentication/providers")
                }
            }
        } else if (savedDefault.isNotBlank()) {
            b.etWebClientId.setText(savedDefault)
            toast("تمت التعبئة بالمعرّف الافتراضي المحفوظ")
        } else {
            val pid = currentProjectId().ifBlank { "_" }
            toast("افتح Sign-in method لنسخ Web Client ID مرة واحدة أو استورد google-services.json")
            openUrl("https://console.firebase.google.com/project/$pid/authentication/providers")
        }
    }


    private fun silentGoogleReconnect() {
        val last = GoogleSignIn.getLastSignedInAccount(this) ?: return
        val email = last.email ?: ""
        val acc = last.account ?: if (email.isNotBlank()) Account(email, "com.google") else return
        googleAccount = acc
        lifecycleScope.launch {
            try {
                val token = withContext(Dispatchers.IO) {
                    GoogleAuthUtil.getToken(this@MainActivity, acc, oauthScopes)
                }
                googleOAuthToken = token
                if (email.isNotBlank() && activeAdminEmail.isBlank()) {
                    activeAdminEmail = email
                    b.etAdminEmail.setText(email)
                }
                updateAuthBadge(true, "متصل بقوقل (صلاحيات كاملة)")
                updateChecklistUi()
            } catch (_: Exception) {
            }
        }
    }

    private fun saveCurrentProjectFromForm(showToast: Boolean) {
        var url = b.etDbUrl.text.toString().trim().trimEnd('/')
        var pid = b.etProjectId.text.toString().trim()
        val rawCname = b.etClientName.text.toString().trim()
        if (pid.isBlank() && url.isNotBlank()) {
            pid = extractProjectIdFromDbUrl(url)
            b.etProjectId.setText(pid)
        }
        if (pid.isBlank() && rawCname.isNotBlank()) {
            val slug = rawCname.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-')
            pid = if (slug.length >= 3) "proj-$slug" else "proj-${(1000..9999).random()}"
            b.etProjectId.setText(pid)
        }
        if (url.isBlank() && pid.isNotBlank()) {
            url = "https://${pid}-default-rtdb.firebaseio.com"
            b.etDbUrl.setText(url)
        }
        val cname = rawCname.ifBlank { pid }
        val key = b.etApiKey.text.toString().trim()
        val webCid = b.etWebClientId.text.toString().trim()
        val email = b.etAdminEmail.text.toString().trim()
        val secret = b.etDbSecret.text.toString().trim()
        if (pid.isBlank() || url.isBlank()) {
            if (showToast) toast("يرجى إدخال اسم العميل أو معرف المشروع على الأقل")
            return
        }
        activeClientName = cname
        activeProjectId = pid
        activeDbUrl = url
        activeApiKey = key
        activeWebClientId = webCid
        activeAdminEmail = email

        val arr = getSavedProjects()
        val newArr = JSONArray()
        var updated = false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("projectId") == pid) {
                obj.put("clientName", cname)
                obj.put("dbUrl", url)
                obj.put("apiKey", key)
                obj.put("webClientId", webCid)
                obj.put("adminEmail", email)
                obj.put("dbSecret", secret)
                updated = true
            }
            newArr.put(obj)
        }
        if (!updated) {
            newArr.put(JSONObject().apply {
                put("clientName", cname)
                put("projectId", pid)
                put("dbUrl", url)
                put("apiKey", key)
                put("webClientId", webCid)
                put("adminEmail", email)
                put("dbSecret", secret)
            })
        }
        val ed = prefs.edit()
            .putString("projects_json", newArr.toString())
            .putString("active_project_id", pid)
        if (webCid.isNotBlank()) {
            ed.putString("default_web_client_id", webCid)
        }
        ed.apply()
        b.tvActiveProject.text = "العميل النشط: $cname ($pid)"
        b.etRulesJson.setText(buildSecureRulesTemplate(activeAdminEmail))
        renderSavedProjectsList()
        updateChecklistUi()
        if (showToast) toast("تم حفظ مشروع «$cname»")
    }

    private fun fetchGoogleOAuthTokenAndProjects(acc: Account, email: String) {
        lifecycleScope.launch {
            try {
                val token = withContext(Dispatchers.IO) {
                    GoogleAuthUtil.getToken(this@MainActivity, acc, oauthScopes)
                }
                googleOAuthToken = token
                if (email.isNotBlank()) {
                    activeAdminEmail = email
                    b.etAdminEmail.setText(email)
                }
                b.etRulesJson.setText(buildSecureRulesTemplate(activeAdminEmail))
                updateAuthBadge(true, "متصل بقوقل (صلاحيات كاملة)")
                updateChecklistUi()
                toast("تم تسجيل الدخول بصلاحيات قوقل بنجاح")
                fetchAndPickUserFirebaseProject()
            } catch (e: UserRecoverableAuthException) {
                e.intent?.let { googleConsentLauncher.launch(it) }
            } catch (e: Exception) {
                toast("تعذر الحصول على صلاحية قوقل: ${e.message}")
            }
        }
    }

    private fun fetchAndPickUserFirebaseProject() {
        toast("جاري جلب مشاريع Firebase من حسابك...")
        lifecycleScope.launch {
            val (code, body) = googleGet("https://firebase.googleapis.com/v1beta1/projects")
            if (code !in 200..299) {
                toast("تعذر جلب المشاريع ($code): تأكد من تفعيل Firebase Management API أو إنشاء مشروع أولاً")
                return@launch
            }
            val arr = try {
                JSONObject(body).optJSONArray("results") ?: JSONArray()
            } catch (_: Exception) {
                JSONArray()
            }
            if (arr.length() == 0) {
                toast("لا توجد مشاريع Firebase في هذا الحساب")
                return@launch
            }
            val labels = Array(arr.length()) { i ->
                val obj = arr.optJSONObject(i)
                val name = obj?.optString("displayName", "") ?: ""
                val pid = obj?.optString("projectId", "") ?: ""
                if (name.isNotBlank() && name != pid) "$name ($pid)" else pid
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("اختر مشروع Firebase من حسابك")
                .setItems(labels) { _, idx ->
                    val chosen = arr.optJSONObject(idx) ?: return@setItems
                    val pid = chosen.optString("projectId", "")
                    val dname = chosen.optString("displayName", pid).ifBlank { pid }
                    val rtdbName = chosen.optJSONObject("resources")?.optString("realtimeDatabaseInstance", "") ?: ""
                    autoFillProjectDetails(pid, dname, rtdbName)
                }
                .setNegativeButton("إغلاق", null)
                .show()
        }
    }

    private fun autoFillProjectDetails(pid: String, displayName: String, rtdbInstanceHint: String) {
        b.etClientName.setText(displayName)
        b.etProjectId.setText(pid)
        if (rtdbInstanceHint.isNotBlank()) {
            b.etDbUrl.setText("https://$rtdbInstanceHint.firebaseio.com")
        }
        toast("جاري جلب رابط القاعدة ومفاتيح المشروع...")
        lifecycleScope.launch {
            val (dbCode, dbBody) = googleGet("https://firebasedatabase.googleapis.com/v1beta/projects/$pid/locations/-/instances")
            if (dbCode in 200..299) {
                val instances = try { JSONObject(dbBody).optJSONArray("instances") } catch (_: Exception) { null }
                if (instances != null && instances.length() > 0) {
                    val dbUrl = instances.optJSONObject(0)?.optString("databaseUrl", "") ?: ""
                    if (dbUrl.isNotBlank()) b.etDbUrl.setText(dbUrl)
                }
            }

            val (appsCode, appsBody) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/webApps")
            if (appsCode in 200..299) {
                val apps = try { JSONObject(appsBody).optJSONArray("apps") } catch (_: Exception) { null }
                if (apps != null && apps.length() > 0) {
                    val appId = apps.optJSONObject(0)?.optString("appId", "") ?: ""
                    if (appId.isNotBlank()) {
                        val (cfgCode, cfgBody) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/webApps/$appId/config")
                        if (cfgCode in 200..299) {
                            val apiKey = try { JSONObject(cfgBody).optString("apiKey", "") } catch (_: Exception) { "" }
                            if (apiKey.isNotBlank()) b.etApiKey.setText(apiKey)
                        }
                    }
                }
            }

            val (idpCode, idpBody) = googleGet("https://identitytoolkit.googleapis.com/admin/v2/projects/$pid/defaultSupportedIdpConfigs/google.com")
            if (idpCode in 200..299) {
                val cid = try { JSONObject(idpBody).optString("clientId", "") } catch (_: Exception) { "" }
                if (cid.isNotBlank()) {
                    b.etWebClientId.setText(cid)
                    prefs.edit().putString("default_web_client_id", cid).apply()
                }
            }

            if (b.etDbUrl.text.toString().trim().isNotBlank()) {
                saveCurrentProjectFromForm(false)
                toast("تم جلب وحفظ مشروع «$displayName» تلقائياً!")
            } else {
                updateChecklistUi()
                toast("تم جلب بيانات مشروع «$displayName» (أضف رابط RTDB ثم احفظ)")
            }
        }
    }

    private suspend fun googleGet(urlStr: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Authorization", "Bearer $googleOAuthToken")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.readText() ?: ""
            code to resp
        } catch (e: Exception) {
            0 to (e.message ?: "Network error")
        }
    }

    private fun showQuickHelpDialog() {
        val msg = "دليل الاستخدام السريع:\n\n" +
            "1) اضغط «دخول بصلاحيات قوقل» لتسجيل الدخول وجلب مشاريعك تلقائياً.\n" +
            "2) اختر أي مشروع من القائمة ليُحفظ وتُملأ كل حقوله تلقائياً.\n" +
            "3) استخدم زر «الخطوة التالية» في القائمة لإتمام الفحص أو فتح البيانات بنقرة واحدة.\n" +
            "4) في تبويب «البيانات» اضغط على أي سجل لتصفحه أو تعديله، واستخدم القوالب الجاهزة عند الإضافة."
        AlertDialog.Builder(this)
            .setTitle("دليل أدوات التفاعلي (v1.5)")
            .setMessage(msg)
            .setPositiveButton("دخول بقوقل الآن") { _, _ -> b.btnGoogleLogin.performClick() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun runSmartNextStep() {
        val pid = currentProjectId()
        val linked = pid.isNotBlank() && b.etDbUrl.text.toString().trim().isNotBlank()
        val loggedIn = adminIdToken.isNotBlank() || googleOAuthToken.isNotBlank()
        when {
            !loggedIn -> b.btnGoogleLogin.performClick()
            !linked -> b.btnFetchMyProjects.performClick()
            lastSecurityOk == false -> {
                switchTab(4)
                quickFixSecurityRules()
            }
            lastSecurityOk == null -> {
                switchTab(4)
                runFullAudit()
            }
            else -> {
                switchTab(2)
                loadDataPath("/")
            }
        }
    }

    private fun quickFixSecurityRules() {
        val rulesText = buildSecureRulesTemplate(activeAdminEmail)
        val secret = b.etDbSecret.text.toString().trim().ifBlank { googleOAuthToken }
        AlertDialog.Builder(this)
            .setTitle("تأمين قاعدة البيانات")
            .setMessage("سيتم تطبيق القواعد الآمنة (منع القراءة العامة وقصر التعديل على المدير والمصادقين). هل تريد النشر الآن؟")
            .setPositiveButton("نشر وتأمين الآن") { _, _ ->
                if (secret.isBlank()) {
                    copyToClipboard("Firebase Rules", rulesText)
                    b.etRulesJson.setText(rulesText)
                    switchTab(3)
                    toast("تم نسخ القواعد الآمنة! سجّل بقوقل للنشر المباشر أو الصقها في صفحة Rules")
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    val (code, body) = fbRequest(".settings/rules.json", "PUT", rulesText, secret)
                    if (code in 200..299) {
                        b.etRulesJson.setText(rulesText)
                        toast("تم تأمين القاعدة بنجاح! جاري إعادة الفحص...")
                        runFullAudit()
                    } else {
                        toast("فشل النشر ($code): $body")
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun runAiCreateAndProvision(existingPid: String, businessType: String, publishRules: Boolean) {
        lifecycleScope.launch {
            updateAiLiveSteps(0)
            var pid = existingPid
            if (pid.isBlank()) {
                val suffix = (100000..999999).random()
                val newPid = "adawat-app-$suffix"
                toast("جاري إنشاء مشروع Google Cloud جديد ($newPid)...")
                val asciiName = businessType.replace(Regex("[^A-Za-z0-9 '!-]"), "").trim()
                val safeCloudName = if (asciiName.length >= 4) asciiName.take(28) else "Adawat App $suffix"
                val createPayload = JSONObject().apply {
                    put("projectId", newPid)
                    put("name", safeCloudName)
                }.toString()
                val (cCode, cBody) = googlePost("https://cloudresourcemanager.googleapis.com/v1/projects", createPayload)
                if (cCode !in 200..299) {
                    if (cCode == 403) {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("تفعيل إنشاء المشاريع")
                            .setMessage("لتفعيل إنشاء المشاريع الجديدة تلقائياً، فعّل Cloud Resource Manager API في مشروعك المطور مرة واحدة.")
                            .setPositiveButton("فتح صفحة التفعيل") { _, _ ->
                                openUrl("https://console.cloud.google.com/apis/library/cloudresourcemanager.googleapis.com")
                            }
                            .setNegativeButton("إغلاق", null)
                            .show()
                    } else {
                        toast("تعذر إنشاء المشروع ($cCode): $cBody")
                    }
                    return@launch
                }
                val opName = try { JSONObject(cBody).optString("name", "") } catch (_: Exception) { "" }
                if (opName.isNotBlank()) {
                    waitGoogleOperation("https://cloudresourcemanager.googleapis.com/v1/$opName")
                }

                toast("جاري ربط المشروع بـ Firebase...")
                val (fbCode, fbBody) = googlePost("https://firebase.googleapis.com/v1beta1/projects/$newPid:addFirebase", "{}")
                if (fbCode !in 200..299) {
                    toast("تعذر تفعيل Firebase على المشروع ($fbCode): $fbBody")
                    return@launch
                }
                val fbOp = try { JSONObject(fbBody).optString("name", "") } catch (_: Exception) { "" }
                if (fbOp.isNotBlank()) {
                    waitGoogleOperation("https://firebase.googleapis.com/v1beta1/$fbOp")
                }
                pid = newPid
            }

            b.etProjectId.setText(pid)
            b.etClientName.setText("$businessType ($pid)")
            toast("جاري تجهيز قاعدة البيانات والجداول لمشروع $pid...")

            var dbUrl = ""
            val (dbCode, dbBody) = googleGet("https://firebasedatabase.googleapis.com/v1beta/projects/$pid/locations/-/instances")
            if (dbCode in 200..299) {
                val instances = try { JSONObject(dbBody).optJSONArray("instances") } catch (_: Exception) { null }
                if (instances != null && instances.length() > 0) {
                    dbUrl = instances.optJSONObject(0)?.optString("databaseUrl", "") ?: ""
                }
            }
            if (dbUrl.isBlank()) {
                val createDbUrl = "https://firebasedatabase.googleapis.com/v1beta/projects/$pid/locations/us-central1/instances?databaseId=${pid}-default-rtdb"
                val (cCode, cBody) = googlePost(createDbUrl, "{\"type\":\"DEFAULT_DATABASE\"}")
                if (cCode in 200..299) {
                    dbUrl = try { JSONObject(cBody).optString("databaseUrl", "") } catch (_: Exception) { "" }
                }
                if (dbUrl.isBlank()) {
                    dbUrl = "https://${pid}-default-rtdb.firebaseio.com"
                }
            }
            b.etDbUrl.setText(dbUrl)
            activeDbUrl = dbUrl.trimEnd('/')

            var apiKey = ""
            val (appsCode, appsBody) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/webApps")
            var appId = ""
            if (appsCode in 200..299) {
                val apps = try { JSONObject(appsBody).optJSONArray("apps") } catch (_: Exception) { null }
                if (apps != null && apps.length() > 0) {
                    appId = apps.optJSONObject(0)?.optString("appId", "") ?: ""
                }
            }
            if (appId.isBlank()) {
                val (newAppCode, newAppBody) = googlePost(
                    "https://firebase.googleapis.com/v1beta1/projects/$pid/webApps",
                    "{\"displayName\":\"Adawat Web\"}"
                )
                if (newAppCode in 200..299) {
                    val appOp = try { JSONObject(newAppBody).optString("name", "") } catch (_: Exception) { "" }
                    if (appOp.isNotBlank()) {
                        waitGoogleOperation("https://firebase.googleapis.com/v1beta1/$appOp")
                    }
                    val (_, appsBody2) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/webApps")
                    val apps2 = try { JSONObject(appsBody2).optJSONArray("apps") } catch (_: Exception) { null }
                    if (apps2 != null && apps2.length() > 0) {
                        appId = apps2.optJSONObject(0)?.optString("appId", "") ?: ""
                    }
                }
            }
            if (appId.isNotBlank()) {
                val (cfgCode, cfgBody) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/webApps/$appId/config")
                if (cfgCode in 200..299) {
                    apiKey = try { JSONObject(cfgBody).optString("apiKey", "") } catch (_: Exception) { "" }
                }
            }
            if (apiKey.isNotBlank()) b.etApiKey.setText(apiKey)

            // تفعيل المصادقة (Email/Password + Anonymous) تلقائياً في المشروع
            try {
                val authCfgPayload = JSONObject().apply {
                    put("signIn", JSONObject().apply {
                        put("email", JSONObject().apply {
                            put("enabled", true)
                            put("passwordRequired", true)
                        })
                        put("anonymous", JSONObject().apply {
                            put("enabled", true)
                        })
                    })
                }.toString()
                googlePatch(
                    "https://identitytoolkit.googleapis.com/admin/v2/projects/$pid/config?updateMask=signIn.email.enabled,signIn.email.passwordRequired,signIn.anonymous.enabled",
                    authCfgPayload
                )
                val admEmail = b.etAdminEmail.text.toString().trim().ifBlank { activeAdminEmail }
                val admPass = b.etAdminPassword.text.toString()
                if (admEmail.contains("@") && admPass.length >= 6) {
                    val accPayload = JSONObject().apply {
                        put("email", admEmail)
                        put("password", admPass)
                        put("emailVerified", true)
                    }.toString()
                    googlePost("https://identitytoolkit.googleapis.com/v1/projects/$pid/accounts", accPayload)
                }
            } catch (_: Exception) {}

            val tok = ensureFreshToken()
            val seedJson = buildAiSeedJson(pid, businessType)
            val (seedCode, seedResp) = fbRequest(".json", "PATCH", seedJson.toString(), tok)
            if (seedCode !in 200..299) {
                toast("تعذر بذر البيانات ($seedCode): $seedResp")
                return@launch
            }

            updateAiLiveSteps(3)
            if (publishRules && tok.isNotBlank()) {
                val rulesText = buildSecureRulesTemplate(activeAdminEmail)
                val (rCode, _) = fbRequest(".settings/rules.json", "PUT", rulesText, tok)
                if (rCode in 200..299) {
                    b.etRulesJson.setText(rulesText)
                    lastSecurityOk = true
                }
            }

            updateAiLiveSteps(4)
            saveCurrentProjectFromForm(false)
            toast("تم إنشاء مشروع $pid وتجهيزه بالكامل! جاري عرض البيانات...")
            switchTab(2)
            b.etDbPath.setText("/")
            loadDataPath("/")
        }
    }

    private suspend fun waitGoogleOperation(opUrl: String): Boolean {
        repeat(20) {
            kotlinx.coroutines.delay(1500)
            val (code, body) = googleGet(opUrl)
            if (code in 200..299) {
                val obj = try { JSONObject(body) } catch (_: Exception) { null }
                if (obj?.optBoolean("done", false) == true) {
                    return obj.optJSONObject("error") == null
                }
            }
        }
        return false
    }

    private fun buildAiSeedJson(pid: String, businessType: String): JSONObject {
        val now = System.currentTimeMillis()
        val isJood = businessType.contains("جود") || businessType.contains("jood", ignoreCase = true) || pid.contains("jood", ignoreCase = true)
        if (isJood) {
            val sysCfg = JSONObject().apply {
                put("full_name", "SYSTEM_RATES")
                put("phone", "SYSTEM_RATES")
                put("purpose", "11000|11500|1.5|bec8a8fc1cd84c55d52e0f4532200aaf|حساب جود كارد - شام كاش|0994706046|حساب جود كارد - سيريتل كاش|0994706046|حساب جود كارد - MTN كاش|TJoodCardTRC20DepositAddress|0xJoodCardBEP20DepositAddress|46754566|1|1|1|710722852052|a26727216bf84908aaedac7814b2e9405a20fc50ea4d4479a8")
            }
            val customers = JSONObject().apply {
                put("REQ_DEMO_1042", JSONObject().apply {
                    put("id", 1042L)
                    put("customer_code", "JC-1042")
                    put("full_name", "عميل تجريبي")
                    put("phone", "+963994706046")
                    put("address", "دمشق")
                    put("kyc_purpose", "استخدام شخصي")
                    put("id_type", "بدون هوية")
                    put("has_kyc_photos", false)
                    put("kyc_verified", false)
                    put("purpose", "USER|JC-1042|نشط||شام كاش")
                    put("bound_device_hash", "")
                    put("device_model", "")
                    put("session_token", "")
                    put("code_used", false)
                    put("code_created_at", now)
                    put("last_login_at", 0L)
                })
            }
            val orders = JSONObject().apply {
                put("ORD_DEMO_2001", JSONObject().apply {
                    put("id", 2001L)
                    put("customer_name", "عميل تجريبي")
                    put("customer_code", "JC-1042")
                    put("order_type", "شراء USDT")
                    put("coin", "USDT")
                    put("amount_coin", 50.0)
                    put("amount_usd", 50.0)
                    put("platform", "شام كاش")
                    put("wallet_address", "حساب تجريبي")
                    put("status", "قيد المراجعة")
                })
            }
            return JSONObject().apply {
                put("system_config", sysCfg)
                put("customers", customers)
                put("orders", orders)
            }
        }

        val sysCfg = JSONObject().apply {
            put("app_name", businessType.ifBlank { pid })
            put("project_id", pid)
            put("admin_email", activeAdminEmail)
            put("status", "active")
            put("created_by", "Adawat Universal Setup")
            put("created_at", now)
        }
        val customers = JSONObject().apply {
            put("cust_1001", JSONObject().apply {
                put("id", 1001L)
                put("full_name", "عميل تجريبي")
                put("phone", "+963900000000")
                put("status", "نشط")
                put("created_at", now)
            })
        }
        val orders = JSONObject().apply {
            put("ord_2001", JSONObject().apply {
                put("id", 2001L)
                put("customer_name", "عميل تجريبي")
                put("service", businessType.ifBlank { "خدمة عامة" })
                put("amount", 100)
                put("status", "قيد المراجعة")
                put("created_at", now)
            })
        }
        val catalog = JSONObject().apply {
            put("item_1", JSONObject().apply {
                put("title", if (businessType.contains("عيادة")) "كشف عام" else if (businessType.contains("توصيل")) "توصيل داخل المدينة" else "منتج / خدمة افتراضية")
                put("price", 50)
                put("available", true)
            })
        }
        return JSONObject().apply {
            put("system_config", sysCfg)
            put("customers", customers)
            put("orders", orders)
            put("catalog", catalog)
        }
    }

    private suspend fun googlePatch(urlStr: String, jsonBody: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Authorization", "Bearer $googleOAuthToken")
                setRequestProperty("X-HTTP-Method-Override", "PATCH")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
            }
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.readText() ?: ""
            code to resp
        } catch (e: Exception) {
            0 to (e.message ?: "Network error")
        }
    }

    private suspend fun googlePost(urlStr: String, jsonBody: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Authorization", "Bearer $googleOAuthToken")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
            }
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.readText() ?: ""
            code to resp
        } catch (e: Exception) {
            0 to (e.message ?: "Network error")
        }
    }

    private fun downloadGoogleServicesJson(pidInput: String) {
        if (googleOAuthToken.isBlank()) {
            toast("سجّل الدخول بحساب قوقل أولاً لتنزيل google-services.json")
            b.btnGoogleLogin.performClick()
            return
        }
        val pid = extractProjectIdFromAnyInput(pidInput)
        if (pid.isBlank()) {
            toast("اختر مشروعاً أولاً أو أنشئ مشروعاً بالمساعد الذكي")
            return
        }
        toast("جاري جلب google-services.json لمشروع $pid...")
        lifecycleScope.launch {
            var appId = ""
            val (appsCode, appsBody) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/androidApps")
            if (appsCode in 200..299) {
                val apps = try { JSONObject(appsBody).optJSONArray("apps") } catch (_: Exception) { null }
                if (apps != null && apps.length() > 0) {
                    appId = apps.optJSONObject(0)?.optString("appId", "") ?: ""
                }
            }
            if (appId.isBlank()) {
                val payload = JSONObject().apply {
                    put("packageName", "com.lynx.adawat")
                    put("displayName", "Adawat Android")
                }.toString()
                val (cCode, cBody) = googlePost("https://firebase.googleapis.com/v1beta1/projects/$pid/androidApps", payload)
                if (cCode in 200..299) {
                    val op = try { JSONObject(cBody).optString("name", "") } catch (_: Exception) { "" }
                    if (op.isNotBlank()) waitGoogleOperation("https://firebase.googleapis.com/v1beta1/$op")
                    val (_, appsBody2) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/androidApps")
                    val apps2 = try { JSONObject(appsBody2).optJSONArray("apps") } catch (_: Exception) { null }
                    if (apps2 != null && apps2.length() > 0) {
                        appId = apps2.optJSONObject(0)?.optString("appId", "") ?: ""
                    }
                } else {
                    toast("تعذر إنشاء تطبيق أندرويد ($cCode): $cBody")
                    return@launch
                }
            }
            if (appId.isBlank()) {
                toast("لم يتم العثور على تطبيق أندرويد في المشروع")
                return@launch
            }
            val (cfgCode, cfgBody) = googleGet("https://firebase.googleapis.com/v1beta1/projects/$pid/androidApps/$appId/config")
            if (cfgCode !in 200..299) {
                toast("تعذر جلب ملف google-services.json ($cfgCode)")
                return@launch
            }
            val b64 = try { JSONObject(cfgBody).optString("configFileContents", "") } catch (_: Exception) { "" }
            if (b64.isBlank()) {
                toast("محتوى google-services.json فارغ")
                return@launch
            }
            val jsonText = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            pendingGoogleServicesContent = jsonText

            var savedMsg = "تم جلب google-services.json بنجاح!"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, "google-services-$pid.json")
                        put(MediaStore.Downloads.MIME_TYPE, "application/json")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use {
                            it.write(jsonText.toByteArray(Charsets.UTF_8))
                        }
                        savedMsg = "تم حفظ الملف في مجلد التنزيلات (Downloads/google-services-$pid.json)"
                    }
                } catch (_: Exception) {
                }
            } else {
                createGoogleServicesLauncher.launch("google-services-$pid.json")
            }

            AlertDialog.Builder(this@MainActivity)
                .setTitle("ملف google-services.json جاهز")
                .setMessage(savedMsg)
                .setPositiveButton("مشاركة الملف") { _, _ ->
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "google-services.json ($pid)")
                        putExtra(Intent.EXTRA_TEXT, jsonText)
                    }
                    startActivity(Intent.createChooser(share, "مشاركة google-services.json"))
                }
                .setNeutralButton("نسخ JSON") { _, _ ->
                    copyToClipboard("google-services.json", jsonText)
                    toast("تم نسخ محتوى google-services.json")
                }
                .setNegativeButton("إغلاق", null)
                .show()
        }
    }

    private fun extractProjectIdFromDbUrl(url: String): String {
        val trimmed = url.trim()
        val consoleMatch = Regex("console\\.firebase\\.google\\.com/project/([a-zA-Z0-9-]+)").find(trimmed)
        if (consoleMatch != null) return consoleMatch.groupValues[1]
        val clean = trimmed.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore("/")
        if (!clean.contains(".")) return ""
        val host = clean.substringBefore(".")
        return host.removeSuffix("-default-rtdb")
    }

    private fun extractProjectIdFromAnyInput(input: String): String {
        val t = input.trim()
        val fromUrl = extractProjectIdFromDbUrl(t)
        if (fromUrl.isNotBlank()) return fromUrl
        return t.substringBefore("/").substringBefore("?").trim()
    }

    private fun updateChecklistUi() {
        val pid = currentProjectId()
        val linked = pid.isNotBlank() && b.etDbUrl.text.toString().trim().isNotBlank()
        val loggedIn = adminIdToken.isNotBlank() || googleOAuthToken.isNotBlank()
        val secStr = when (lastSecurityOk) {
            true -> "✅ القاعدة مقفلة وآمنة"
            false -> "⚠️ القاعدة مفتوحة — انشر القواعد"
            null -> "⏳ لم يتم فحص الأمان"
        }
        val anonStr = when (lastAnonOk) {
            true -> "✅ المصادقة المجهولة مفعّلة"
            false -> "⚠️ فعّل Anonymous من Providers"
            null -> "⏳ لم يتم فحص Anonymous"
        }
        b.tvChecklist.text = "${if (linked) "✅" else "⏳"} ربط المشروع ${if (pid.isNotBlank()) "($pid)" else ""}\n" +
            "${if (loggedIn) "✅" else "⏳"} دخول المدير ${if (activeAdminEmail.isNotBlank()) "($activeAdminEmail)" else ""}\n" +
            "$secStr\n" +
            anonStr

        b.btnSmartNextStep.text = when {
            !loggedIn -> "الخطوة التالية: دخول بحساب قوقل"
            !linked -> "الخطوة التالية: جلب مشاريعي من قوقل"
            lastSecurityOk == false -> "تنبيه أمني: اضغط لإقفال القاعدة وحمايتها"
            lastSecurityOk == null -> "الخطوة التالية: فحص الأمان والحجم الآن"
            else -> "كل شيء جاهز — افتح مستعرض البيانات"
        }
    }

    private fun setupDataTab() {
        b.chipRoot.setOnClickListener {
            b.etDbPath.setText("/")
            loadDataPath("/")
        }
        b.chipCustomers.setOnClickListener {
            b.etDbPath.setText("customers")
            loadDataPath("customers")
        }
        b.chipOrders.setOnClickListener {
            b.etDbPath.setText("orders")
            loadDataPath("orders")
        }
        b.chipConfig.setOnClickListener {
            b.etDbPath.setText("system_config")
            loadDataPath("system_config")
        }
        b.btnPathUp.setOnClickListener {
            val cur = lastLoadedPath.trim('/')
            if (cur.isEmpty()) {
                b.etDbPath.setText("/")
                loadDataPath("/")
            } else {
                val parent = if (cur.contains("/")) cur.substringBeforeLast("/") else "/"
                b.etDbPath.setText(parent)
                loadDataPath(parent)
            }
        }
        b.btnLoadPath.setOnClickListener {
            loadDataPath(b.etDbPath.text.toString().trim())
        }
        b.etDataSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderLoadedNodes(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        b.btnCopyJson.setOnClickListener {
            if (lastLoadedJson.isBlank()) {
                toast("لا توجد بيانات محمّلة للنسخ")
            } else {
                copyToClipboard("Firebase JSON", lastLoadedJson)
                toast("تم نسخ JSON إلى الحافظة")
            }
        }
        b.btnAddNode.setOnClickListener { showAddOrEditNodeDialog("", "") }
        b.btnExportBackup.setOnClickListener {
            if (lastLoadedJson.isBlank()) {
                toast("اجلب البيانات أولاً لتصدير نسخة احتياطية")
            } else {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Adawat Backup - ${activeClientName.ifBlank { currentProjectId() }}")
                    putExtra(Intent.EXTRA_TEXT, lastLoadedJson)
                }
                startActivity(Intent.createChooser(share, "مشاركة نسخة احتياطية"))
            }
        }
    }

    private fun loadDataPath(rawPath: String) {
        if (b.etDbUrl.text.toString().trim().isBlank()) {
            toast("أضف رابط قاعدة بيانات العميل أولاً")
            return
        }
        val clean = rawPath.trim().trim('/')
        lastLoadedPath = if (clean.isEmpty()) "/" else clean
        b.tvDataSummary.text = "جاري جلب البيانات من $lastLoadedPath ..."
        lifecycleScope.launch {
            val tok = ensureFreshToken()
            val (code, body) = fbRequest("$clean.json", "GET", null, tok)
            if (code in 200..299) {
                lastLoadedJson = body
                val sizeKb = body.toByteArray(Charsets.UTF_8).size / 1024.0
                val nodeCount = try { JSONObject(body).length() } catch (_: Exception) { if (body == "null") 0 else 1 }
                b.tvDataSummary.text = String.format(
                    Locale.US,
                    "المسار: %s | السجلات: %d | الحجم: %.2f KB",
                    lastLoadedPath,
                    nodeCount,
                    sizeKb
                )
                renderLoadedNodes(b.etDataSearch.text.toString())
            } else {
                lastLoadedJson = ""
                b.llDataNodes.removeAllViews()
                b.tvDataSummary.text = "فشل الجلب ($code): تأكد من تسجيل دخول المدير أو صلاحيات القواعد"
            }
        }
    }

    private fun renderLoadedNodes(query: String) {
        b.llDataNodes.removeAllViews()
        if (lastLoadedJson.isBlank() || lastLoadedJson == "null") {
            val emptyTv = TextView(this).apply {
                text = "لا توجد بيانات في هذا المسار"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                setPadding(16, 20, 16, 20)
            }
            b.llDataNodes.addView(emptyTv)
            return
        }
        val q = query.trim().lowercase(Locale.ROOT)
        try {
            val obj = JSONObject(lastLoadedJson)
            val keys = obj.keys()
            var count = 0
            while (keys.hasNext()) {
                val key = keys.next()
                val valueStr = obj.opt(key)?.toString() ?: ""
                if (q.isNotEmpty() && !key.lowercase(Locale.ROOT).contains(q) && !valueStr.lowercase(Locale.ROOT).contains(q)) {
                    continue
                }
                count++
                addNodeCard(key, valueStr)
            }
            if (count == 0) {
                val noMatch = TextView(this).apply {
                    text = "لا توجد نتائج مطابقة للبحث"
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                    setPadding(16, 20, 16, 20)
                }
                b.llDataNodes.addView(noMatch)
            }
        } catch (_: Exception) {
            addNodeCard(lastLoadedPath, lastLoadedJson)
        }
    }

    private fun addNodeCard(key: String, rawValue: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        val title = TextView(this).apply {
            text = key
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.gold_soft))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val previewText = if (rawValue.length > 220) rawValue.substring(0, 220) + "..." else rawValue
        val body = TextView(this).apply {
            text = previewText
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_light))
            textSize = 12f
            setPadding(0, 8, 0, 12)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnOpen = TextView(this).apply {
            text = "فتح / تعديل"
            setBackgroundResource(R.drawable.bg_pill_emerald)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.emerald_accent))
            textSize = 11f
            setPadding(22, 10, 22, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 12 }
            setOnClickListener {
                val formatted = try {
                    JSONObject(rawValue).toString(2)
                } catch (_: Exception) {
                    rawValue
                }
                showAddOrEditNodeDialog(key, formatted)
            }
        }
        val btnDrill = TextView(this).apply {
            text = "تصفح"
            setBackgroundResource(R.drawable.bg_pill_dark)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_light))
            textSize = 11f
            setPadding(22, 10, 22, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 12 }
            setOnClickListener {
                val nextPath = if (lastLoadedPath == "/") key else "$lastLoadedPath/$key"
                b.etDbPath.setText(nextPath)
                loadDataPath(nextPath)
            }
        }
        val btnDelete = TextView(this).apply {
            text = "حذف"
            setBackgroundResource(R.drawable.bg_pill_rose)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.rose_alert))
            textSize = 11f
            setPadding(22, 10, 22, 10)
            setOnClickListener { confirmDeleteNode(key) }
        }
        actions.addView(btnOpen)
        actions.addView(btnDrill)
        actions.addView(btnDelete)
        card.setOnClickListener {
            val trimmed = rawValue.trim()
            if (trimmed.startsWith("{")) {
                val nextPath = if (lastLoadedPath == "/") key else "$lastLoadedPath/$key"
                b.etDbPath.setText(nextPath)
                loadDataPath(nextPath)
            } else {
                showAddOrEditNodeDialog(key, rawValue)
            }
        }
        card.addView(title)
        card.addView(body)
        card.addView(actions)
        b.llDataNodes.addView(card)
    }

    private fun showAddOrEditNodeDialog(existingKey: String, existingVal: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 10)
        }
        val etKey = EditText(this).apply {
            hint = "اسم المفتاح (مثال: item1)"
            setText(existingKey)
        }
        val etVal = EditText(this).apply {
            hint = "القيمة أو JSON (مثال: {\"status\":\"ok\"})"
            setText(existingVal)
            minLines = 5
        }
        val tplRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6, 0, 10)
        }
        fun addTplChip(label: String, onClick: () -> Unit) {
            val chip = TextView(this).apply {
                text = label
                setBackgroundResource(R.drawable.bg_pill_dark)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.gold_soft))
                textSize = 11f
                setPadding(18, 8, 18, 8)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                setOnClickListener { onClick() }
            }
            tplRow.addView(chip)
        }
        addTplChip("قالب عميل") {
            if (etKey.text.isBlank()) etKey.setText("cust_${System.currentTimeMillis() % 10000}")
            etVal.setText("{\n  \"name\": \"عميل جديد\",\n  \"phone\": \"\",\n  \"active\": true\n}")
        }
        addTplChip("قالب طلب") {
            if (etKey.text.isBlank()) etKey.setText("ord_${System.currentTimeMillis() % 10000}")
            etVal.setText("{\n  \"customer\": \"\",\n  \"total\": 0,\n  \"status\": \"pending\"\n}")
        }
        addTplChip("تنسيق JSON") {
            val raw = etVal.text.toString().trim()
            try {
                etVal.setText(JSONObject(raw).toString(2))
            } catch (_: Exception) {
                toast("النص ليس JSON صالحاً للتنسيق")
            }
        }
        val quickKvRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4, 0, 8)
        }
        val etFieldKey = EditText(this).apply {
            hint = "اسم الحقل"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val etFieldVal = EditText(this).apply {
            hint = "القيمة"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnAddKv = TextView(this).apply {
            text = "+ حقل"
            setBackgroundResource(R.drawable.bg_pill_emerald)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.emerald_accent))
            textSize = 11f
            setPadding(18, 10, 18, 10)
            setOnClickListener {
                val fk = etFieldKey.text.toString().trim()
                val fv = etFieldVal.text.toString().trim()
                if (fk.isBlank()) {
                    toast("اكتب اسم الحقل أولاً")
                    return@setOnClickListener
                }
                val obj = try {
                    val cur = etVal.text.toString().trim()
                    if (cur.startsWith("{")) JSONObject(cur) else JSONObject()
                } catch (_: Exception) {
                    JSONObject()
                }
                val parsedVal: Any = when {
                    fv.equals("true", true) -> true
                    fv.equals("false", true) -> false
                    fv.toLongOrNull() != null -> fv.toLong()
                    fv.toDoubleOrNull() != null -> fv.toDouble()
                    else -> fv
                }
                obj.put(fk, parsedVal)
                etVal.setText(obj.toString(2))
                etFieldKey.setText("")
                etFieldVal.setText("")
            }
        }
        quickKvRow.addView(etFieldKey)
        quickKvRow.addView(etFieldVal)
        quickKvRow.addView(btnAddKv)

        box.addView(tplRow)
        box.addView(etKey)
        box.addView(quickKvRow)
        box.addView(etVal)

        AlertDialog.Builder(this)
            .setTitle(if (existingKey.isBlank()) "إضافة سجل جديد" else "تعديل: $existingKey")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val k = etKey.text.toString().trim().trim('/')
                val v = etVal.text.toString().trim()
                if (k.isBlank() || v.isBlank()) {
                    toast("يرجى إدخال المفتاح والقيمة")
                    return@setPositiveButton
                }
                val base = if (lastLoadedPath == "/") "" else lastLoadedPath
                val targetPath = if (base.isEmpty()) "$k.json" else "$base/$k.json"
                lifecycleScope.launch {
                    val tok = ensureFreshToken()
                    val payload = if (v.startsWith("{") || v.startsWith("[") || v == "true" || v == "false" || v.toDoubleOrNull() != null) {
                        v
                    } else {
                        JSONObject.quote(v)
                    }
                    val (code, _) = fbRequest(targetPath, "PUT", payload, tok)
                    if (code in 200..299) {
                        toast("تم الحفظ بنجاح")
                        loadDataPath(lastLoadedPath)
                    } else {
                        toast("فشل الحفظ ($code)")
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirmDeleteNode(key: String) {
        AlertDialog.Builder(this)
            .setTitle("تأكيد الحذف")
            .setMessage("هل تريد حذف «$key» نهائياً؟")
            .setPositiveButton("حذف") { _, _ ->
                val base = if (lastLoadedPath == "/") "" else lastLoadedPath
                val targetPath = if (base.isEmpty()) "$key.json" else "$base/$key.json"
                lifecycleScope.launch {
                    val tok = ensureFreshToken()
                    val (code, _) = fbRequest(targetPath, "DELETE", null, tok)
                    if (code in 200..299) {
                        toast("تم الحذف")
                        loadDataPath(lastLoadedPath)
                    } else {
                        toast("فشل الحذف ($code)")
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun rebuildInteractiveRules() {
        val lower = activeAdminEmail.trim().lowercase(Locale.ROOT).ifBlank { "admin@gmail.com" }
        val orig = activeAdminEmail.trim().ifBlank { lower }
        val adminCheck = "auth != null && (auth.token.email == '$lower' || auth.token.email == '$orig')"
        val readRule = if (b.cbRuleAuthRead.isChecked) "auth != null" else "true"
        val sysWriteRule = if (b.cbRuleAdminWrite.isChecked) adminCheck else "auth != null"
        val clientCreate = b.cbRuleClientCreate.isChecked
        val childWriteRule = when {
            b.cbRuleAdminWrite.isChecked && clientCreate -> "$adminCheck || (auth != null && !data.exists())"
            b.cbRuleAdminWrite.isChecked -> adminCheck
            else -> "auth != null"
        }
        val json = "{\n" +
            "  \"rules\": {\n" +
            "    \"system_config\": {\n" +
            "      \".read\": \"$readRule\",\n" +
            "      \".write\": \"$sysWriteRule\"\n" +
            "    },\n" +
            "    \"customers\": {\n" +
            "      \".read\": \"$readRule\",\n" +
            "      \"\$custId\": {\n" +
            "        \".write\": \"$childWriteRule\"\n" +
            "      }\n" +
            "    },\n" +
            "    \"orders\": {\n" +
            "      \".read\": \"$readRule\",\n" +
            "      \"\$orderId\": {\n" +
            "        \".write\": \"$childWriteRule\"\n" +
            "      }\n" +
            "    }\n" +
            "  }\n" +
            "}"
        b.etRulesJson.setText(json)
    }

    private fun setupRulesTab() {
        b.cbRuleAuthRead.setOnCheckedChangeListener { _, _ -> rebuildInteractiveRules() }
        b.cbRuleAdminWrite.setOnCheckedChangeListener { _, _ -> rebuildInteractiveRules() }
        b.cbRuleClientCreate.setOnCheckedChangeListener { _, _ -> rebuildInteractiveRules() }
        b.btnTplSecure.setOnClickListener {
            b.etRulesJson.setText(buildSecureRulesTemplate(activeAdminEmail))
            toast("تم تحميل قالب تطبيق العميل الآمن")
        }
        b.btnTplReadOnly.setOnClickListener {
            b.etRulesJson.setText(buildReadOnlyRulesTemplate(activeAdminEmail))
            toast("تم تحميل قالب القراءة فقط")
        }
        b.btnTplLockAll.setOnClickListener {
            b.etRulesJson.setText(buildLockAllTemplate())
            toast("تم تحميل قالب الإقفال الكامل")
        }
        b.btnCopyRules.setOnClickListener {
            copyToClipboard("Firebase Rules", b.etRulesJson.text.toString())
            toast("تم نسخ كود القواعد")
        }
        b.btnOpenRulesConsole.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/database/rules")
        }
        b.btnFetchRules.setOnClickListener {
            val secret = b.etDbSecret.text.toString().trim().ifBlank { googleOAuthToken }
            if (secret.isBlank()) {
                toast("سجّل بصلاحيات قوقل أو أدخل Database Secret لجلب القواعد")
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val (code, body) = fbRequest(".settings/rules.json", "GET", null, secret)
                if (code in 200..299) {
                    b.etRulesJson.setText(body)
                    toast("تم جلب القواعد الحالية")
                } else {
                    toast("تعذر الجلب ($code): تحقق من Database Secret")
                }
            }
        }
        b.btnPublishRules.setOnClickListener {
            val secret = b.etDbSecret.text.toString().trim().ifBlank { googleOAuthToken }
            val rulesText = b.etRulesJson.text.toString().trim()
            if (secret.isBlank()) {
                copyToClipboard("Firebase Rules", rulesText)
                toast("تم نسخ القواعد! سجّل بصلاحيات قوقل أو افتح صفحة Rules للصقها")
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val (code, body) = fbRequest(".settings/rules.json", "PUT", rulesText, secret)
                if (code in 200..299) {
                    toast("تم نشر القواعد بنجاح!")
                } else {
                    toast("فشل النشر ($code): $body")
                }
            }
        }
    }

    private fun setupAuditTab() {
        b.btnRunAudit.setOnClickListener { runFullAudit() }
        b.btnQuickFixSecurity.setOnClickListener { quickFixSecurityRules() }
        b.btnCopyAuditReport.setOnClickListener {
            if (lastAuditReport.isBlank()) {
                toast("شغّل الفحص الشامل أولاً")
            } else {
                copyToClipboard("تقرير الفحص", lastAuditReport)
                toast("تم نسخ تقرير الفحص الكامل للحافظة")
            }
        }
    }

    private fun runFullAudit() {
        if (b.etDbUrl.text.toString().trim().isBlank()) {
            toast("أضف بيانات مشروع العميل أولاً")
            return
        }
        b.tvSecurityResult.text = "جاري فحص أمان قاعدة البيانات..."
        b.tvAnonTestResult.text = "جاري فحص Anonymous Auth..."
        b.tvSizeSummary.text = "جاري حساب حجم البيانات..."
        b.llSizeBreakdown.removeAllViews()

        lifecycleScope.launch {
            val (unauthCode, _) = fbRequest(".json?shallow=true", "GET", null, "")
            if (unauthCode == 401 || unauthCode == 403) {
                lastSecurityOk = true
                b.btnQuickFixSecurity.visibility = View.GONE
                b.tvSecurityResult.text = "آمنة 100%: القراءة بدون تسجيل دخول مرفوضة (HTTP $unauthCode)"
                b.tvSecurityResult.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.emerald_accent))
            } else if (unauthCode in 200..299) {
                lastSecurityOk = false
                b.btnQuickFixSecurity.visibility = View.VISIBLE
                b.tvSecurityResult.text = "تحذير أمني: قاعدة البيانات مفتوحة للقراءة بدون مصادقة! (HTTP $unauthCode)"
                b.tvSecurityResult.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.rose_alert))
            } else {
                b.btnQuickFixSecurity.visibility = View.GONE
                b.tvSecurityResult.text = "نتيجة فحص الوصول العام: HTTP $unauthCode"
                b.tvSecurityResult.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.gold_soft))
            }

            if (activeApiKey.isNotBlank()) {
                val (anonOk, anonMsg) = testAnonymousAuth(activeApiKey)
                lastAnonOk = anonOk
                b.tvAnonTestResult.text = anonMsg
                b.tvAnonTestResult.setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (anonOk) R.color.emerald_accent else R.color.gold_soft
                    )
                )
            } else {
                b.tvAnonTestResult.text = "أدخل Web API Key لفحص Anonymous Auth"
            }
            updateChecklistUi()

            val tok = ensureFreshToken()
            val (dataCode, dataBody) = fbRequest(".json", "GET", null, tok)
            if (dataCode in 200..299 && dataBody.isNotBlank() && dataBody != "null") {
                val totalBytes = dataBody.toByteArray(Charsets.UTF_8).size
                val totalMb = totalBytes / (1024.0 * 1024.0)
                val pct = (totalMb / 1024.0) * 100.0
                b.tvSizeSummary.text = String.format(
                    Locale.US,
                    "الحجم الحالي: %.2f MB من 1,024 MB (%.3f%%)",
                    totalMb,
                    pct
                )
                b.progressQuota.progress = (pct * 10).toInt().coerceIn(1, 1000)

                try {
                    val rootObj = JSONObject(dataBody)
                    val keys = rootObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val sub = rootObj.opt(k)?.toString() ?: ""
                        val kb = sub.toByteArray(Charsets.UTF_8).size / 1024.0
                        val itemCount = (rootObj.optJSONObject(k)?.length() ?: 1)
                        val row = TextView(this@MainActivity).apply {
                            text = String.format(Locale.US, "• %s : %.1f KB (%d عنصر)", k, kb, itemCount)
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_light))
                            textSize = 13f
                            setPadding(12, 8, 12, 8)
                        }
                        b.llSizeBreakdown.addView(row)
                    }
                } catch (_: Exception) {
                }
                val breakdownSb = StringBuilder()
                for (i in 0 until b.llSizeBreakdown.childCount) {
                    val tv = b.llSizeBreakdown.getChildAt(i) as? TextView ?: continue
                    breakdownSb.append(tv.text).append("\n")
                }
                lastAuditReport = "تقرير فحص Firebase — ${activeClientName.ifBlank { currentProjectId() }} (${currentProjectId()})\n" +
                    "• الأمان: ${b.tvSecurityResult.text}\n" +
                    "• المصادقة المجهولة: ${b.tvAnonTestResult.text}\n" +
                    "• ${b.tvSizeSummary.text}\n" +
                    breakdownSb.toString().trimEnd()
            } else {
                b.tvSizeSummary.text = "سجّل دخول المدير في تبويب «العملاء والمشروع» لحساب حجم البيانات بدقة."
                lastAuditReport = "تقرير فحص Firebase — ${activeClientName.ifBlank { currentProjectId() }} (${currentProjectId()})\n" +
                    "• الأمان: ${b.tvSecurityResult.text}\n" +
                    "• المصادقة المجهولة: ${b.tvAnonTestResult.text}"
            }
        }
    }

    private fun setupLinksTab() {
        b.btnLinkRules.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/database/rules")
        }
        b.btnLinkData.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/database")
        }
        b.btnLinkProviders.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/authentication/providers")
        }
        b.btnLinkUsers.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/authentication/users")
        }
        b.btnLinkUsage.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/usage")
        }
        b.btnLinkSettings.setOnClickListener {
            val pid = currentProjectId().ifBlank { "_" }
            openUrl("https://console.firebase.google.com/project/$pid/settings/general")
        }
    }

    private fun currentProjectId(): String {
        val pid = b.etProjectId.text.toString().trim()
        return if (pid.isNotBlank()) pid else activeProjectId
    }

    private fun buildSecureRulesTemplate(email: String): String {
        val lower = email.trim().lowercase(Locale.ROOT).ifBlank { "admin@yourdomain.com" }
        val orig = email.trim().ifBlank { lower }
        val adminCheck = "auth != null && (auth.token.email === '$lower' || auth.token.email === '$orig')"
        return "{\n" +
            "  \"rules\": {\n" +
            "    \"system_config\": {\n" +
            "      \".read\": \"auth != null\",\n" +
            "      \".write\": \"$adminCheck\"\n" +
            "    },\n" +
            "    \"orders\": {\n" +
            "      \".read\": \"auth != null\",\n" +
            "      \".write\": \"auth != null\",\n" +
            "      \".indexOn\": [\"customer_code\", \"status\", \"id\"]\n" +
            "    },\n" +
            "    \"customers\": {\n" +
            "      \".read\": \"auth != null\",\n" +
            "      \".write\": \"auth != null\",\n" +
            "      \".indexOn\": [\"customer_code\", \"phone\", \"bound_device_hash\"]\n" +
            "    },\n" +
            "    \"device_locks\": {\n" +
            "      \".read\": \"auth != null\",\n" +
            "      \".write\": \"$adminCheck\"\n" +
            "    },\n" +
            "    \".read\": false,\n" +
            "    \".write\": false\n" +
            "  }\n" +
            "}"
    }

    private fun buildReadOnlyRulesTemplate(email: String): String {
        val lower = email.trim().lowercase(Locale.ROOT).ifBlank { "admin@gmail.com" }
        return "{\n" +
            "  \"rules\": {\n" +
            "    \".read\": \"auth != null\",\n" +
            "    \".write\": \"auth != null && auth.token.email == '$lower'\"\n" +
            "  }\n" +
            "}"
    }

    private fun buildLockAllTemplate(): String {
        return "{\n" +
            "  \"rules\": {\n" +
            "    \".read\": false,\n" +
            "    \".write\": false\n" +
            "  }\n" +
            "}"
    }

    private suspend fun signInAdmin(email: String, pass: String, apiKey: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("email", email)
                put("password", pass)
                put("returnSecureToken", true)
            }
            val url = URL("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.readText() ?: ""
            if (code in 200..299) {
                val res = JSONObject(body)
                adminIdToken = res.optString("idToken")
                adminRefreshToken = res.optString("refreshToken")
                val exp = res.optString("expiresIn", "3600").toLongOrNull() ?: 3600L
                tokenExpiresAt = System.currentTimeMillis() + (exp - 120) * 1000L
                true to "تم تسجيل دخول المدير بنجاح"
            } else {
                false to "فشل الدخول ($code): تحقق من البريد وكلمة المرور"
            }
        } catch (e: Exception) {
            false to "خطأ اتصال: ${e.message}"
        }
    }

    private suspend fun testAnonymousAuth(apiKey: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
            }
            conn.outputStream.use { it.write("{\"returnSecureToken\":true}".toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.readText() ?: ""
            if (code in 200..299) {
                val uid = JSONObject(body).optString("localId")
                true to "المصادقة المجهولة (Anonymous) مفعّلة وتعمل بنجاح (UID: $uid)"
            } else {
                false to "المصادقة المجهولة غير مفعّلة ($code). فعّل Anonymous من صفحة Providers."
            }
        } catch (e: Exception) {
            false to "خطأ اتصال: ${e.message}"
        }
    }

    private suspend fun ensureFreshToken(): String = withContext(Dispatchers.IO) {
        if (googleOAuthToken.isNotBlank()) {
            val acc = googleAccount
            if (acc != null) {
                try {
                    googleOAuthToken = GoogleAuthUtil.getToken(this@MainActivity, acc, oauthScopes)
                } catch (_: Exception) {
                }
            }
            return@withContext googleOAuthToken
        }
        if (adminIdToken.isNotBlank() && System.currentTimeMillis() < tokenExpiresAt) {
            return@withContext adminIdToken
        }
        if (adminRefreshToken.isNotBlank() && activeApiKey.isNotBlank()) {
            try {
                val url = URL("https://securetoken.googleapis.com/v1/token?key=$activeApiKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val form = "grant_type=refresh_token&refresh_token=${URLEncoder.encode(adminRefreshToken, "UTF-8")}"
                conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    val obj = JSONObject(conn.inputStream.bufferedReader().readText())
                    adminIdToken = obj.optString("id_token")
                    adminRefreshToken = obj.optString("refresh_token", adminRefreshToken)
                    val exp = obj.optString("expires_in", "3600").toLongOrNull() ?: 3600L
                    tokenExpiresAt = System.currentTimeMillis() + (exp - 120) * 1000L
                    return@withContext adminIdToken
                }
            } catch (_: Exception) {
            }
        }
        adminIdToken
    }

    private suspend fun fbRequest(path: String, method: String, body: String?, authToken: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val rawBase = b.etDbUrl.text.toString().trim().trimEnd('/').ifBlank { activeDbUrl }
            val baseUrl = rawBase.replace(Regex("^https://", RegexOption.IGNORE_CASE), "https://")
                .replace(Regex("^http://", RegexOption.IGNORE_CASE), "http://")
            val cleanPath = path.trimStart('/')
            val sep = if (cleanPath.contains("?")) "&" else "?"
            val isOAuth = authToken.startsWith("ya29.")
            val fullUrl = if (authToken.isNotBlank() && !isOAuth) {
                "$baseUrl/$cleanPath${sep}auth=${URLEncoder.encode(authToken, "UTF-8")}"
            } else {
                "$baseUrl/$cleanPath"
            }
            val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15000
                readTimeout = 15000
                if (isOAuth) {
                    setRequestProperty("Authorization", "Bearer $authToken")
                }
                if (body != null) {
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    doOutput = true
                }
            }
            if (body != null) {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.readText() ?: ""
            code to resp
        } catch (e: Exception) {
            0 to (e.message ?: "Network error")
        }
    }

    private fun updateAuthBadge(connected: Boolean, label: String) {
        b.tvAuthStatus.text = label
        b.tvAuthStatus.setBackgroundResource(if (connected) R.drawable.bg_pill_emerald else R.drawable.bg_pill_gold)
        b.tvAuthStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (connected) R.color.emerald_accent else R.color.gold_soft
            )
        )
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("تعذر فتح الرابط")
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
