# خارطة طريق Herafi DZ

آخر تحديث: 2026-12-06 — الفرع `main` عند `5a34159`.

الترتيب أدناه مُلزم: لا تبدأ صفحة المتجر (ASO) قبل إنهاء الكود وقاعدة البيانات
والتحقق منهما بالكامل.

## P0 — الحالة قبل هذه الجولة (مُنجز)

- إصلاحات P1/P2 مدموجة: التقييمات ثنائية الاتجاه، الكشف المتبادل، تجميد
  التقييمات، صندوق الحرفي، `eq.` في PostgREST، الدور من السيرفر، تنظيف الجلسة،
  تصميم الإعدادات، الإيموجي، حقول نموذج الحرفي، ارتفاع قائمة الطلبات.
- CI أخضر وAPK منشور (Release `v1.8.0`).

## P1 — تسجيل البريد بدون SMTP (مُنجز ومدموج، PR #54)

**السبب المُثبت:** `mailer_autoconfirm=false` بلا SMTP مخصص ⇒ كل تسجيل يرسل
بريد تأكيد عبر المرسل المدمج (يصّل فريق المشروع فقط، وحدّ 2/ساعة) =
`429 over_email_send_rate_limit`. و`example.com` يُرفض بـ`400
email_address_invalid`. والتطبيق كان يعرض الهاتف/OTP فقط، ومزوّد SMS غير مهيأ.

**الحل المُنفّذ:**
- `public.register_email_account` (security definer): bcrypt cost 10، بريد
  مؤكد، هوية `email`، نتيجة JSON `{ok,error}`، رفض كلمة >72 بايت،
  `email_taken` عبر `unique_violation`.
- التطبيق: RPC ثم دخول عادي بكلمة المرور (جلسة حقيقية + دور السيرفر).
- شاشة التسجيل: البريد افتراضياً، كلمة المرور مرتين، والهاتف/OTP بديل.

**يتبقى:** فحص جهاز فقط (تسجيل عميل جديد وحرفي جديد من التطبيق).

## P2 — إكمال الكود وقاعدة البيانات (مُنجز)

