# YemenBuild Suite (YemenBuild v3.1 + AIStudioMobile)

مشروع Gradle موحّد يضم تطبيقين مستقلين جنباً إلى جنب، وكلاهما يوقّع تلقائياً بنفس مفتاح التوقيع الثابت (`app/yemenbuild.keystore`) حتى لا تتغيّر بصمة SHA-1 بين البناءات:

- **`:app` — YemenBuild v3.1.0-StudioAndGitHub** (`com.lynx.yemenbuild`)
- **`:aistudio` — AIStudioMobile** (`com.aistudio.mobile`)

## البصمات الثابتة التلقائية (من `app/yemenbuild.keystore`)
- **SHA-1:** `04:D3:95:98:7C:02:66:79:25:1B:C4:E1:2B:01:79:C0:61:69:E7:8C`
- **SHA-256:** `7A:B1:35:25:B7:10:0B:E2:E5:88:DD:7B:64:04:79:D6:3E:79:A4:79:B5:42:79:B6:DB:F8:A6:D3:B3:C9:26:1D`

## البناء التلقائي عبر GitHub Actions
يقوم `.github/workflows/build.yml` تلقائياً بـ:
1. استخراج بصمة `SHA-1` و`SHA-256` عبر `keytool` وإظهارها في ملخص الـ Workflow (`$GITHUB_STEP_SUMMARY`) ورفعها كملف `signing-fingerprints`.
2. بناء ورفع حزمتَي APK منفصلتين باستخدام **JDK 17** و**Gradle 8.11**:
   - `YemenBuild-debug`
   - `AIStudioMobile-debug`

## تفعيل تسجيل الدخول عبر قوقل في AIStudioMobile
1. في **Google Cloud Console** أضف **Android OAuth 2.0 Client ID** لمرة واحدة باستخدام:
   - Package name: `com.aistudio.mobile`
   - SHA-1: `04:D3:95:98:7C:02:66:79:25:1B:C4:E1:2B:01:79:C0:61:69:E7:8C`
2. أنشئ **Web OAuth 2.0 Client ID** والصقه داخل تبويب **الإعدادات** في التطبيق ثم اضغط **دخول بقوقل**.
3. يمكنك أيضاً نسخ البصمة مباشرة من داخل التطبيق عبر زر **نسخ بصمة SHA-1** في شاشة الإعدادات.


## خيارات دمج قواعد البيانات المدمجة (الكل جاهز)
تم إضافة وحدة مشتركة **`:shared-db`** وترقية قاعدة البيانات المحلية مع دعم 4 خيارات للمزامنة بدون الحاجة لتعديلات معقدة أثناء البناء:

1. **Room v2 المحلي (`ai_studio_mobile.db`):** جداول `sessions`، `messages`، `prompt_templates`، `media_items`، `usage_logs` مع `MIGRATION_1_2` وتصدير نسخة احتياطية JSON كاملة.
2. **Firebase Firestore (REST API):** يعمل مباشرة دون الحاجة لإضافة `google-services.json` وقت البناء؛ أدخل `Firebase Project ID` في الإعدادات واضغط **مزامنة الآن**.
3. **Supabase (PostgreSQL):** أدخل `Supabase URL` و`Anon Key` في الإعدادات وأنشئ هذا الجدول مرة واحدة في SQL Editor:
```sql
create table if not exists sessions (
  id text primary key,
  title text,
  model_id text,
  message_count int,
  total_tokens int,
  updated_at bigint
);
```
4. **Google Apps Script + Google Sheets:** أدخل رابط نشر Web App الخاص بك في الإعدادات لإرسال سجل المحادثات تلقائياً إلى جدول Google Sheets.


## خدمة Helium للمهام الكاملة (`gemini-helium`)
- تم اعتماد **`gemini-helium`** كنموذج افتراضي جديد بديلاً لـ `gemini-4-hydrogen` مع مستوى تفكير افتراضي **`HIGH`**.
- أضيفت خدمة **`HeliumTaskService.kt`** لتنفيذ المهام متعددة الخطوات مع تفعيل البحث في جوجل (Grounding) وتنفيذ الأكواد (Code Execution) وتسجيل استهلاك التوكنز في `Room v2`.
- يمكنك تشغيلها مباشرة من زر **تشغيل خدمة Helium للمهام الكاملة** في شاشة المحادثة أو باختيار `gemini-helium` من لوحة **إعدادات التشغيل**.


## تطبيق أدوات المدمج (`:adawat` — `Adawat v2.2.0-Universal`)
- الحزمة: `com.lynx.adawat` (محفوظ بالكامل بدون تعديل على الكود أو الأيقونات أو مفتاح التوقيع `adawat/adawat.keystore`).
- البناء التلقائي عبر GitHub Actions يرفع حزمة APK باسم **`Adawat-debug`**.
- **بصمات `adawat.keystore` الثابتة:**
  - **SHA-1:** `07:3B:8C:1A:FA:47:ED:9D:28:CB:B0:C3:6E:F0:91:A7:3B:76:33:A5`
  - **SHA-256:** `CE:8E:CA:C3:F2:A4:E9:5A:DA:3B:C1:BD:91:48:18:81:33:C9:9F:DB:1F:D7:A0:FE:13:60:A3:9F:BB:0A:0D:22`


## الميزات الجبارة المضافة (تبويب **الأدوات** — `SuperToolsScreen`)
1. **منشئ مشاريع أندرويد بضغطة زر (`ProjectBuilderService.kt`):** اكتب فكرة التطبيق ← يولّد **Helium** الملفات ويحزمها `ZIP` ← زر مباشر لإرساله إلى **YemenBuild**.
2. **المساعد الصوتي الفوري (`VoiceAssistantHelper.kt`):** تحدث بالعربية (`RecognizerIntent`) واستمع للرد الصوتي (`TextToSpeech`).
3. **تنفيذ المهام في الخلفية (`HeliumBackgroundService.kt`):** Foreground Service مع إشعار عند بدء وانتهاء المهمة وحفظ النتيجة في `Room v2`.
4. **مكتبة القوالب الذكية (`PromptLibraryDefaults.kt`):** قوالب عربية جاهزة (Compose، حل أخطاء Gradle، تلخيص PDF، تصميم قواعد البيانات، تسويق، ترجمة) مع حفظ القوالب الخاصة بك في `Room v2`.
5. **طبيب البناء التلقائي (`Build Doctor`):** الصق أي سجل خطأ من GitHub Actions/Gradle ليحلله **Helium** ويقدم الحل الجاهز.
