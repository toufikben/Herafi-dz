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

1. **تطبيق الترحيل على الإنتاج** ✅ تم (2026-12-09): طُبّق `029_purchases.sql` على
   herafi-dz عبر SQL Editor، ونجح `029_purchases_test.sql` (16 تأكيدًا بنيويًا:
   RLS، غياب سياسات كتابة، صلاحيات الدوال، cron، قيود الحالة).
2. **نشر الدالة** ✅ تم: `supabase functions deploy verify-play-purchase
   --project-ref jyrastccksxfqclxrukp --no-verify-jwt --yes` (التحقق من JWT يتم
   داخل الدالة نفسها؛ مسار RTDN لا يحمل JWT مستخدم عمدًا).
3. **أسرار الدالة** ✅ تم ضبطها: `GOOGLE_SERVICE_ACCOUNT_JSON` (مفتاح حساب خدمة
   Google Cloud أدناه) و`RTDN_SECRET` و
   `PLAY_PACKAGE_NAME=com.aistudio.algeriacraftsmen.dzmprq`.
4. **إعداد Google Cloud / Play Console** — جزئي:
   - ✅ حساب خدمة `herafi-play-billing@github-actions-503320.iam.gserviceaccount.com`
     في مشروع GCP ‏`github-actions-503320`، دُعي كمستخدم Play بصلاحيات تطبيق حرفي:
     View app information + View app quality + **View financial data** (يمنح
     Purchases API). توكن OAuth يعمل؛ استعلام شراء تجريبي أعاد
     `applicationNotFound` ‏(404) — متوقع ما دام 1.8.0 غير منشور بعد، يُعاد فحصه
     بعد النشر.
   - ✅ RTDN كامل المسار: موضوع Pub/Sub ‏`herafi-rtdn` + دور Publisher للحساب
     النظامي `google-play-developer-notifications@system.gserviceaccount.com`
     + اشتراك Push ‏`herafi-rtdn-push` نحو الدالة (`?token=RTDN_SECRET`)،
     ومفعّل في Play Console لكل المنتجات. إشعار الاختبار من Play وصل الدالة بـ200.
   - ✅ **المنتجات الأربعة أُنشئت ومفعّلة** (2026-12-09): `pro_monthly` (900 دج/شهر،
     خطة monthly مفعّلة)، `pro_annual` (9 000 دج/سنة، خطة yearly مفعّلة)،
     `boost_wilaya` (1 200 دج، Active)، `boost_national` (2 500 دج، Active) — كلها
     بأسعار DZD لبقية الدول بالتحويل التلقائي. اكتُشف أن Payments profile موجود
     أصلًا بعملة DZD (لا حاجة لإنشائه). فُتح الإنشاء برفع بناء 1.9.0 من زر
     «Upload a new APK» بصفحة Subscriptions (مسودة Closed testing ‏Alpha محفوظة،
     **لم تُرسَل للمراجعة** لأن ذلك كان سيعيد تشغيل مراجعة إنتاج 1.8.0 — القرار
     بيد المستخدم). مختبرو الترخيص مضبوطون عبر قائمة «Herafi testers».
5. **ترقية الإصدار**: تم رفع الكود إلى 1.9.0 / vc 18 على هذا الفرع. يبقى دمج
   الفرع في `main` ورفع الـAAB وإرساله للمراجعة بعد انتهاء مراجعة 1.8.0 الحالية
   (لا يحتوي الإصدار الحالي على كود الدفع).
6. **الاختبار على جهاز حقيقي** بحساب ترخيص: شراء `pro_monthly` ← تحقق من
   ظهور حالة «نشط» في الإعدادات، ثم استرداد (refund) من Play Console ← يجب أن
   تختفي الميزة خلال دقائق (RTDN) أو بعد إعادة فتح التطبيق (إعادة القراءة).

## ملاحظات وقرارات

- **لا تُمنح أي صلاحية محليًا**: التطبيق لا يكتب جداول الشراء ولا يعترف
  بالمشتريات؛ الخادم فقط يقرر. تسريب `purchaseToken` لا يمنح Pro إلا بعد تحقق
  Google منه على الخادم.
- **الاسترداد**: عند RTDN من نوع `SUBSCRIPTION_REVOKED` تُعلَّم `subscriptions.status='canceled'`
  وينتهي الاستحقاق فورًا (أو تُربط `sponsored_listings.purchase_id` لإبطال التعزيز).
- **الإعلانات (boost)**: منفَّذة في الواجهة الآن (صفحة الإعلان: زرّا «وطني 2 500 دج»
  و«ولائي 1 200 دج» لسبعة أيام عبر Play Billing، والمسار اليدوي واتساب/تلغرام يبقى).
  الأزرار معطّلة تلقائيًا حتى تُنشأ المنتجات `boost_wilaya`/`boost_national` في Play Console.
