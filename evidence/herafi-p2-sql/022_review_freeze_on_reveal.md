# 022 — الحكم يُجمَّد لحظة أن يقرأه الطرف الآخر

## الثغرة

`004` جمّدت التقييم بعد 24 ساعة، و`021` أعطت الحذف نفس النافذة. **كلاهما يقيس الزمن فقط**، والزمن هو المقياس الخاطئ: نافذة العمى تُغلق لحظة أن ينشر الطرف الآخر، والكتابتان قد تفصل بينهما ثوانٍ.

الإثبات على القاعدة الحيّة:

```
RESULT 1 verdict visible to the craftsman before he reviews = 0
RESULT 2 verdict visible after he posts                     = 1   <- انكشف
RESULT 3 he read it                                         = 2.0
RESULT 4 his own review withdrawn                           = 1
RESULT 5 verdict visible to him afterwards                   = 0
```

الحرفي: ينشر تقييماً ← يقرأ حكم العميل (2.0) ← يسحب تقييمه ← الباب يُغلق من جديد. **قرأ الحكم ولم يترك حكماً**. التقييم الأعمى وُجد كي لا يتفاعل أي طرف مع حكم الآخر؛ نافذة تُفتح وتُقرأ وتُغلق تُبطل ذلك بالضبط.

ونفس الـ24 ساعة تسمح بإعادة كتابة الدرجة **بعد** قراءة درجة الطرف الآخر — نسخة أسوأ من نفس الثقب.

## الإصلاح

القاعدة تصبح: **التقييم قابل للتعديل فقط ما دام أعمى عن الطرف الآخر.** الدالة `review_is_revealed(request_id)` هي التعريف الوحيد القائم لـ«الستارة مفتوحة» (نشر الطرف الآخر، أو مرور 7 أيام على الإكمال)، فتعيد السياسات استخدامها بدل اختراع ساعة ثانية.

```sql
create policy "reviewers can update reviews" on public.reviews
    for update to authenticated
    using (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    )
    with check ( ... نفس الشروط ... );
```

نفس الشيء لـ`DELETE`، ولـ`customer_reviews` (تعديل وحذف).

التصحيح المشروع محفوظ: التقييم الأعمى يبقى قابلاً للتعديل والسحب داخل 24 ساعة — وهذا معنى «حكمت بسرعة». كود السيرفر (الحذف المتسلسل للحساب، الإشراف) يعمل بلا JWT ولا يتأثر.

## الدليل

```
PASS setup: the verdict is blind before the counterpart reviews
PASS setup: the two verdicts are revealed together
PASS case 1: a revealed review cannot be rewritten
PASS case 2: a revealed review cannot be withdrawn
PASS case 3: the verdict the craftsman read is still there
PASS case 4: the customer is frozen too
PASS case 5: a still-blind review can be corrected and withdrawn
SUMMARY all cases passed
```

قبل الترحيل: `FAIL case 1: the score was rewritten after reading the counterpart (1 row(s))`.

### الحالات

1. تقييم مكشوف لا يُعاد كتابته.
2. تقييم مكشوف لا يُسحب (وإلا بقي التلصص ممكناً).
3. حكم الطرف الآخر يبقى كما قرأه.
4. العميل مجمّد كذلك — القاعدة متماثلة.
5. التقييم الأعمى يبقى قابلاً للتصحيح والسحب داخل 24 ساعة.

## الانحدار

```
012 .. 022    SUMMARY all cases passed   (كل ملف على حدة)
p2_e2e.js     SUMMARY 20/20
```

### تعديلان لازمان في اختبارات قديمة

- `021` حالة 4 كانت تنشئ طلباً مكتملاً منذ **10 أيام** وتتوقع سحب تقييمه. بعد 022 هذا الطلب مكشوف ببديل السبعة أيام، فالتقييم مجمّد بحق. صُحّحت الفرضية: طلب مكتمل **قبل ساعة** = ما زال أعمى.
- `p2_e2e.js` كان يعدّل التقييم في `E2E-15` **بعد** أن نشر الحرفي تقييمه (`E2E-10`)، أي بعد الكشف. نُقل فحص التعديل إلى `E2E-09b` (قبل النشر، أعمى ⇒ 200) وأصبح `E2E-15` يثبت العكس: مكشوف ⇒ 0 صفوف.
