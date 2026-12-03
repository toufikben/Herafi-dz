# 020 — ساعة المراجعة مملوكة للسيرفر عند الإدراج أيضاً

## الثغرة

`017` جمّد `created_at` عند التحديث (`UPDATE`) فقط، وتركه **بالكامل بيد العميل عند الإدراج** (`INSERT`).
كان أي مستخدم يستطيع:

```sql
insert into public.reviews (..., created_at = now() + interval '10 years')
```

فتقبل القاعدة القيمة، وعندها:

```sql
now() - created_at < interval '24 hours'   -- true لعشر سنوات قادمة
```

نتيجتان:

1. **نافذة التعديل 24 ساعة لا تُغلق أبداً** — يمكن إعادة كتابة التقييم بعد أن قرأه الطرف الآخر بأسابيع.
2. **التقييم يبقى في قمة القائمة** — كل القوائم مرتبة بـ`created_at desc`، فيظل تقييم واحد فوق بروفايل الحرفي دائماً.

نفس الثقب كان في `customer_reviews` لأنهما يتشاركان نفس الحرس.

## الإصلاح

`020_p2_review_clock_insert.sql` — بدل `reviews_server_guard` كاملاً (لا trigger ثانٍ، حتى لا تتباعد القاعدتان):

| الحالة | السلوك |
| --- | --- |
| `INSERT` مع JWT | `new.created_at := now()` — ساعة السيرفر |
| `UPDATE` مع JWT | `new.created_at := old.created_at` — كما في 017 |
| لا JWT (cron/backfill/service role) | يبقى القيمة الصريحة كما هي |

بقية قواعد 017 (تجميد `is_verified` و`reviewer_id` و`request_id` و`craftsman_id` و`customer_id`، وتعبئة `reviewer_name` من `profiles`) محفوظة كما هي.

## الدليل

```
NOTICE PASS case 1: a review is stamped with the server clock
NOTICE PASS case 2: the edit window starts now, not later
NOTICE PASS case 3: created_at cannot move forward on update
NOTICE PASS case 4: customer_reviews get the server clock too
NOTICE PASS case 5: trusted code keeps an explicit timestamp
SUMMARY all cases passed
residual test users: 0
residual test craftsmen: 0
```

قبل الترحيل كان الاختبار أحمر:

```
FAIL case 1: a review was dated into the future (2036-12-03 13:57:52)
```

### الحالات

1. إدراج بـ`created_at = now() + 10 years` ⇒ يُختم بساعة السيرفر.
2. النافذة تبدأ من الآن، لا من المستقبل.
3. تحديث `created_at` للأمام ⇒ يُعاد إلى القيمة الأصلية.
4. `customer_reviews` تخضع لنفس القاعدة.
5. كود السيرفر (بلا JWT) يحتفظ بالتاريخ الصريح الذي يرسله — حتى تبقى مهام الـbackfill وتاريخ التقييمات القديمة ممكنة.

## الانحدار

كل الاختبارات السابقة أعيد تشغيلها بعد الترحيل:

```
012_signup_guard_test.sql            SUMMARY all cases passed
013_review_party_test.sql            SUMMARY all cases passed
014_blind_rating_test.sql            SUMMARY all cases passed
015_completion_schedule_test.sql     SUMMARY all cases passed
016_photo_privacy_test.sql           SUMMARY all cases passed
017_column_ownership_test.sql        SUMMARY all cases passed
018_closed_job_immutable_test.sql    SUMMARY all cases passed
020_review_clock_insert_test.sql     SUMMARY all cases passed
p2_e2e.js                            SUMMARY 19/19
```
