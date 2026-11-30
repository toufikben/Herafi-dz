package com.example.data.model

data class AlgeriaWilaya(
    val code: Int,
    val nameAr: String,
    val nameFr: String,
    val nameEn: String = nameFr
)

object AlgeriaWilayas {
    val list = listOf(
        AlgeriaWilaya(1, "أدرار", "Adrar"),
        AlgeriaWilaya(2, "الشلف", "Chlef"),
        AlgeriaWilaya(3, "الأغواط", "Laghouat"),
        AlgeriaWilaya(4, "أم البواقي", "Oum El Bouaghi"),
        AlgeriaWilaya(5, "باتنة", "Batna"),
        AlgeriaWilaya(6, "بجاية", "Béjaïa"),
        AlgeriaWilaya(7, "بسكرة", "Biskra"),
        AlgeriaWilaya(8, "بشار", "Béchar"),
        AlgeriaWilaya(9, "البليدة", "Blida"),
        AlgeriaWilaya(10, "البويرة", "Bouira"),
        AlgeriaWilaya(11, "تمنراست", "Tamanrasset"),
        AlgeriaWilaya(12, "تبسة", "Tébessa"),
        AlgeriaWilaya(13, "تلمسان", "Tlemcen"),
        AlgeriaWilaya(14, "تيارت", "Tiaret"),
        AlgeriaWilaya(15, "تيزي وزو", "Tizi Ouzou"),
        AlgeriaWilaya(16, "الجزائر العاصمة", "Alger"),
        AlgeriaWilaya(17, "الجلفة", "Djelfa"),
        AlgeriaWilaya(18, "جيجل", "Jijel"),
        AlgeriaWilaya(19, "سطيف", "Sétif"),
        AlgeriaWilaya(20, "سعيدة", "Saïda"),
        AlgeriaWilaya(21, "سكيكدة", "Skikda"),
        AlgeriaWilaya(22, "سيدي بلعباس", "Sidi Bel Abbès"),
        AlgeriaWilaya(23, "عنابة", "Annaba"),
        AlgeriaWilaya(24, "قالمة", "Guelma"),
        AlgeriaWilaya(25, "قسنطينة", "Constantine"),
        AlgeriaWilaya(26, "المدية", "Médéa"),
        AlgeriaWilaya(27, "مستغانم", "Mostaganem"),
        AlgeriaWilaya(28, "المسيلة", "M'Sila"),
        AlgeriaWilaya(29, "معسكر", "Mascara"),
        AlgeriaWilaya(30, "ورقلة", "Ouargla"),
        AlgeriaWilaya(31, "وهران", "Oran"),
        AlgeriaWilaya(32, "البيض", "El Bayadh"),
        AlgeriaWilaya(33, "إليزي", "Illizi"),
        AlgeriaWilaya(34, "برج بوعريريج", "Bordj Bou Arréridj"),
        AlgeriaWilaya(35, "بومرداس", "Boumerdès"),
        AlgeriaWilaya(36, "الطارف", "El Tarf"),
        AlgeriaWilaya(37, "تندوف", "Tindouf"),
        AlgeriaWilaya(38, "تسمسيلت", "Tissemsilt"),
        AlgeriaWilaya(39, "الوادي", "El Oued"),
        AlgeriaWilaya(40, "خنشلة", "Khenchela"),
        AlgeriaWilaya(41, "سوق أهراس", "Souk Ahras"),
        AlgeriaWilaya(42, "تيبازة", "Tipaza"),
        AlgeriaWilaya(43, "ميلة", "Mila"),
        AlgeriaWilaya(44, "عين الدفلى", "Aïn Defla"),
        AlgeriaWilaya(45, "النعامة", "Naâma"),
        AlgeriaWilaya(46, "عين تموشنت", "Aïn Témouchent"),
        AlgeriaWilaya(47, "غرداية", "Ghardaïa"),
        AlgeriaWilaya(48, "غليزان", "Relizane"),
        AlgeriaWilaya(49, "تيميمون", "Timimoun"),
        AlgeriaWilaya(50, "برج باجي مختار", "Bordj Badji Mokhtar"),
        AlgeriaWilaya(51, "أولاد جلال", "Ouled Djellal"),
        AlgeriaWilaya(52, "بني عباس", "Béni Abbès"),
        AlgeriaWilaya(53, "عين صالح", "In Salah"),
        AlgeriaWilaya(54, "عين قزام", "In Guezzam"),
        AlgeriaWilaya(55, "تقرت", "Touggourt"),
        AlgeriaWilaya(56, "جانت", "Djanet"),
        AlgeriaWilaya(57, "المغير", "El M'Ghair"),
        AlgeriaWilaya(58, "المنيعة", "El Meniaa"),
        // Wilayas 59-69 created by law 26-06 of 2026-04-04 (JO n°25) and named by
        // presidential decree 26-206 (JO n°40, 2026-06-03). Transition period runs
        // until 2026-12-31, so codes 1..58 must keep working alongside these.
        AlgeriaWilaya(59, "أفلو", "Aflou"),
        AlgeriaWilaya(60, "بريكة", "Barika"),
        AlgeriaWilaya(61, "القنطرة", "El Kantara"),
        AlgeriaWilaya(62, "بئر العاتر", "Bir El Ater"),
        AlgeriaWilaya(63, "العريشة", "El Aricha"),
        AlgeriaWilaya(64, "قصر الشلالة", "Ksar Chellala"),
        AlgeriaWilaya(65, "عين وسارة", "Aïn Ouessara"),
        AlgeriaWilaya(66, "مسعد", "Messaad"),
        AlgeriaWilaya(67, "قصر البخاري", "Ksar El Boukhari"),
        AlgeriaWilaya(68, "بوسعادة", "Bou Saâda"),
        AlgeriaWilaya(69, "الأبيض سيدي الشيخ", "El Abiodh Sidi Cheikh")
    )

    /** Lowest valid wilaya code. */
    const val MIN_CODE = 1

    /** Highest valid wilaya code (law 26-06 raised the count from 58 to 69). */
    const val MAX_CODE = 69

    /** Clamps any incoming code into the valid range, defaulting to Algiers. */
    fun normalizeCode(code: Int): Int = code.coerceIn(MIN_CODE, MAX_CODE)

    fun isValidCode(code: Int): Boolean = code in MIN_CODE..MAX_CODE

    fun getByCode(code: Int): AlgeriaWilaya {
        return list.find { it.code == code } ?: list[15] // Default Algiers
    }

    /** Arabic/French/English display name for a code, falling back to Algiers. */
    fun nameForCode(code: Int, lang: AppLanguage): String =
        getNameForLanguage(getByCode(code), lang)

    fun getNameForLanguage(wilaya: AlgeriaWilaya, lang: AppLanguage): String {
        return when (lang) {
            AppLanguage.AR -> "${wilaya.code} - ${wilaya.nameAr}"
            AppLanguage.FR -> "${wilaya.code} - ${wilaya.nameFr}"
            AppLanguage.EN -> "${wilaya.code} - ${wilaya.nameEn}"
        }
    }
}