1. **إزالة السعر كلياً** — مدموج (PR #56، commit `09b7bf1`):
   - `dailyRateDzd` و`quoted` من الواجهة/النماذج/الترتيب/DTOs،
     `SortOption.PRICE_LOW` و`priceFairnessScore` محذوفان.
   - Room v15 + `MIGRATION_14_15` تُعيد بناء `craftsmen` وتُعيد إنشاء 5 فهارس
     صريحة (`_category_idx`, `_wilaya_idx`, `_rating_idx`, `_owner_idx`,
     `_available_idx`).
   - `RemovePriceRegressionTest` + `IndexNamesMatchMigrationsTest`.
   - **`026_drop_daily_rate.sql` مُطبَّق على `herafi-dz`** بعد نشر نسخة لا تقرأ
     العمود. التحقق: `information_schema` لا يحمل `daily_rate_dzd`؛
     `select=*` لا يعيده؛ `select=daily_rate_dzd` يعيد `42703`؛
     `craftsmen_daily_rate_dzd_check` أُسقط؛ الفهارس
     (`_owner_unique_idx`, `_search_idx`, `pkey`) سليمة؛ الصف الوحيد
     `رشيد البناء` كما هو. لا دالة/عرض يشير إلى العمود.

2. **تدقيق كامل — نتائج مثبتة:**

   **الصلاحيات:**
   - كل الجداول العامة `rls=true`: `bookmarks`, `craftsmen`, `customer_reviews`,
     `profiles`, `reviews`, `service_requests`.
   - `anon` لا يملك أي كتابة على `public`؛ يقرأ `craftsmen` و`reviews` فقط
     (وكلتاهما RLS-مقيّدة: الحرفي المنشور، والتقييم المكشوف).
   - كل دوال `SECURITY DEFINER` تُثبّت `search_path` (`''` صحيحة لأن كل
     المراجع مؤهَّلة بـ`public.`).

   **التخزين:** مخزن `request-photos` خاص (`public=false`)، حدّ 5MB،
   `image/jpeg|png|webp`. السياسات: `manage-own`/`delete-own` للمسجّل على مجلد
   `auth.uid()`، و`select-parties` للطرفين المتعاقدين فقط. لا سياسة كتابة لغير
   المسجّل.

   **دورة حياة الطلب:** `completed` نهائي فعلاً — `evidence_guard` يُعيد الحالة
   القديمة عند `completed`/`cancelled`، و`immutable_guard` يرى القيمة
   المستعادة. ترتيب `BEFORE UPDATE` أبجدي: `evidence_guard` قبل
   `immutable_guard`، فالحرفي لا يستطيع التراجع لتفادي نافذة الكشف.

   **التقييمات:** لا تكرار على `(request_id, reviewer_id)` في `reviews` ولا
   `customer_reviews`. التقييم بلا `request_id` مسموح لكن `is_verified=false`
   ولا يدخل المتوسط. `review_is_revealed(null)=true` ⇒ تقييمات قديمة بلا طلب
   مرئية، وهي غير موثّقة أصلاً.

   **pg_cron:** `herafi-reveal-ratings` (`*/15`) و`herafi-auto-complete`
   (`0 3 * * *`) كلاهما `active=true` وينجحان.

   **عيبان اكتُشفا وأُصلحا في هذه الجولة:**

   | # | العيب | الإصلاح | الدليل |
   |---|---|---|---|
   | A | `submitReview` يضع `isVerified=true` محلياً بمجرّد وجود `requestId`، ولا شيء يخفضه عند فشل الرفع ⇒ شارة «تقييم موثّق» لتقييم رفضه السيرفر | الصف يبدأ `false`؛ الشارة تُمنح عبر `CraftsmanDao.markReviewVerified` بعد نجاح `createReview` فقط؛ مسار إعادة المحاولة نفس القاعدة؛ `is_verified` لم يعد يُرسل `true` | PR #57 — `ReviewVerifiedBadgeTest` أحمر (3/204) ثم أخضر |
   | B | `refresh_revealed_ratings` يستخلص معرّفات الإصلاح من جدول التقييمات ⇒ حساب فقد آخر تقييم لا يُزار أبداً ويبقى بمعدّل قديم | `027` يمشي على `public.craftsmen` و`profiles` بدور `customer`؛ `revoke` من `anon`/`authenticated`؛ تمريرة إصلاح في نهاية الهجرة | PR #58 — `RatingAggregateSweepTest` أحمر ثم أخضر؛ على القاعدة: `E2E Customer` من `8.0/1` إلى `0.0/0`، والتشغيل الثاني لا يحرّك شيئاً |

   **ملاحظات فُحصت ووُجدت سليمة (لا عيب):**
   - `reviewedRequestIds` في `CraftsmanDao` يقرأ `COALESCE(requestId,'')` بينما
     `CustomerReviewDao` يقرأ `requestId` مباشرة. المفاتيح متطابقة: كل كتابة
     `requestId` في `reviews` (رفع مباشر، إعادة محاولة، سحب من السيرفر) تحمل
     UUID خاماً بلا `remote_`، والمقارنة `request.remoteId ?: request.id` تطابق
     ذلك. `COALESCE` زائد لكنه غير ضار.
   - `HomeScreen:250` يستخدم `currentUser!!` داخل `if (currentUser != null)` في
     نفس نطاق التكوين — آمن.

3. **اختبارات:** CI أخضر على `main` (`5a34159`). الفشل العابر الوحيد
   (`ExampleRobolectricTest`, `GreetingScreenshotTest` عبر `MavenArtifactFetcher`)
   عاد أخضر بإعادة التشغيل.

**يتبقى من P2:** فحص جهاز (تسجيل بريد + #52/#53/#54 + غياب السعر بصرياً +
ترقية Room v14→v15).

## P3 — صفحة VIP (التبويب الرابع)

**الفكرة:** صفحة «مميّزون» تعرض إعلاناً مدفوعاً لحرفي:
- **وطني**: يظهر لكل الولايات في أعلى الصفحة.
- **ولائي**: يظهر لأبناء ولايته فقط.
- ترتيب: وطني نشط ← ولائي نشط ← الأحدث.
- حد أقصى (مثلاً 3 إعلانات وطنية و5 ولائية) لمنع الاكتظاظ.
- بطاقة الإعلان: صورة/شعار، اسم الحرفي، التخصص، الولاية، تقييم، زر اتصال/
  واتساب وزر «عرض الملف».
- بدون أسعار داخل التطبيق: زر «أعلن هنا» يفتح صفحة طلب إعلان (واتساب/تلغرام).

**قاعدة البيانات:** `sponsored_listings` (`id`, `craftsman_id`, `tier`
`national|wilaya`, `wilaya_code`, `starts_at`, `ends_at`, `is_active`,
`created_at`) + `grant select` للجميع على الصفوف النشطة فقط عبر RLS
(`now() between starts_at and ends_at`) + فهارس `(tier, wilaya_code, ends_at)`.
الكتابة للسيرفر فقط (service role/لوحة)، لا سياسة insert للمستخدم.

**معايير القبول:** تظهر الإعلانات النشطة فقط، تنتهي تلقائياً، لا يستطيع حرفي
تعديل إعلان غيره، والصفحة تعمل بلا إنترنت من كاش.

## P4 — صفحات ما قبل الدخول (Onboarding)

تظهر عند أول إقلاع، 4 صفحات قابلة للتخطي:
1. ما هو Herafi DZ (دليل حرفيين موثّقين + تقييم حقيقي).
2. كيف تطلب خدمة (وصف + صور + متابعة الحالة).
3. تقييم ثنائي الاتجاه وشفافية.
4. **أعلن معنا**: شرح الإعلان المدفوع (وطني/ولائي) + زر واتساب وزر تلغرام
   وزر «إرسال طلب إعلان» (نموذج: الاسم، الهاتف، الولاية، التخصص، نوع الإعلان،
   مدة، ملاحظات) يرسل رسالة جاهزة عبر واتساب/تلغرام.
- تُحفظ علامة «تم» محلياً (DataStore/SharedPreferences) ولا تظهر ثانية؛ زر
  «تخطي» في كل صفحة.

## P5 — خطة الشراء والدفع (موافقة مطلوبة — لا تنفيذ الآن)

انظر `docs/monetization-plan.md`. لا يُكتب كود اشتراكات قبل الموافقة على:
الأسعار، قناة الدفع (Play Billing مقابل فاتورة خارجية)، سياسة الاسترداد.

## P6 — صفحة المتجر وASO (بعد P2 بالكامل)

- اسم/وصف قصير/طويل، كلمات مفتاحية عربية/فرنسية، لقطات شاشة، فيديو، أيقونة
  ورسوم، Data safety، تصنيف المحتوى، سياسة الخصوصية، وسائل الإيضاح.
- `fastlane/metadata/android/{ar,fr,en}/...` جاهزة للرفع.
- مراجعة `play-store-listing` قبل الرفع.

## P7 — تحقق نهائي وإرجاع المستودع خاصاً

- CI أخضر، SQL أخضر، فحص جهاز موثّق بالأدلة، ثم `gh repo edit --visibility private`.

## قرارات معلقة

| # | القرار | الأثر |
|---|---|---|
| Q1 | أسعار الاشتراك/الإعلان النهائية | P5 |
| Q2 | Play Billing إلزامي أم فاتورة خارجية للشركات | P5 |
| Q3 | إبقاء حالة `quoted` أم حذفها — **حُسم جزئياً**: العمود باقٍ في مخطط السيرفر (`service_requests.quoted`) ومعلّق على P3-04 | P3 |
| Q4 | مزوّد SMTP (Resend/Brevo/SES) | تحسين لاحق، ليس حاجزاً الآن |
