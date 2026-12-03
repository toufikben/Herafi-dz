# 023 — الإكمال التلقائي لا يمكن تعطيله بكتابة عادية

## الثغرة

`015` قاس الإكمال التلقائي من `service_requests.updated_at`:

```sql
update public.service_requests
   set status = 'completed'
 where status = 'in_progress'
   and updated_at < now() - interval '7 days'
```

و`set_updated_at()` يعيد كتابة `updated_at` عند **أي** تعديل. الإثبات على القاعدة الحيّة:

```
SETUP craftsman write touched 1 row(s)
RESULT A row is now 0.00 days old by updated_at (was 10)
RESULT B requests completed by the fallback = 0
RESULT C status after the fallback = in_progress
```

الحرفي يعيد حفظ الطلب بنفس الحالة فتختفي عشرة أيام الانتظار. بتكرارها كل بضعة أيام، الطلب **لا يكتمل أبداً**، ولا يصبح قابلاً للتقييم، والعميل محتجز: `008` يسمح للعميل وحده بتأكيد الإكمال، ويسمح للمالك بإبقاء الصف `in_progress` إلى ما لا نهاية.

## الإصلاح

الساعة يجب أن تكون لحظة لا يحرّكها الأطراف، فعُمود جديد يُختم **مرة واحدة** من السيرفر ويُستعاد من `OLD` عند أي كتابة عميل — نفس نموذج ملكية `completed_at` في 019.

```sql
alter table public.service_requests
    add column if not exists in_progress_at timestamptz;
```

- عميل: `in_progress_at` يُهمَل دائماً؛ يُختم عند الانتقال إلى `in_progress`، ويُمسح عند مغادرة الحالة.
- كود السيرفر (المهمة الليلية، إصلاح البيانات): قد يؤرّخ الصف.
- الصفوف القديمة: `in_progress_at = updated_at` — أفضل تقدير متاح، وهو ما كان الكود القديم يقيسه أصلاً.

```sql
where status = 'in_progress'
  and coalesce(in_progress_at, updated_at) < now() - interval '7 days'
```

## الدليل

```
PASS setup: starting the job stamps in_progress_at
PASS case 1: a craftsman write cannot move the start clock
PASS case 2: the fallback still closes a job the craftsman kept alive
PASS case 3: the fallback dates the completion it writes
PASS case 4: a fresh job is left alone
SUMMARY all cases passed
```

قبل الترحيل: `FAIL column "in_progress_at" does not exist` (والثغرة مؤكدة بقياس مستقل).

## ملاحظة على 015

`015` حالة 2 كانت تُؤخّر `updated_at` فقط. بعد 023 الساعة المقيسة هي `in_progress_at`، فالـfixture يؤخّر الاثنين معاً — قصد الاختبار (طلب عالق ثمانية أيام) لم يتغير.

## الانحدار

```
012 .. 023    SUMMARY all cases passed   (كل ملف على حدة)
p2_e2e.js     SUMMARY 20/20
```
