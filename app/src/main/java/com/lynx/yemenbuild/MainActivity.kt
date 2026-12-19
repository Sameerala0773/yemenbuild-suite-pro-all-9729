package com.lynx.yemenbuild

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.lynx.yemenbuild.service.BuildForegroundService
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.lynx.yemenbuild.databinding.ActivityMainBinding
import com.lynx.yemenbuild.network.GitHubClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var githubToken = ""
    private var githubUser = ""
    private var clientId = ""
    private var selectedZipUri: Uri? = null
    private var customAppName = ""
    private var customAppId = ""
    private var customVersionName = ""
    private var isDownloadingApk = false

    data class ProjectSlot(
        val id: String,
        var repoName: String,
        var zipUri: String,
        var zipName: String,
        var status: String = "جاهز"
    )

    private val projectSlots = mutableListOf<ProjectSlot>()
    private var activeSlotIndex: Int = -1
    private val maxSlots = 5

    private val pickZipLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedZipUri = uri
            val zName = resolveDisplayFileName(uri)
            binding.tvSelectedZip.text = "تم اختيار الملف: $zName"
            if (activeSlotIndex in projectSlots.indices) {
                projectSlots[activeSlotIndex].zipUri = uri.toString()
                projectSlots[activeSlotIndex].zipName = zName
                if (binding.etRepoName.text.toString().trim().isNotEmpty()) {
                    projectSlots[activeSlotIndex].repoName = binding.etRepoName.text.toString().trim()
                }
                projectSlots[activeSlotIndex].status = "جاهز"
                saveProjectSlots()
                renderProjectSlots()
            }
        }
    }

    private val pickSlotZipLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            val zName = resolveDisplayFileName(uri)
            val base = resolveAppBaseNameFromZip(uri)
            val repo = "$base-${(100..9999).random()}"
            val slot = ProjectSlot(
                id = System.currentTimeMillis().toString(),
                repoName = repo,
                zipUri = uri.toString(),
                zipName = zName,
                status = "جاهز"
            )
            projectSlots.add(slot)
            activeSlotIndex = projectSlots.lastIndex
            applySlotToEditor(activeSlotIndex)
            saveProjectSlots()
            renderProjectSlots()
            Toast.makeText(this, "✅ تمت إضافة المشروع في الخانة #${projectSlots.size}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashPrefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                crashPrefs.edit().putString("last_crash", android.util.Log.getStackTraceString(throwable).take(2500)).commit()
            } catch (_: Exception) {}
            prevHandler?.uncaughtException(thread, throwable)
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        githubToken = prefs.getString("gh_token", "") ?: ""
        githubUser = prefs.getString("gh_user", "") ?: ""
        clientId = prefs.getString("gh_client_id", "") ?: ""
        binding.etGithubToken.setText(githubToken)
        binding.etGithubClientId.setText(clientId)
        updateAccountBadge()
        val lastCrash = prefs.getString("last_crash", "").orEmpty()
        if (lastCrash.isNotEmpty()) {
            prefs.edit().remove("last_crash").apply()
            AlertDialog.Builder(this)
                .setTitle("⚠️ سبب الإغلاق السابق")
                .setMessage(lastCrash)
                .setPositiveButton("حسناً", null)
                .show()
        }

        val savedRepo = prefs.getString("pending_repo", "").orEmpty()
        if (savedRepo.isNotEmpty()) binding.etRepoName.setText(savedRepo)
        val savedZip = prefs.getString("pending_zip_uri", "").orEmpty()
        if (savedZip.isNotEmpty()) {
            try {
                selectedZipUri = Uri.parse(savedZip)
                binding.tvSelectedZip.text = "تم استعادة آخر مشروع: ${selectedZipUri?.lastPathSegment ?: "project.zip"}"
            } catch (_: Exception) {}
        }
        when (prefs.getString("pending_build_type", "debug")) {
            "release" -> binding.rbRelease.isChecked = true
            "aab" -> binding.rbAab.isChecked = true
            else -> binding.rbDebug.isChecked = true
        }
        customAppName = prefs.getString("custom_app_name", "").orEmpty()
        customAppId = prefs.getString("custom_app_id", "").orEmpty()
        customVersionName = prefs.getString("custom_ver", "").orEmpty()

        loadProjectSlots()
        renderProjectSlots()
        binding.btnAddProjectSlot.setOnClickListener {
            if (projectSlots.size >= maxSlots) {
                Toast.makeText(this, "وصلت للحد الأقصى ($maxSlots خانات). احذف خانة لإضافة أخرى.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            pickSlotZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
        }

        binding.btnCustomizeApp.setOnClickListener { showCustomizeDialog() }
        binding.btnRenameApp.setOnClickListener { showRenameAppDialog() }
        if (customAppName.isNotEmpty()) {
            binding.btnRenameApp.text = "اسم التطبيق: $customAppName ✏️"
        }

        if (githubUser.isNotBlank() && githubToken.isNotBlank()) {
            binding.layoutAccountBody.visibility = View.GONE
        }
        binding.tvToggleAccount.setOnClickListener {
            binding.layoutAccountBody.visibility = if (binding.layoutAccountBody.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        val useDoh = prefs.getBoolean("use_doh", false)
        GitHubClient.useDoh = useDoh
        binding.switchDoh.isChecked = useDoh
        binding.switchDoh.setOnCheckedChangeListener { _, isChecked ->
            GitHubClient.useDoh = isChecked
            prefs.edit().putBoolean("use_doh", isChecked).apply()
            Toast.makeText(this, if (isChecked) "✅ تم تفعيل تجاوز DNS عبر 1.1.1.1" else "تم استخدام DNS الشبكة الافتراضي", Toast.LENGTH_SHORT).show()
        }
        binding.switchAutoHeal.isChecked = prefs.getBoolean("auto_heal", true)
        binding.switchAutoHeal.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("auto_heal", isChecked).apply()
        }

        binding.tvToggleAdvanced.setOnClickListener {
            binding.layoutAdvancedTools.visibility = if (binding.layoutAdvancedTools.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        binding.btnOAuthLogin.setOnClickListener {
            val cid = binding.etGithubClientId.text.toString().trim()
            if (cid.isEmpty()) {
                Toast.makeText(this, "أدخل Client ID من GitHub OAuth Apps أو استخدم Token بالأسفل", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            clientId = cid
            prefs.edit().putString("gh_client_id", cid).apply()
            lifecycleScope.launch {
                val res = GitHubClient.startDeviceFlow(cid)
                res.onSuccess { dc ->
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("ربط حساب GitHub")
                        .setMessage("انسخ هذا الرمز وأدخله في صفحة GitHub التي ستفتح الآن:\n\n${dc.userCode}")
                        .setPositiveButton("فتح GitHub") { _, _ ->
                            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("github_code", dc.userCode))
                            Toast.makeText(this@MainActivity, "تم نسخ الرمز ${dc.userCode} — الصقه في GitHub", Toast.LENGTH_LONG).show()
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dc.verificationUri)))
                            pollForToken(cid, dc.deviceCode, dc.intervalSec)
                        }
                        .show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, "❌ ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnManageAccounts.setOnClickListener {
            showAccountsManagerDialog()
        }

        binding.btnAndroidStudioGuide.setOnClickListener {
            showAndroidStudioBuildDialog()
        }

        binding.btnSaveToken.setOnClickListener {
            val t = binding.etGithubToken.text.toString().trim()
            if (t.isEmpty()) return@setOnClickListener
            githubToken = t
            lifecycleScope.launch {
                val res = GitHubClient.getUsername(t)
                res.onSuccess { user ->
                    githubUser = user
                    saveAccountToPool(user, t)
                    prefs.edit().putString("gh_token", t).putString("gh_user", user).apply()
                    updateAccountBadge()
                    Toast.makeText(this@MainActivity, "✅ تم ربط وإضافة حساب @$user", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, "❌ فشل التحقق: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnPickZip.setOnClickListener {
            pickZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }

        fun syncSingleBuildLock(working: Boolean) {
            binding.btnUploadAndBuild.isEnabled = !working
            binding.btnUploadAndBuild.alpha = if (working) 0.55f else 1.0f
            binding.btnUploadAndBuild.text = if (working) {
                val r = BuildForegroundService.activeRepo.ifBlank { "مشروع" }
                "⏳ جاري بناء: $r (مشروع واحد)"
            } else {
                "🚀 رفع وبناء APK الآن"
            }
            binding.tvBuildLockBanner.visibility = if (working) View.VISIBLE else View.GONE
            if (working) {
                val r = BuildForegroundService.activeRepo.ifBlank { "المشروع الحالي" }
                binding.tvBuildLockBanner.text = "🔒 وضع البناء المفرد نشط: يتم بناء ($r) حالياً — لا يمكن بدء مشروع آخر حتى ينتهي."
            }
        }

        BuildForegroundService.onStatusChanged = { msg, pct, working ->
            runOnUiThread {
                binding.tvBuildLog.text = msg
                binding.progressBuild.isIndeterminate = false
                binding.progressBuild.progress = pct
                binding.tvProgressPercent.text = "$pct%"
                val vis = if (working || pct > 0) View.VISIBLE else View.GONE
                binding.progressBuild.visibility = vis
                binding.tvProgressPercent.visibility = vis
                syncSingleBuildLock(working)
            }
        }
        if (BuildForegroundService.isWorking) {
            binding.tvBuildLog.text = BuildForegroundService.liveStatus
            binding.progressBuild.progress = BuildForegroundService.liveProgress
            binding.tvProgressPercent.text = "${BuildForegroundService.liveProgress}%"
            binding.progressBuild.visibility = View.VISIBLE
            binding.tvProgressPercent.visibility = View.VISIBLE
            syncSingleBuildLock(true)
        } else {
            syncSingleBuildLock(false)
        }

        binding.btnCopyErrorLog.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("yemenbuild_log", binding.tvBuildLog.text.toString()))
            Toast.makeText(this, "تم نسخ السجل", Toast.LENGTH_SHORT).show()
        }

        binding.btnBatteryBypass.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                    startActivity(i)
                } else {
                    Toast.makeText(this, "✅ التطبيق مستثنى بالفعل من توفير البطارية", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnUploadAndBuild.setOnClickListener {
            val uri = selectedZipUri
            val repo = binding.etRepoName.text.toString().trim()
            if (githubToken.isBlank() || githubUser.isBlank()) {
                Toast.makeText(this, "اربط حساب GitHub أولاً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (BuildForegroundService.isWorking) {
                val active = BuildForegroundService.activeRepo.ifBlank { "المشروع الحالي" }
                Toast.makeText(this, "🔒 يتم بناء ($active) حالياً — انتظر اكتماله قبل بناء مشروع جديد", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (uri == null || repo.isEmpty()) {
                Toast.makeText(this, "اختر ملف ZIP واكتب اسم المستودع", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
            val svcIntent = Intent(this, BuildForegroundService::class.java).apply {
                action = BuildForegroundService.ACTION_START_BUILD
                putExtra(BuildForegroundService.EXTRA_TOKEN, githubToken)
                putExtra(BuildForegroundService.EXTRA_OWNER, githubUser)
                putExtra(BuildForegroundService.EXTRA_REPO, repo)
                putExtra(BuildForegroundService.EXTRA_ZIP_URI, uri.toString())
                putExtra(BuildForegroundService.EXTRA_AUTO_DL, binding.switchAutoDownload.isChecked)
                putExtra(BuildForegroundService.EXTRA_AUTO_HEAL, binding.switchAutoHeal.isChecked)
                val bType = when {
                    binding.rbRelease.isChecked -> "release"
                    binding.rbAab.isChecked -> "aab"
                    else -> "debug"
                }
                putExtra(BuildForegroundService.EXTRA_BUILD_TYPE, bType)
                putExtra(BuildForegroundService.EXTRA_CUSTOM_NAME, customAppName)
                putExtra(BuildForegroundService.EXTRA_CUSTOM_ID, customAppId)
                putExtra(BuildForegroundService.EXTRA_CUSTOM_VER, customVersionName)
            }
            ContextCompat.startForegroundService(this, svcIntent)
            Toast.makeText(this, "🚀 بدأ البناء في الخلفية بدون انقطاع", Toast.LENGTH_SHORT).show()
        }

        binding.btnCheckBuild.setOnClickListener {
            val repo = binding.etRepoName.text.toString().trim()
            if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) return@setOnClickListener
            lifecycleScope.launch {
                val res = GitHubClient.getDetailedRunProgress(githubToken, githubUser, repo)
                res.onSuccess { info ->
                    binding.progressBuild.visibility = View.VISIBLE
                    binding.tvProgressPercent.visibility = View.VISIBLE
                    binding.progressBuild.progress = info.progressPct
                    binding.tvProgressPercent.text = "${info.progressPct}%"
                    binding.tvBuildLog.text = when {
                        info.conclusion == "failure" -> "❌ فشل البناء:\n\n${info.failureDetails}"
                        info.conclusion == "success" -> "🎉 اكتمل البناء بنجاح (100%)!"
                        else -> "🔄 ${info.currentStep} (${info.progressPct}%)"
                    }
                }.onFailure { err ->
                    binding.tvBuildLog.text = "❌ ${err.message}"
                }
            }
        }

        binding.btnRandomRepo.setOnClickListener {
            val baseName = resolveAppBaseNameFromZip(selectedZipUri)
            val suffix = (100..9999).random()
            val generated = "$baseName-$suffix"
            binding.etRepoName.setText(generated)
            Toast.makeText(this, "🎲 تم توليد: $generated", Toast.LENGTH_SHORT).show()
        }

        binding.btnPickRepo.setOnClickListener {
            if (githubToken.isBlank()) { Toast.makeText(this, "اربط حساب GitHub أولاً", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            lifecycleScope.launch {
                val res = GitHubClient.listUserRepos(githubToken)
                res.onSuccess { repos ->
                    if (repos.isEmpty()) { Toast.makeText(this@MainActivity, "لا توجد مستودعات", Toast.LENGTH_SHORT).show(); return@onSuccess }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("📂 اختر مستودعاً")
                        .setItems(repos.toTypedArray()) { _, i -> binding.etRepoName.setText(repos[i]) }
                        .show()
                }.onFailure { Toast.makeText(this@MainActivity, "❌ ${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }

        binding.btnRerunWorkflow.setOnClickListener {
            val repo = binding.etRepoName.text.toString().trim()
            if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) return@setOnClickListener
            lifecycleScope.launch {
                val res = GitHubClient.rerunLatestWorkflow(githubToken, githubUser, repo)
                Toast.makeText(this@MainActivity, res.getOrElse { "❌ ${it.message}" }, Toast.LENGTH_LONG).show()
            }
        }

        binding.btnAiExplainError.setOnClickListener {
            val log = binding.tvBuildLog.text.toString()
            if (log.isBlank()) return@setOnClickListener
            Toast.makeText(this, "🤖 جاري تحليل الخطأ بالذكاء الاصطناعي...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val res = GitHubClient.explainErrorWithAi(log, githubToken)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("🤖 تشخيص الخطأ بالذكاء الاصطناعي")
                    .setMessage(res.getOrElse { "❌ ${it.message}" })
                    .setNeutralButton("🛠️ إصلاح تلقائي ورفع") { _, _ -> startAiAutoFix(log) }
                    .setPositiveButton("حسناً", null)
                    .show()
            }
        }

        binding.btnQuickEditRepo.setOnClickListener { showQuickEditDialog() }

        binding.btnBuildHistory.setOnClickListener {
            val hist = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE).getString("build_history", "لا يوجد سجل بعد") ?: "لا يوجد سجل بعد"
            AlertDialog.Builder(this).setTitle("📜 سجل البناءات").setMessage(hist).setPositiveButton("إغلاق", null).show()
        }

        binding.btnWebToApk.setOnClickListener { showWebToApkDialog() }

        binding.btnDeleteRepo.setOnClickListener {
            val repo = binding.etRepoName.text.toString().trim()
            if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("🗑️ حذف المستودع")
                .setMessage("هل تريد حذف $githubUser/$repo نهائياً من GitHub؟")
                .setPositiveButton("حذف") { _, _ ->
                    lifecycleScope.launch {
                        val res = GitHubClient.deleteRepo(githubToken, githubUser, repo)
                        Toast.makeText(this@MainActivity, if (res.isSuccess) "✅ تم حذف $repo" else "❌ ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }

        binding.btnDownloadApk.setOnClickListener {
            val repo = binding.etRepoName.text.toString().trim()
            if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) {
                Toast.makeText(this, "اربط حساب GitHub واكتب اسم المستودع أولاً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (isDownloadingApk) {
                Toast.makeText(this, "⏳ جاري تنزيل APK بالفعل...", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            isDownloadingApk = true
            binding.btnDownloadApk.isEnabled = false
            binding.btnDownloadApk.text = "⬇️ جاري التحميل 0%"
            binding.progressBuild.visibility = View.VISIBLE
            binding.tvProgressPercent.visibility = View.VISIBLE
            binding.progressBuild.isIndeterminate = false
            binding.progressBuild.progress = 0
            binding.tvProgressPercent.text = "0%"
            binding.tvBuildLog.text = "⬇️ جاري بدء/استكمال تنزيل ملف APK..."
            lifecycleScope.launch {
                val res = GitHubClient.downloadLatestApk(githubToken, githubUser, repo, cacheDir) { pct, sizeInfo ->
                    withContext(Dispatchers.Main) {
                        binding.progressBuild.progress = pct
                        binding.tvProgressPercent.text = "$pct%"
                        binding.btnDownloadApk.text = "⬇️ تحميل $pct%"
                        binding.tvBuildLog.text = "⬇️ جاري تنزيل APK: $pct% ($sizeInfo)"
                    }
                }
                isDownloadingApk = false
                binding.btnDownloadApk.isEnabled = true
                res.onSuccess { apkFile ->
                    binding.btnDownloadApk.text = "تنزيل وتثبيت 📲"
                    binding.progressBuild.progress = 100
                    binding.tvProgressPercent.text = "100%"
                    val savedPath = saveFileToDownloads(apkFile, "${repo}-${apkFile.name}")
                    if (apkFile.name.endsWith(".aab")) {
                        binding.tvBuildLog.text = "✅ تم تنزيل حزمة Play Store (.aab) وحفظها في التنزيلات:\n${savedPath ?: apkFile.name}"
                        return@onSuccess
                    }
                    binding.tvBuildLog.text = "✅ اكتمل التنزيل وحُفظ في التنزيلات:\n${savedPath ?: apkFile.name}\nجاري فتح مثبت التطبيقات..."
                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", apkFile)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                }.onFailure { err ->
                    binding.btnDownloadApk.text = "استكمال التحميل 🔄"
                    binding.tvBuildLog.text = "⚠️ توقف التحميل: ${err.message}\nاضغط «استكمال التحميل 🔄» للمتابعة من حيث توقف."
                }
            }
        }

        binding.btnSaveApkToDownloads.setOnClickListener {
            val repo = binding.etRepoName.text.toString().trim()
            if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) {
                Toast.makeText(this, "اربط حساب GitHub واكتب اسم المستودع أولاً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (isDownloadingApk) {
                Toast.makeText(this, "⏳ جاري تنزيل APK بالفعل...", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            isDownloadingApk = true
            binding.btnSaveApkToDownloads.isEnabled = false
            binding.btnSaveApkToDownloads.text = "📥 جاري الحفظ 0%"
            binding.progressBuild.visibility = View.VISIBLE
            binding.tvProgressPercent.visibility = View.VISIBLE
            binding.progressBuild.isIndeterminate = false
            binding.progressBuild.progress = 0
            binding.tvProgressPercent.text = "0%"
            binding.tvBuildLog.text = "📥 جاري تنزيل وحفظ ملف APK مباشرة في مجلد التنزيلات..."
            lifecycleScope.launch {
                val res = GitHubClient.downloadLatestApk(githubToken, githubUser, repo, cacheDir) { pct, sizeInfo ->
                    withContext(Dispatchers.Main) {
                        binding.progressBuild.progress = pct
                        binding.tvProgressPercent.text = "$pct%"
                        binding.btnSaveApkToDownloads.text = "📥 حفظ $pct%"
                        binding.tvBuildLog.text = "📥 جاري تنزيل APK: $pct% ($sizeInfo)"
                    }
                }
                isDownloadingApk = false
                binding.btnSaveApkToDownloads.isEnabled = true
                res.onSuccess { apkFile ->
                    binding.btnSaveApkToDownloads.text = "حفظ APK 📥"
                    binding.progressBuild.progress = 100
                    binding.tvProgressPercent.text = "100%"
                    val savedPath = saveFileToDownloads(apkFile, "${repo}-${apkFile.name}")
                    if (savedPath != null) {
                        binding.tvBuildLog.text = "✅ تم حفظ الملف مباشرة في مجلد التنزيلات:\n$savedPath"
                        Toast.makeText(this@MainActivity, "✅ تم حفظ APK في التنزيلات", Toast.LENGTH_LONG).show()
                    } else {
                        binding.tvBuildLog.text = "⚠️ اكتمل التنزيل لكن تعذر النسخ إلى مجلد التنزيلات العام."
                    }
                }.onFailure { err ->
                    binding.btnSaveApkToDownloads.text = "حفظ APK 📥"
                    binding.tvBuildLog.text = "⚠️ تعذر حفظ APK: ${err.message}"
                }
            }
        }
    }

    private fun pollForToken(cid: String, deviceCode: String, intervalSec: Int) {
        lifecycleScope.launch {
            repeat(24) {
                delay((intervalSec.coerceAtLeast(5)) * 1000L)
                val tok = GitHubClient.pollDeviceToken(cid, deviceCode)
                if (tok != null) {
                    githubToken = tok
                    binding.etGithubToken.setText(tok)
                    val uRes = GitHubClient.getUsername(tok)
                    githubUser = uRes.getOrDefault("github-user")
                    getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE).edit()
                        .putString("gh_token", tok)
                        .putString("gh_user", githubUser)
                        .apply()
                    updateAccountBadge()
                    Toast.makeText(this@MainActivity, "✅ تم الربط المباشر بحساب @$githubUser", Toast.LENGTH_LONG).show()
                    return@launch
                }
            }
        }
    }

    private fun showQuickEditDialog() {
        val repo = binding.etRepoName.text.toString().trim()
        if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) return
        val etPath = android.widget.EditText(this).apply {
            hint = "مسار الملف مثل app/build.gradle.kts"
            setText("app/build.gradle.kts")
        }
        AlertDialog.Builder(this)
            .setTitle("✏️ فتح ملف من GitHub")
            .setView(etPath)
            .setPositiveButton("فتح") { _, _ ->
                val p = etPath.text.toString().trim()
                lifecycleScope.launch {
                    val res = GitHubClient.fetchRepoFile(githubToken, githubUser, repo, p)
                    res.onSuccess { (sha, content) ->
                        val etCode = android.widget.EditText(this@MainActivity).apply {
                            setText(content)
                            minLines = 10
                            textSize = 11f
                        }
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("تعديل $p")
                            .setView(etCode)
                            .setPositiveButton("حفظ وبناء") { _, _ ->
                                lifecycleScope.launch {
                                    val uRes = GitHubClient.updateRepoFile(githubToken, githubUser, repo, p, etCode.text.toString(), sha)
                                    Toast.makeText(this@MainActivity, if (uRes.isSuccess) "✅ تم التعديل وبدء البناء!" else "❌ ${uRes.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                            .setNegativeButton("إلغاء", null)
                            .show()
                    }.onFailure { Toast.makeText(this@MainActivity, "❌ ${it.message}", Toast.LENGTH_LONG).show() }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showWebToApkDialog() {
        val repo = binding.etRepoName.text.toString().trim()
        if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) {
            Toast.makeText(this, "اربط حساب GitHub واكتب اسم المستودع أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }
        val etName = android.widget.EditText(this).apply { hint = "اسم التطبيق (مثلاً: MySite)" }
        val etUrl = android.widget.EditText(this).apply { hint = "رابط الموقع (https://...)" }
        box.addView(etName); box.addView(etUrl)
        AlertDialog.Builder(this)
            .setTitle("🌐 تحويل موقع إلى APK")
            .setView(box)
            .setPositiveButton("إنشاء وبناء") { _, _ ->
                val appName = etName.text.toString().trim().ifEmpty { "WebApp" }
                val url = etUrl.text.toString().trim().ifEmpty { "https://google.com" }
                val zipFile = createWebToApkZip(appName, url)
                selectedZipUri = Uri.fromFile(zipFile)
                binding.tvSelectedZip.text = "تم توليد مشروع Web-to-APK: $appName"
                binding.btnUploadAndBuild.performClick()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun createWebToApkZip(appName: String, targetUrl: String): java.io.File {
        val outZip = java.io.File(cacheDir, "web_to_apk.zip")
        val files = mapOf(
            ".github/workflows/build.yml" to "name: Build\non: [push]\njobs:\n  build:\n    runs-on: ubuntu-latest\n    steps:\n      - uses: actions/checkout@v4\n      - uses: actions/setup-java@v4\n        with: { java-version: '17', distribution: 'temurin' }\n      - uses: gradle/actions/setup-gradle@v4\n        with: { gradle-version: '8.11' }\n      - run: gradle assembleDebug --no-daemon\n      - uses: actions/upload-artifact@v4\n        with: { name: app-debug, path: app/build/outputs/apk/debug/*.apk }\n",
            "settings.gradle.kts" to "pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }\nrootProject.name = \"$appName\"\ninclude(\":app\")\n",
            "build.gradle.kts" to "plugins { id(\"com.android.application\") version \"8.4.2\" apply false; id(\"org.jetbrains.kotlin.android\") version \"1.9.24\" apply false }\n",
            "gradle.properties" to "org.gradle.jvmargs=-Xmx2048m\nandroid.useAndroidX=true\n",
            "app/build.gradle.kts" to "plugins { id(\"com.android.application\"); id(\"org.jetbrains.kotlin.android\") }\nandroid { namespace = \"com.lynx.webapp\"; compileSdk = 34; defaultConfig { applicationId = \"com.lynx.webapp\"; minSdk = 24; targetSdk = 34; versionCode = 1; versionName = \"1.0\" }; compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }; kotlinOptions { jvmTarget = \"17\" } }\ndependencies { implementation(\"androidx.appcompat:appcompat:1.6.1\") }\n",
            "app/src/main/AndroidManifest.xml" to "<?xml version=\"1.0\" encoding=\"utf-8\"?><manifest xmlns:android=\"http://schemas.android.com/apk/res/android\"><uses-permission android:name=\"android.permission.INTERNET\"/><uses-permission android:name=\"android.permission.ACCESS_FINE_LOCATION\"/><application android:label=\"$appName\" android:usesCleartextTraffic=\"true\" android:theme=\"@style/Theme.AppCompat.Light.NoActionBar\"><activity android:name=\".MainActivity\" android:exported=\"true\"><intent-filter><action android:name=\"android.intent.action.MAIN\"/><category android:name=\"android.intent.category.LAUNCHER\"/></intent-filter></activity></application></manifest>",
            "app/src/main/java/com/lynx/webapp/MainActivity.kt" to "package com.lynx.webapp\nimport android.content.Intent\nimport android.net.Uri\nimport android.os.Bundle\nimport android.view.View\nimport android.webkit.*\nimport android.widget.FrameLayout\nimport android.widget.ProgressBar\nimport androidx.activity.result.contract.ActivityResultContracts\nimport androidx.appcompat.app.AppCompatActivity\nclass MainActivity : AppCompatActivity() {\n  private lateinit var w: WebView\n  private var fileCb: ValueCallback<Array<Uri>>? = null\n  private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res -> val uri = res.data?.data; fileCb?.onReceiveValue(if (uri != null) arrayOf(uri) else null); fileCb = null }\n  override fun onCreate(b: Bundle?) {\n    super.onCreate(b)\n    val root = FrameLayout(this)\n    w = WebView(this)\n    val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }\n    w.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = true; setGeolocationEnabled(true) }\n    w.webViewClient = WebViewClient()\n    w.webChromeClient = object : WebChromeClient() {\n      override fun onProgressChanged(v: WebView?, p: Int) { pb.progress = p; pb.visibility = if (p < 100) View.VISIBLE else View.GONE }\n      override fun onGeolocationPermissionsShowPrompt(origin: String?, cb: GeolocationPermissions.Callback?) { cb?.invoke(origin, true, false) }\n      override fun onShowFileChooser(v: WebView?, cb: ValueCallback<Array<Uri>>?, p: FileChooserParams?): Boolean { fileCb = cb; picker.launch(p?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = \"*/*\" }); return true }\n    }\n    w.loadUrl(\"$targetUrl\")\n    root.addView(w)\n    root.addView(pb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 10))\n    setContentView(root)\n  }\n  @Deprecated(\"Deprecated in Java\") override fun onBackPressed() { if (w.canGoBack()) w.goBack() else super.onBackPressed() }\n}"
        )
        java.util.zip.ZipOutputStream(java.io.FileOutputStream(outZip)).use { zos ->
            for ((k, v) in files) {
                zos.putNextEntry(java.util.zip.ZipEntry(k))
                zos.write(v.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return outZip
    }

    private fun startAiAutoFix(log: String) {
        val repo = binding.etRepoName.text.toString().trim()
        if (githubToken.isBlank() || githubUser.isBlank() || repo.isEmpty()) {
            Toast.makeText(this, "اربط حساب GitHub واكتب اسم المستودع أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val detected = Regex("""(app/[A-Za-z0-9_./-]+\.(?:kt|java|xml|kts|gradle|properties)|\.github/workflows/[A-Za-z0-9_.-]+\.ya?ml|build\.gradle\.kts|settings\.gradle\.kts)""")
            .find(log)?.value ?: "app/build.gradle.kts"
        val etPath = android.widget.EditText(this).apply { setText(detected) }
        AlertDialog.Builder(this)
            .setTitle("🛠️ الملف المطلوب إصلاحه")
            .setMessage("تأكد من مسار الملف المستخرج من سجل الخطأ:")
            .setView(etPath)
            .setPositiveButton("جلب وإصلاح بالذكاء الاصطناعي") { _, _ ->
                val path = etPath.text.toString().trim()
                if (path.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "🤖 جاري جلب $path وإصلاحه...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val fRes = GitHubClient.fetchRepoFile(githubToken, githubUser, repo, path)
                    fRes.onSuccess { (sha, content) ->
                        val ruleFix = GitHubClient.tryRuleBasedRepoFix(path, content, log)
                        val fixRes = if (ruleFix != null) Result.success(ruleFix) else GitHubClient.aiFixFileContent(path, content, log, githubToken)
                        fixRes.onSuccess { fixedCode ->
                            val etFixed = android.widget.EditText(this@MainActivity).apply {
                                setText(fixedCode)
                                minLines = 10
                                textSize = 11f
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("✅ مراجعة الإصلاح: $path")
                                .setView(etFixed)
                                .setPositiveButton("رفع وإعادة البناء 🚀") { _, _ ->
                                    lifecycleScope.launch {
                                        val uRes = GitHubClient.updateRepoFile(githubToken, githubUser, repo, path, etFixed.text.toString(), sha)
                                        Toast.makeText(this@MainActivity, if (uRes.isSuccess) "✅ تم رفع الإصلاح وبدأ البناء!" else "❌ ${uRes.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                                .setNegativeButton("إلغاء", null)
                                .show()
                        }.onFailure { err ->
                            Toast.makeText(this@MainActivity, "❌ تعذر الإصلاح: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, "❌ ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showRenameAppDialog() {
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val et = android.widget.EditText(this).apply {
            hint = "اكتب اسم التطبيق الجديد"
            setText(customAppName)
        }
        AlertDialog.Builder(this)
            .setTitle("✏️ تغيير اسم التطبيق")
            .setView(et)
            .setPositiveButton("حفظ الاسم") { _, _ ->
                customAppName = et.text.toString().trim()
                prefs.edit().putString("custom_app_name", customAppName).apply()
                binding.btnRenameApp.text = if (customAppName.isNotEmpty()) "اسم التطبيق: $customAppName ✏️" else "تغيير اسم التطبيق ✏️"
                Toast.makeText(this, if (customAppName.isNotEmpty()) "✅ سيُسمى التطبيق: $customAppName" else "تمت استعادة الاسم الأصلي", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showCustomizeDialog() {
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }
        val etName = android.widget.EditText(this).apply {
            hint = "اسم التطبيق الجديد (اتركه فارغاً للإبقاء)"
            setText(customAppName)
        }
        val etId = android.widget.EditText(this).apply {
            hint = "applicationId (مثل com.example.app)"
            setText(customAppId)
        }
        val etVer = android.widget.EditText(this).apply {
            hint = "رقم الإصدار (مثل 1.5.0)"
            setText(customVersionName)
        }
        box.addView(etName); box.addView(etId); box.addView(etVer)
        AlertDialog.Builder(this)
            .setTitle("⚙️ تخصيص التطبيق قبل الرفع")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                customAppName = etName.text.toString().trim()
                customAppId = etId.text.toString().trim()
                customVersionName = etVer.text.toString().trim()
                prefs.edit()
                    .putString("custom_app_name", customAppName)
                    .putString("custom_app_id", customAppId)
                    .putString("custom_ver", customVersionName)
                    .apply()
                Toast.makeText(this, "✅ تم حفظ التخصيصات", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun updateAccountBadge() {
        binding.tvAccountBadge.text = if (githubUser.isNotBlank()) "@$githubUser ✓" else "غير مربوط"
    }

    private fun resolveAppBaseNameFromZip(uri: Uri?): String {
        var rawName = ""
        if (uri != null) {
            try {
                if (uri.scheme == "content") {
                    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) rawName = c.getString(idx).orEmpty()
                        }
                    }
                }
                if (rawName.isBlank()) rawName = uri.lastPathSegment.orEmpty()
            } catch (_: Exception) { }
        }
        val cleaned = rawName
            .substringAfterLast('/')
            .replace(Regex("\\.zip$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[^a-zA-Z0-9]+"), "-")
            .trim('-')
            .lowercase()
            .take(24)
            .trimEnd('-')
        return if (cleaned.isNotBlank()) cleaned else "yemenbuild-app"
    }

    private fun resolveDisplayFileName(uri: Uri): String {
        var name = ""
        try {
            if (uri.scheme == "content") {
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) name = c.getString(idx).orEmpty()
                    }
                }
            }
            if (name.isBlank()) name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
        } catch (_: Exception) { }
        return if (name.isNotBlank()) name else "project.zip"
    }

    private fun saveProjectSlots() {
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val arr = org.json.JSONArray()
        for (s in projectSlots) {
            arr.put(org.json.JSONObject().apply {
                put("id", s.id)
                put("repo", s.repoName)
                put("zipUri", s.zipUri)
                put("zipName", s.zipName)
                put("status", s.status)
            })
        }
        prefs.edit()
            .putString("project_slots_json", arr.toString())
            .putInt("active_slot_index", activeSlotIndex)
            .apply()
    }

    private fun loadProjectSlots() {
        projectSlots.clear()
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val raw = prefs.getString("project_slots_json", "").orEmpty()
        if (raw.isNotBlank()) {
            try {
                val arr = org.json.JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    projectSlots.add(
                        ProjectSlot(
                            id = o.optString("id", System.currentTimeMillis().toString()),
                            repoName = o.optString("repo", "yemenbuild-app"),
                            zipUri = o.optString("zipUri", ""),
                            zipName = o.optString("zipName", "project.zip"),
                            status = o.optString("status", "جاهز")
                        )
                    )
                }
                activeSlotIndex = prefs.getInt("active_slot_index", if (projectSlots.isNotEmpty()) 0 else -1)
                if (activeSlotIndex !in projectSlots.indices) activeSlotIndex = projectSlots.lastIndex
            } catch (_: Exception) { }
        }
    }

    private fun applySlotToEditor(index: Int) {
        if (index !in projectSlots.indices) return
        val slot = projectSlots[index]
        activeSlotIndex = index
        binding.etRepoName.setText(slot.repoName)
        if (slot.zipUri.isNotBlank()) {
            try {
                selectedZipUri = Uri.parse(slot.zipUri)
                binding.tvSelectedZip.text = "الخانة #${index + 1}: ${slot.zipName}"
            } catch (_: Exception) { }
        }
        saveProjectSlots()
    }

    private fun renderProjectSlots() {
        binding.tvSlotsTitle.text = "🗂️ خانات المشاريع (${projectSlots.size}/$maxSlots)"
        val container = binding.layoutSlotsContainer
        container.removeAllViews()
        if (projectSlots.isEmpty()) {
            val emptyTv = android.widget.TextView(this).apply {
                text = "لا توجد خانات مضافة بعد — اضغط «➕ إضافة خانة» لاختيار ملفات ZIP."
                setTextColor(getColor(R.color.text_secondary))
                textSize = 11f
                setPadding(4, 6, 4, 6)
            }
            container.addView(emptyTv)
            return
        }
        projectSlots.forEachIndexed { idx, slot ->
            val isActive = (idx == activeSlotIndex)
            val card = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isActive) R.drawable.bg_card_gold else R.drawable.bg_badge)
                setPadding(24, 16, 20, 16)
                val lp = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.topMargin = 10
                layoutParams = lp
                setOnClickListener {
                    applySlotToEditor(idx)
                    renderProjectSlots()
                    Toast.makeText(this@MainActivity, "تم تفعيل الخانة #${idx + 1}: ${slot.repoName}", Toast.LENGTH_SHORT).show()
                }
            }
            val infoCol = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleTv = android.widget.TextView(this).apply {
                text = (if (isActive) "✅ " else "📦 ") + "#${idx + 1} • ${slot.repoName}"
                setTextColor(getColor(if (isActive) R.color.accent_cyan else R.color.text_primary))
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val subTv = android.widget.TextView(this).apply {
                text = "${slot.zipName} • ${slot.status}"
                setTextColor(getColor(R.color.text_secondary))
                textSize = 10.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            infoCol.addView(titleTv)
            infoCol.addView(subTv)
            val btnDel = android.widget.TextView(this).apply {
                text = "🗑️"
                textSize = 16f
                setPadding(18, 6, 6, 6)
                setOnClickListener {
                    projectSlots.removeAt(idx)
                    if (activeSlotIndex >= projectSlots.size) activeSlotIndex = projectSlots.lastIndex
                    saveProjectSlots()
                    renderProjectSlots()
                }
            }
            card.addView(infoCol)
            card.addView(btnDel)
            container.addView(card)
        }
    }

    private fun saveFileToDownloads(sourceFile: java.io.File, displayName: String): String? {
        return try {
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val mime = if (safeName.endsWith(".aab", ignoreCase = true)) {
                "application/octet-stream"
            } else {
                "application/vnd.android.package-archive"
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                contentResolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                "Downloads/$safeName"
            } else {
                val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val dest = java.io.File(dir, safeName)
                sourceFile.copyTo(dest, overwrite = true)
                dest.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadAccountsList(): MutableList<Pair<String, String>> {
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val list = mutableListOf<Pair<String, String>>()
        val raw: String = prefs.getString("gh_accounts_json", "[]").orEmpty()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val u = obj.optString("user", "")
                val t = obj.optString("token", "")
                if (u.isNotBlank() && t.isNotBlank()) list.add(u to t)
            }
        } catch (_: Exception) { }
        // Auto-migrate legacy single account if list is empty
        if (list.isEmpty() && githubUser.isNotBlank() && githubToken.isNotBlank()) {
            list.add(githubUser to githubToken)
            persistAccountsList(list)
        }
        return list
    }

    private fun persistAccountsList(list: List<Pair<String, String>>) {
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val arr = org.json.JSONArray()
        for ((u, t) in list) {
            arr.put(org.json.JSONObject().apply {
                put("user", u)
                put("token", t)
            })
        }
        prefs.edit().putString("gh_accounts_json", arr.toString()).apply()
    }

    private fun saveAccountToPool(user: String, token: String) {
        val list = loadAccountsList()
        val idx = list.indexOfFirst { it.first.equals(user, ignoreCase = true) }
        if (idx >= 0) {
            list[idx] = user to token
        } else {
            list.add(user to token)
        }
        persistAccountsList(list)
    }

    private fun showAccountsManagerDialog() {
        val prefs = getSharedPreferences("yemenbuild_prefs", MODE_PRIVATE)
        val list = loadAccountsList()
        if (list.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("إدارة حسابات GitHub")
                .setMessage("لا توجد حسابات مربوطة بعد. أدخل GitHub Token أو استخدم OAuth لربط أول حساب.")
                .setPositiveButton("حسناً", null)
                .show()
            return
        }
        val labels = list.map { (u, _) ->
            if (u.equals(githubUser, ignoreCase = true)) "✅ @$u (نشط حالياً)" else "👤 @$u"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("تبديل حساب GitHub (${list.size})")
            .setItems(labels) { _, which ->
                val (selectedUser, selectedToken) = list[which]
                githubUser = selectedUser
                githubToken = selectedToken
                prefs.edit()
                    .putString("gh_user", selectedUser)
                    .putString("gh_token", selectedToken)
                    .apply()
                binding.etGithubToken.setText(selectedToken)
                updateAccountBadge()
                Toast.makeText(this, "✅ تم التبديل إلى @$selectedUser", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("➕ إضافة حساب") { _, _ ->
                binding.etGithubToken.setText("")
                binding.etGithubToken.requestFocus()
                Toast.makeText(this, "ألصق Token الحساب الجديد ثم اضغط «حفظ وربط الحساب»", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showAndroidStudioBuildDialog() {
        val steps = """
1. Android Studio: فك الضغط ← Open ← انتظر مزامنة Gradle ← Build APK.

• فك الضغط: استخرج ملف ZIP المشروع إلى مجلد واضح بدون مسافات عربية معقدة.
• Open: اختر مجلد المشروع من File > Open.
• مزامنة Gradle: انتظر اكتمال تنزيل الاعتماديات (Gradle Sync).
• Build APK: من القائمة العلوية Build > Build Bundle(s) / APK(s) > Build APK(s).

ملاحظة: يمكنك استخدام هذا المسار المحلي بجانب البناء السحابي عبر GitHub Actions في أي وقت.
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("البناء المحلي عبر Android Studio")
            .setMessage(steps)
            .setPositiveButton("نسخ الخطوات") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("studio_steps", steps))
                Toast.makeText(this, "تم نسخ خطوات Android Studio", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }
}
