# Herafi Pro — التنفيذ التقني (خطوة 2 من خطة التسعير)

هذا الملف يوثّق ما نُفِّذ في الفرع `feat/monetization-core`، وما يبقى يدويًا على
المستخدم قبل أن يصبح الاشتراك قابلًا للشراء فعليًا.

القرارات المعتمدة (2026-12-09): D1–D8، Q1–Q6 في `monetization-plan.md` §8.
الخطة المعتمدة: Play Billing حصريًا للسلع الرقمية، والتحقق من الشراء يتم على
الخادم فقط (Edge Function) — التطبيق لا يعترف بأي شراء بنفسه.

## ما الذي نُفِّذ في هذا الفرع

| المكوّن | الملف | الوصف |
|---|---|---|
| جدول المشتريات والاشتراكات | `supabase/migrations/029_purchases.sql` | `purchases` + `subscriptions` مع RLS (قراءة المالك فقط، لا كتابة من العميل)، دالة `craftsman_has_pro()` (service_role فقط)، دالة إغلاق الاشتراكات المنتهية + cron كل ساعة `herafi-close-subscriptions`، وربط `sponsored_listings.purchase_id` لإبطال التعزيز عند الاسترداد. |
| فحص بنيوي | `supabase/migrations/029_purchases_test.sql` | فحص RLS/الصلاحيات/cron/القيود؛ يُشغَّل يدويًا بعد تطبيق الترحيل. |
| التحقق من الشراء | `supabase/functions/verify-play-purchase/index.ts` | Edge Function بوضعين: (أ) استدعاء من التطبيق بـ JWT المستخدم → تحقق عبر Google androidpublisher v3 + `acknowledge` + كتابة `purchases`/`subscriptions` (idempotent على `purchase_token`) + منح مواضع التعزيز (boost). (ب) RTDN عبر Pub/Sub (`RTDN_SECRET`) لإعادة المزامنة عند التجديد/الإلغاء/الاسترداد. |
| الاشتراك في التطبيق | `app/src/main/java/com/example/data/billing/ProBilling.kt` | غلاف BillingClient 8.0.0: استعلام `pro_monthly`/`pro_annual`، إطلاق تدفق الشراء، إعادة قراءة الاستحقاق من الخادم، إعادة محاولة المشتريات غير المكتملة عند الإقلاع. لا acknowledge من العميل. |
| Supabase API | `app/src/main/java/com/example/data/remote/SupabaseApi.kt` | `GET rest/v1/subscriptions` (`getMySubscription`) + نموذج `RemoteSubscription`. |
| حالة الواجهة | `MainViewModel.kt` | `proUiState: StateFlow<ProUiState>`، `buyPro(activity, productId)`، `refreshProEntitlement()`، استدعاء refresh عند `openSettings()` و`init`، و`onCleared()` لإفراغ اتصال Billing. |
| واجهة المستخدم | `SettingsDialog.kt` + `Localization.kt` | قسم «Herafi Pro» في الإعدادات (يظهر للحرفيين فقط): الحالة (مجاني / نشط حتى تاريخ / نشط دون تجديد)، مزايا (3 تخصصات · 20 صورة · أولوية ظهور)، زرّا اشتراك (شهري 900 دج / سنوي 9 000 دج مع شهرين مجانًا)، ملاحظة Google Play، رسائل خطأ. النصوص بالعربية/الفرنسية/الإنجليزية. |
| تبعية الفوترة | `gradle/libs.versions.toml`، `app/build.gradle.kts` | `com.android.billingclient:billing:8.0.0` (واجهة API تم التحقق منها محليًا مقابل الـ AAR؛ billing 7 غير مخزّن محليًا). |

## ما يبقى على المستخدم (بالترتيب)

1. **تطبيق الترحيل على الإنتاج** (يدويًا، SQL Editor في مشروع herafi-dz فقط):
   الصق محتوى `supabase/migrations/029_purchases.sql` ثم نفّذه، ثم شغل
   `029_purchases_test.sql` للتحقق. لا تشغّله على أي مشروع آخر.
