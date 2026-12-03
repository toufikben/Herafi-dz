# 021 — حذف التقييم ليس باباً خلفياً لنافذة الـ24 ساعة

## الثغرة

`004` جمّدت التقييم بعد يوم واحد، لكن **الحذف** بقي بلا أي حدّ زمني:

```sql
-- UPDATE: محمي
using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours')

-- DELETE: مفتوح
create policy "users can delete their own review" on public.reviews
    for delete to authenticated using (reviewer_id = auth.uid());
```

الحذف ثم الإدراج هو **تعديل يتجاوز النافذة**: `020` يختم الصف الجديد بـ`now()`، فتُفتح نافذة 24 ساعة جديدة، ومشغّل التقييم يعيد الحساب مرتين (عند الحذف وعند الإدراج).

## الإثبات على القاعدة الحيّة

```
A rows changed by update after 24h = 0      <- نافذة التعديل مغلقة
B rows deleted                      = 1      <- لكن الصف يُحذف
C rows inserted after delete        = 1      <- ويُكتب من جديد
D final score on the row            = 1.0    <- 9.0 التي قرأها الحرفي اختفت
E craftsman published rating         = 1.0    <- المتوسط المنشور انزاح
```

النتيجة: تقييم "مجمّد" لم يكن مجمّداً أبداً. يمكن للحرفي أن يرى 9.0 ويستقر المتوسط عليها، ثم يُسحب الحكم ويُستبدل بـ1.0 بعد أسابيع، بلا إشعار وبلا أثر.

## الإصلاح

السحب إجراء مشروع داخل 24 ساعة («حكمت بسرعة، احذفه»)، فالإصلاح ليس منع الحذف بل **إعطاؤه نفس النافذة**:

```sql
drop policy if exists "users can delete their own review" on public.reviews;
create policy "users can delete their own review" on public.reviews
    for delete to authenticated
    using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours');
```

نفس الشيء لـ`customer_reviews`. كود السيرفر (حذف الحساب المتسلسل، الإشراف) يعمل بلا JWT ولا يتأثر — السياسة كانت تخصّ `authenticated` فقط.

## الدليل

```
PASS setup: an old review cannot be edited
PASS case 1: an old review cannot be deleted
PASS case 2: the frozen verdict survives
PASS case 3: the published rating did not move
PASS case 4: a fresh review can still be withdrawn
PASS case 5: an old customer review cannot be deleted
SUMMARY all cases passed
```

قبل الترحيل: `FAIL case 1: an old review was deleted (1 row(s)); delete + reinsert bypasses the 24h window`.

### الحالات

1. تقييم عمره 30 يوماً لا يُحذف.
2. لذلك يبقى الحكم المجمّد كما هو.
3. المتوسط المنشور لا يتحرك.
4. تقييم جديد **يُسحب** فعلاً — الإصلاح لم يمنع السحب المشروع.
5. `customer_reviews` تخضع لنفس القاعدة.

## الانحدار

```
012 .. 020    SUMMARY all cases passed   (كل ملف على حدة)
021           SUMMARY all cases passed
p2_e2e.js     SUMMARY 19/19
```
