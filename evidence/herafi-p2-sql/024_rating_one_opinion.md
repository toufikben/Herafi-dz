# 024 — عميل واحد = رأي واحد

## الثغرة

`refresh_craftsman_rating()` كان يجمع كل صف مكشوف وموثّق:

```sql
select round(avg(score_ten)::numeric, 1) from public.reviews
 where craftsman_id = cid and is_verified and review_is_revealed(request_id)
```

والتقييم مرتبط بطلب مكتمل، والعميل يستطيع فتح ما يشاء من الطلبات. الإثبات على القاعدة الحيّة:

```
RESULT one customer moved the average to 10.0 over 10 reviews
RESULT distinct reviewers on this craftsman = 1
```

عشرة أعمال صغيرة، كل واحد بـ10.0، والمتوسط المنشور **10.0** بينما شخص واحد فقط حكم عليه. والرافعة تعمل بالعكس: عميل واحد معادٍ يدفن حرفياً جيداً.

## الإصلاح

المتوسط المنشور عبارة عن **عملاء**، فيجب أن يعدّ العملاء. كل مُقيّم يسهم بقيمة واحدة — متوسط أحكامه المكشوفة على هذا الحرفي — والمتوسط المنشور هو متوسط تلك القيم:

```sql
select round(avg(per_customer)::numeric, 1) from (
    select avg(score_ten)::numeric as per_customer
      from public.reviews
     where craftsman_id = cid and is_verified
       and public.review_is_revealed(request_id)
     group by reviewer_id
) opinions
```

و`rating_count` صار `count(distinct reviewer_id)` — وهو ما ادّعاه الرقم بجانب النجوم طوال الوقت. نفس القاعدة لـ`customer_reviews` في الاتجاه الآخر.

`review_is_revealed` ما زال يحكم كل صف، فقاعدة العمى من 014 لم تتغير: الحكم لا يُحسب إلا بعد فتح الستارة.

## الدليل

```
SETUP after customer A only: average=10.0 count=1 (10.0 / 1 is correct)
PASS case 1: one customer counts once
PASS case 2: a second customer carries equal weight
PASS case 3: repeat reviews by one customer collapse to one opinion
RESULT customer B rating = 4.0 over 1 (4.0 over 1 is correct)
SUMMARY all cases passed
```

قبل الترحيل: `FAIL case 1: ten reviews by one customer counted as 10 opinions`.

### الحالات

1. عشر مراجعات من عميل واحد = رأي واحد.
2. عميل ثانٍ بدرجة 2.0 يهبط بالمتوسط إلى 6.0 (لا 9.3).
3. عميل راجع مرتين = قيمة واحدة هي متوسط حكميه: A=10، B=(2+10)/2=6 ⇒ المنشور 8.0.
4. متوسط العميل من جهة الحرفي يتبع نفس القاعدة.

## أثر على الواجهة

الرقم صار «عدد العملاء»، فالتسمية «تقييمات / avis / reviews» كانت ستكذب. أُضيف مفتاح `customer_count_word` («عميل قيّم» / «clients» / «customers») واستُخدم في `CraftsmanCard` و`CraftsmanDetailSheet`، وحُذف المفتاحان القديمان غير المستخدمين (`rating_word`, `review_count_word`). يثبّت ذلك `RatingCountWordingTest`.

## تعديل لازم في 014

`014` حالة 3 كانت تتوقع `count=2` بعد أن راجع **نفس** العميل طلباً ثانياً. بعد 024 العدد 1 والدرجة 4.0 (متوسط حكميه 2.0 و6.0) — والانتقال من 2.0 إلى 4.0 هو ما يثبت أن الصف المكشوف بالوقت حُسب. صُحّح التوقع مع تعليق يشرح لماذا.

## الانحدار

```
012 .. 024    SUMMARY all cases passed   (كل ملف على حدة)
p2_e2e.js     SUMMARY 20/20
```