- **حدود Pro (تخصصات/صور)**: لا يمكن فرضها على الأسطح الحالية بأمان: الحرفي له
  `categoryKey` واحد في المخطط والملف بلا صور؛ وحدّ الصور 3 الحالي يخص صور طلبات
  الخدمة (للعميل، مجاني دائمًا). فرض 3 تخصصات/20 صورة يتطلب ميزتين جديدتين
  (تخصصات متعددة + صور ملف) بمخطط وواجهة — خارج نطاق فرع الفوترة، ولم يُفرض أي
  حد على حقول خاطئة (مهارات/صور طلبات) حتى لا تُتلف بيانات المستعملين.
- **لا منطق دفع خلف طبقة feature-flag**: الشيفرة موجودة لكن لن تعمل فعليًا
  إلا بعد إنشاء المنتجات في Play Console وتطبيق الترحيل؛ قبلها زر الشراء
  يعرض «المنتجات غير متاحة حالياً» (productsAvailable=false) بدل أن ينهار.

## حالة التنفيذ على جهاز المطوّر (2026-12-09)

نُفّذ عبر متصفح Chrome المسجّل بحسابات المستخدم (Supabase + Google Cloud + Play):

- **Supabase** (مشروع herafi-dz، مرجع `jyrastccksxfqclxrukp` — لا غيره): طُبّق ترحيل
  029 + فحصه، نُشرت `verify-play-purchase` بـ`--no-verify-jwt`، وضُبطت الأسرار
  الثلاثة. توكن CLI ‏(`herafi-billing-deploy`، محدود بمشروع herafi-dz وصلاحية كاملة
  له فقط) أُنشئ من لوحة Supabase للنشر ثم **حُذف** وأُبطلت نسخته المحلية.
- **Google Cloud** (مشروع `github-actions-503320`): أُنشئ حساب خدمة
  `herafi-play-billing` بمفتاح JSON (الأصل في
  `Downloads\github-actions-503320-e779c7581b11.json` على جهاز المستخدم؛ نفس
  المفتاح مضبوط سرًا في Supabase). موضوع Pub/Sub ‏`herafi-rtdn` واشتراك Push
  ‏`herafi-rtdn-push` جاهزان.
- **Play Console**: دُعي حساب الخدمة كمستخدم (Active) بصلاحيات تطبيق حرفي أعلاه؛
  فُعّل RTDN ورُبط بالموضوع وحُفظ؛ «Send test notification» وصل الدالة بـ200
  (سجلات Supabase 13:04). إصدار 1.8.0 قيد المراجعة **لم يُلمس** بأي شكل.
- `RTDN_SECRET` محفوظ أيضًا خارج المستودع في
  `C:\Users\Administrator\AppData\Local\Temp\opencode\herafi-rtdn-secret.txt`
  (قيمته ليست في git).
- **منتجات Play** ✅ أُنشئت ومفعّلة اليوم (انظر الخطوة 4)؛ وصول SA للـAPI كان
  `applicationNotFound` قبل النشر — يُعاد فحصه بعد نشر 1.8.0.
- **Closed testing**: رُفع بناء 1.9.0 (AAB) على مسار Alpha كمسودة محفوظة مع
  مختبِرين؛ **لم يُرسَل للمراجعة** (كان سيُعيد تشغيل مراجعة Production منذ 9 ديسمبر).
- اختبارات Robolectric قد تفشل عابرًا عند تنزيل تبعية Maven وقت التشغيل
  (`MavenArtifactFetcher` IOException)؛ إعادة تشغيل الوظيفة تكفي (حدثت 2026-12-09).

## تطبيق الأدمن المنفصل (2026-12-11)

قرار: تطبيقان من كود واحد عبر **productFlavor** ‏`admin` ‏(`applicationId`
مختلف `com.aistudio.algeriacraftsmen.admin`، ‏`BuildConfig.IS_ADMIN=true`،
اسم «حرفي DZ أدمن») بالإضافة إلى flavor ‏`user` الافتراضي للمتجر دون أي
تغيير. الأصلي يبقى كما هو دون أي تغيير في سلوكه أو نشره.

- **البوابة:** ‏`AdminScreen` في flavor ‏admin فقط (تفرّع في
  `MainActivity`): لا يدخل إلا بريد المشغّل؛ أي دخول آخر يُسجَّل خروجًا
  فورًا (`rejectNonOperator`)، والخادم يعيد التحقق داخل RPCs/الدالة.
- **الواجهة الأولى:** قائمة الطلبات المعلّقة (إعادة استعمال `AdminAdRequestCard`
  والـRPCs من 030)، ثم الإعلانات النشطة، ثم نموذج إضافة حرفي معلن، ثم
  إعلان يدوي لحرفي موجود.
- **إضافة حرفي معلن:** ‏Edge Function ‏`admin-create-craftsman`
  (service_role): تتحقق من بريد JWT المتصل وتُنشئ مستخدم Auth مؤكدًا
  (كلمة مرور مؤقتة) + بطاقة منشورة + إعلانًا اختياريًا (7 أيام) — دون
  تبديل جلسة المشغّل (سبب وجود الدالة: ‏signUp من العميل يبدّل الجلسة).