2. **نشر الدالة**: `supabase functions deploy verify-play-purchase --project-ref <herafi-dz-ref>`
3. **أسرار الدالة** (`supabase secrets set`):
   - `GOOGLE_SERVICE_ACCOUNT_JSON` — مفتاح حساب خدمة من Google Cloud مُخوَّل
     لـ Google Play Android Developer API (صلاحية «View financial data» /
     «Manage orders and subscriptions»).
   - `RTDN_SECRET` — سر مشترك للتحقق من إشعارات Pub/Sub (اختياري لكن مُوصى به).
   - `PLAY_PACKAGE_NAME=com.aistudio.algeriacraftsmen.dzmprq`
4. **إعداد Google Play Console**:
   - تفعيل Play Billing (حساب التاجر/merchant account) إن لم يكن مفعّلًا.
   - إنشاء منتجَي اشتراك: `pro_monthly` (900 دج/شهر) و`pro_annual` (9 000 دج/سنة) — السعر النهائي والعروض تُدار من Play Console ولا يمكن تغييرها من داخل التطبيق.
   - ربط RTDN (Pub/Sub topic) بقناة الإشعارات وتمرير الـ secret للدالة.
   - إضافة حسابات اختبار ترخيص (License testing) لاختبار الشراء دون دفع حقيقي.
5. **ترقية الإصدار**: أي بناء يتضمن ميزة الاشتراك يحتاج versionCode أعلى من 17
   وإصدارًا جديدًا يُرسَل للمراجعة. الإصدار الحالي (1.8.0 / vc 17) قيد المراجعة الآن
   ولا يحتوي على كود الدفع.
6. **الاختبار على جهاز حقيقي** بحساب ترخيص: شراء `pro_monthly` ← تحقق من
   ظهور حالة «نشط» في الإعدادات، ثم استرداد (refund) من Play Console ← يجب أن
   تختفي الميزة خلال دقائق (RTDN) أو بعد إعادة فتح التطبيق (إعادة القراءة).

## ملاحظات وقرارات

- **لا تُمنح أي صلاحية محليًا**: التطبيق لا يكتب جداول الشراء ولا يعترف
  بالمشتريات؛ الخادم فقط يقرر. تسريب `purchaseToken` لا يمنح Pro إلا بعد تحقق
  Google منه على الخادم.
- **الاسترداد**: عند RTDN من نوع `SUBSCRIPTION_REVOKED` تُعلَّم `subscriptions.status='canceled'`
  وينتهي الاستحقاق فورًا (أو تُربط `sponsored_listings.purchase_id` لإبطال التعزيز).
- **رسالة وظيفية للحدود**: عدد التخصصات/الصور (1/3 مجانًا ← 3/20 لـ Pro) غير
  مرهون بعد بفحص `craftsman_has_pro()` في الكود؛ الاشتراك حاليًا يمنح الحالة
  فقط. تفعيل الحدود يتطلب تمرير الحالة إلى شاشات التسجيل/تعديل الملف — تُركت
  للخطوة التالية حتى لا يتضخم هذا الفرع.
- **الإعلانات (boost)**: `boost_wilaya` / `boost_national` لم تُنفَّذ بعد في
  الواجهة؛ الدالة تدعم منح المواضع لكن لا يوجد زر شراء لها بعد (Q3: مدموجة داخل
  تدفق الإعلان لاحقًا).
- **لا منطق دفع خلف طبقة feature-flag**: الشيفرة موجودة لكن لن تعمل فعليًا
  إلا بعد إنشاء المنتجات في Play Console وتطبيق الترحيل؛ قبلها زر الشراء
  يعرض «المنتجات غير متاحة حالياً» (productsAvailable=false) بدل أن ينهار.

## التراجع

حذف الفرع `feat/monetization-core` لا يؤثر في التطبيق الحالي (1.8.0 قيد
المراجعة). التراجع عن الترحيل: إسقاط `subscriptions` و`purchases` وحذف cron
`herafi-close-subscriptions` وإزالة عمود `sponsored_listings.purchase_id`.
