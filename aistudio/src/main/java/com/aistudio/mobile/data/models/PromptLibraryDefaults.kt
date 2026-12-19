package com.aistudio.mobile.data.models

import com.aistudio.mobile.data.local.PromptTemplateEntity

object PromptLibraryDefaults {
    val starterTemplates = listOf(
        PromptTemplateEntity(
            id = "tpl_android_compose",
            title = "بناء شاشة Jetpack Compose",
            content = "صمم لي شاشة Android احترافية بـ Jetpack Compose وMaterial 3 تدعم العربية RTL مع ViewModel وStateFlow.",
            modelId = "gemini-helium",
            createdAt = 1L
        ),
        PromptTemplateEntity(
            id = "tpl_gradle_fix",
            title = "إصلاح خطأ Gradle / GitHub Actions",
            content = "حلل سجل الخطأ التالي من بناء GitHub Actions واشرح السبب الجذري بالعربي مع الحل الجراحي الجاهز:",
            modelId = "gemini-helium",
            createdAt = 2L
        ),
        PromptTemplateEntity(
            id = "tpl_pdf_summary",
            title = "تلخيص احترافي لملف PDF",
            content = "لخّص الملف المرفق في نقاط تنفيذية واضحة مع الأرقام والتواريخ والقرارات المطلوبة فقط بدون حشو.",
            modelId = "gemini-helium",
            createdAt = 3L
        ),
        PromptTemplateEntity(
            id = "tpl_db_schema",
            title = "تصميم قاعدة بيانات Room + Supabase",
            content = "صمم لي جداول Room (Kotlin) وجداول PostgreSQL المقابلة لها في Supabase مع العلاقات والفهارس والمزامنة.",
            modelId = "gemini-helium",
            createdAt = 4L
        ),
        PromptTemplateEntity(
            id = "tpl_marketing_ar",
            title = "إعلان تسويقي جذاب بالعربية",
            content = "اكتب إعلاناً قصيراً ومقنعاً لتطبيق أندرويد جديد بأسلوب احترافي سهل مع دعوة واضحة للتجربة والتحميل.",
            modelId = "gemini-helium",
            createdAt = 5L
        ),
        PromptTemplateEntity(
            id = "tpl_translate_pro",
            title = "ترجمة تقنية دقيقة",
            content = "ترجم النص التالي إلى العربية التقنية السلسة مع الحفاظ على المصطلحات البرمجية والأكواد كما هي:",
            modelId = "gemini-helium",
            createdAt = 6L
        )
    )
}