- **إعلان يدوي:** ‏RPC ‏`admin_create_sponsored_listing` ‏(ترحيل 032،
  security-definer بفحص بريد المشغّل) — الكتابة في
  ‏`sponsored_listings` تبقى خادمية فقط (028 لم يُمسّ).
- **التوزيع:** الأدمن لا يُرفع للمتجر العام: APK جانبي من CI artifacts
  أو Internal Testing منفصل لاحقًا؛ الأصلي يُرفع كالمعتاد (vc19 داخلي
  تم في 2026-12-10).
- **التحقق:** اختبار بوابة على محاكي GitHub ‏(`AdminGateFlowTest`،
  ‏workflow ‏`admin-gate-emulator-test.yml`): مستخدم اختبار غير مشغّل
  يُرفض ويُسجَّل خروجه. المسار الحي الكامل (دخول المشغّل الحقيقي +
  إضافة معلن) يُفحص على هاتف المالك بجلسته.

## التراجع

حذف الفرع `feat/monetization-core` لا يؤثر في التطبيق الحالي (1.8.0 قيد
المراجعة). التراجع عن الترحيل: إسقاط `subscriptions` و`purchases` وحذف cron
`herafi-close-subscriptions` وإزالة عمود `sponsored_listings.purchase_id`.

## تحقق المحاكي لميزة طلبات الإعلانات (2026-12-10)

المحاكي المحلي مستحيل على هذا الجهاز (x86 بلا Hypervisor، ARM64 غير مدعوم
على مضيف x86_64)، فالتحقق الكامل تم على محاكي GitHub Actions عبر
`.github/workflows/ad-request-emulator-test.yml` واختبار
`app/src/androidTest/java/com/example/AdRequestFlowTest.kt`:

- التشغيل الأخضر: ‏run ‏48550997677 — ‏«OK (1 test)». التدفق: حساب اختبار
  مؤكد مسبقًا (`EMU_TEST_EMAIL`/`EMU_TEST_PASSWORD` أسرار GitHub) ← تسجيل
  دخول REST + إنشاء حرفي اختبار + زرع `profiles.role=craftsman` ← دخول من
  الواجهة ← فتح البطاقة الخاصة يظهر زر «اطلب إعلاناً لهذا المحل» ← اختيار
  «إعلان ولائي» ← Toast نجاح «تم إرسال طلب الإعلان» + صف pending على
  الخادم ← بطاقة غريب بلا الزر. الأدلة (لقطات + شجرات) في artifact
  `ad-request-evidence`.
- الفحوص فشلت تباعًا على أخطاء حقيقية في الإنتاج، أُصلحت كلها:
  1. **`031_craftsmen_owner_delete.sql`** (طُبّق على الإنتاج): لا توجد
     سياسة DELETE على `craftsmen` أصلًا (سياسة المالك FOR UPDATE فقط)،
     فكل حذف REST كان صامتًا بلا أثر — حذف الحرفي من التطبيق لم يكن
     يُمحى من الخادم أبدًا ويظهر مجددًا بعد المزامنة.
  2. **تسجيل الدخول يكسر مع `user_metadata` غير النصية**: GoTrue يضع
     `email_verified` (boolean) لمستخدمي اللوحة/Admin، ونموذج
     `SupabaseAuthUser` كان `Map<String,String>` فانهار Moshi
     (`JsonDataException`) وتحوّل كل دخول من هذا النوع إلى
     `error_auth_unknown`. أصبحت القيم `Any?` وتُحوَّل لنصوص عند القراءة.
     (أُضيف أيضًا سجل `HerafiAuth` في تصنيف الأخطاء لهذا كُشف.)
  3. **`submitAdRequest` كان يرسل معرّف Room كما هو**: الصفوف المزامَنة
     تُخزَّن `remote_<uuid>`، والإرسال كما هو لعمود uuid يفشل دائمًا —
     أي أن زر طلب الإعلان لم يكن يعمل لأي مستخدم. يُجرَّد البادئة الآن.
  4. بوابة النوع: زر الملكية يظهر لأي مالك مسجّل، لكن `ownedCraftsman`
     لا يتحلّل إلا لنوع CRAFTSMAN؛ أُضيف سقوط (fallback) للصف المملوك
     مباشرة من `allCraftsmen` حتى لا تكون النقرة صامتة أبدًا.
- بقايا اختبار في الإنتاج: مستخدما auth يتيمين غير مؤكدين من محاولتي
  signup الأولى («emadtest…@gmail.com»)، وبروفايل/حساب اختبار المحاكي
  المؤكد (`herafi.emu.test@gmail.com`, دور craftsman). حرفي الاختبار
  يُحذف في نهاية كل تشغيل (يعمل الآن بفضل 031).
- لم يُحاكَ موافقة المشغّل (`approve_ad_request`) في هذا التشغيل؛
  رفض غير المشغّل مغطى بفحص `030_ad_requests_test.sql`.
