package com.store.autopost.core

/** The 6 Telegram destinations. Pure Kotlin (no Android imports) so it is unit-testable on the JVM. */
enum class Category(val key: String, val ar: String) {
    WOMEN_TR("women_turkey", "نسائي صنع في تركيا"),
    WOMEN_EG("women_egypt", "نسائي صنع في مصر"),
    KIDS("kids", "أطفال"),
    MEN("men", "رجالي"),
    BAGS_SHOES("bags_shoes", "شنط وأحذية"),
    MAKEUP_GIFTS("makeup_gifts", "مكياج وهدايا");

    val isWomen: Boolean get() = this == WOMEN_TR || this == WOMEN_EG

    companion object { fun fromKey(k: String?): Category? = entries.firstOrNull { it.key == k } }
}
