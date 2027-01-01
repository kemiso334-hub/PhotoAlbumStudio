package com.photoalbumstudio

/**
 * One editorial layout template: one to six image slots within a page.
 * Coordinates are normalized to [0, 1] x [0, 1] of the page content area.
 * Slots preserve aspect ratio; images are fitted (centerInside), never stretched.
 */
data class PageTemplate(
    val id: Int,
    val name: String,
    /** Non-overlapping slots: (left, top, right, bottom) in [0,1]. */
    val slots: List<Box>
) {
    /** Slots stretched to the page with built-in spacing removed. */
    val tight: List<Box> by lazy { Layout.tighten(slots) }
}

object Templates {
    const val DEFAULT_ID = 101

    private fun s(l: Float, t: Float, r: Float, b: Float) = Box(l, t, r, b)

    /** Editorial layouts. Shuffling never repeats one on adjacent pages. */
    val all: List<PageTemplate> = listOf(
        PageTemplate(1, "اثنان طويلان + صغيران يمين",
            listOf(s(0.05f, 0.05f, 0.47f, 0.50f), s(0.05f, 0.52f, 0.47f, 0.97f),
                   s(0.53f, 0.05f, 0.97f, 0.47f), s(0.53f, 0.50f, 0.97f, 0.97f))),
        PageTemplate(2, "عمودي كبير يسار + ثلاثة يمين",
            listOf(s(0.05f, 0.05f, 0.44f, 0.97f), s(0.50f, 0.05f, 0.97f, 0.44f),
                   s(0.50f, 0.50f, 0.73f, 0.97f), s(0.76f, 0.50f, 0.97f, 0.97f))),
        PageTemplate(3, "عمودان يسار + أفقيان يمين",
            listOf(s(0.05f, 0.05f, 0.40f, 0.48f), s(0.05f, 0.54f, 0.40f, 0.97f),
                   s(0.46f, 0.05f, 0.97f, 0.47f), s(0.46f, 0.50f, 0.97f, 0.97f))),
        PageTemplate(4, "واحد كبير جهة + ثلاثة بأحجام مختلفة",
            listOf(s(0.05f, 0.05f, 0.40f, 0.97f), s(0.46f, 0.05f, 0.97f, 0.34f),
                   s(0.46f, 0.40f, 0.71f, 0.97f), s(0.74f, 0.40f, 0.97f, 0.97f))),
        PageTemplate(5, "موزاييك غير متناظرة",
            listOf(s(0.05f, 0.05f, 0.55f, 0.44f), s(0.60f, 0.05f, 0.97f, 0.70f),
                   s(0.05f, 0.50f, 0.57f, 0.97f), s(0.68f, 0.74f, 0.97f, 0.97f))),
        PageTemplate(6, "شريط كبير أعلاه + ثلاثة أسفله",
            listOf(s(0.05f, 0.05f, 0.97f, 0.38f), s(0.05f, 0.46f, 0.40f, 0.97f),
                   s(0.46f, 0.46f, 0.71f, 0.97f), s(0.74f, 0.46f, 0.97f, 0.97f))),
        PageTemplate(7, "عمود طويل يمين + ثلاثة يسار",
            listOf(s(0.56f, 0.05f, 0.97f, 0.97f), s(0.05f, 0.05f, 0.28f, 0.44f),
                   s(0.31f, 0.05f, 0.53f, 0.44f), s(0.05f, 0.50f, 0.53f, 0.97f))),
        PageTemplate(8, "اثنان أفقيان أعلاه + طولان أدناه",
            listOf(s(0.05f, 0.05f, 0.47f, 0.44f), s(0.53f, 0.05f, 0.97f, 0.44f),
                   s(0.05f, 0.52f, 0.47f, 0.97f), s(0.53f, 0.52f, 0.97f, 0.97f))),
        PageTemplate(9, "كبير أسفل + ثلاثة أعلاه",
            listOf(s(0.05f, 0.58f, 0.97f, 0.97f), s(0.05f, 0.05f, 0.32f, 0.50f),
                   s(0.37f, 0.05f, 0.65f, 0.50f), s(0.70f, 0.05f, 0.97f, 0.50f))),
        PageTemplate(10, "صغير أعلى يسار + كبير يمين + صغيرين أدناه",
            listOf(s(0.05f, 0.05f, 0.28f, 0.30f), s(0.34f, 0.05f, 0.97f, 0.60f),
                   s(0.05f, 0.66f, 0.48f, 0.97f), s(0.52f, 0.66f, 0.97f, 0.97f))),
        PageTemplate(11, "تصليب غير منتظم",
            listOf(s(0.05f, 0.05f, 0.45f, 0.45f), s(0.50f, 0.05f, 0.92f, 0.50f),
                   s(0.05f, 0.50f, 0.55f, 0.95f), s(0.60f, 0.55f, 0.97f, 0.97f))),
        PageTemplate(12, "عمودان متوسطان + صورتان صغيرتان",
            listOf(s(0.05f, 0.05f, 0.30f, 0.97f), s(0.35f, 0.05f, 0.60f, 0.97f),
                   s(0.65f, 0.05f, 0.97f, 0.45f), s(0.65f, 0.50f, 0.97f, 0.97f))),
        PageTemplate(13, "واحد كبير يمين أعلى + ثلاثة منتشرين",
            listOf(s(0.42f, 0.05f, 0.97f, 0.48f), s(0.05f, 0.05f, 0.34f, 0.42f),
                   s(0.05f, 0.48f, 0.48f, 0.97f), s(0.52f, 0.54f, 0.97f, 0.97f))),
        PageTemplate(14, "ثلاثة أعلاه بمقاسات مختلفة + طويل أدناه",
            listOf(s(0.05f, 0.05f, 0.30f, 0.42f), s(0.35f, 0.05f, 0.62f, 0.42f),
                   s(0.67f, 0.05f, 0.97f, 0.42f), s(0.05f, 0.48f, 0.97f, 0.97f))),
        PageTemplate(15, "مربعات زوايا + وسط حر",
            listOf(s(0.05f, 0.05f, 0.28f, 0.28f), s(0.72f, 0.05f, 0.97f, 0.28f),
                   s(0.05f, 0.72f, 0.28f, 0.97f), s(0.72f, 0.72f, 0.97f, 0.97f))),
        PageTemplate(16, "عمودي طويل مركز + جانبان",
            listOf(s(0.30f, 0.05f, 0.70f, 0.48f), s(0.05f, 0.05f, 0.28f, 0.48f),
                   s(0.72f, 0.05f, 0.97f, 0.48f), s(0.05f, 0.52f, 0.97f, 0.97f))),
        PageTemplate(17, "ثلاثة عمودي اليسار + أفقي يمين",
            listOf(s(0.05f, 0.05f, 0.34f, 0.32f), s(0.05f, 0.36f, 0.34f, 0.64f),
                   s(0.05f, 0.68f, 0.34f, 0.97f), s(0.39f, 0.05f, 0.97f, 0.97f))),
        PageTemplate(18, "كسر متدرج",
            listOf(s(0.05f, 0.05f, 0.50f, 0.40f), s(0.55f, 0.05f, 0.97f, 0.65f),
                   s(0.05f, 0.46f, 0.42f, 0.97f), s(0.47f, 0.71f, 0.97f, 0.97f))),
        PageTemplate(19, "صغيرين فوق + طويلين تحت",
            listOf(s(0.05f, 0.05f, 0.47f, 0.30f), s(0.53f, 0.05f, 0.97f, 0.30f),
                   s(0.05f, 0.36f, 0.47f, 0.97f), s(0.53f, 0.36f, 0.97f, 0.97f))),
        PageTemplate(20, "صورة واحدة تملأ الصفحة + ثلاث شريطية",
            listOf(s(0.05f, 0.05f, 0.42f, 0.97f), s(0.48f, 0.05f, 0.97f, 0.30f),
                   s(0.48f, 0.36f, 0.97f, 0.62f), s(0.48f, 0.68f, 0.97f, 0.97f))),
        PageTemplate(21, "توازن غير متماثل",
            listOf(s(0.05f, 0.05f, 0.38f, 0.68f), s(0.43f, 0.05f, 0.97f, 0.42f),
                   s(0.05f, 0.74f, 0.97f, 0.97f), s(0.43f, 0.47f, 0.97f, 0.68f))),
        PageTemplate(22, "أربعة بمقاسات متضاربة",
            listOf(s(0.05f, 0.05f, 0.60f, 0.60f), s(0.65f, 0.05f, 0.97f, 0.40f),
                   s(0.65f, 0.45f, 0.97f, 0.80f), s(0.05f, 0.65f, 0.38f, 0.97f))),
        PageTemplate(23, "عمودان متداخلة + صورتان جانبية",
            listOf(s(0.05f, 0.05f, 0.52f, 0.50f), s(0.05f, 0.50f, 0.52f, 0.97f),
                   s(0.57f, 0.05f, 0.97f, 0.44f), s(0.57f, 0.50f, 0.97f, 0.97f))),

        // ---- 1 photo: full page ----
        PageTemplate(100, "صورة تملأ الصفحة كاملة",
            listOf(s(0.05f, 0.05f, 0.97f, 0.97f))),

        // ---- 2 photos ----
        PageTemplate(201, "عمودان غير متساويين",
            listOf(s(0.05f, 0.05f, 0.60f, 0.97f), s(0.64f, 0.05f, 0.97f, 0.97f))),
        PageTemplate(202, "صورة فوق وصورة تحت",
            listOf(s(0.05f, 0.05f, 0.97f, 0.50f), s(0.05f, 0.54f, 0.97f, 0.97f))),
        PageTemplate(203, "متعاكستان",
            listOf(s(0.05f, 0.05f, 0.70f, 0.60f), s(0.40f, 0.64f, 0.97f, 0.97f))),
        PageTemplate(204, "عمود ضيق + عمود عريض",
            listOf(s(0.05f, 0.05f, 0.40f, 0.97f), s(0.44f, 0.05f, 0.97f, 0.97f))),

        // ---- 3 photos ----
        PageTemplate(301, "كبير يسار + اثنان يمين",
            listOf(s(0.05f, 0.05f, 0.60f, 0.97f), s(0.64f, 0.05f, 0.97f, 0.50f),
                   s(0.64f, 0.54f, 0.97f, 0.97f))),
        PageTemplate(302, "كبير فوق + اثنان تحت",
            listOf(s(0.05f, 0.05f, 0.97f, 0.55f), s(0.05f, 0.59f, 0.50f, 0.97f),
                   s(0.54f, 0.59f, 0.97f, 0.97f))),
        PageTemplate(303, "ثلاثة أعمدة",
            listOf(s(0.05f, 0.05f, 0.33f, 0.97f), s(0.37f, 0.05f, 0.65f, 0.97f),
                   s(0.69f, 0.05f, 0.97f, 0.97f))),
        PageTemplate(304, "كبير أعلى يسار + اثنان",
            listOf(s(0.05f, 0.05f, 0.70f, 0.50f), s(0.05f, 0.54f, 0.40f, 0.97f),
                   s(0.44f, 0.54f, 0.97f, 0.97f))),
        PageTemplate(305, "كبير يمين + اثنان يسار",
            listOf(s(0.40f, 0.05f, 0.97f, 0.97f), s(0.05f, 0.05f, 0.36f, 0.50f),
                   s(0.05f, 0.54f, 0.36f, 0.97f))),

        // ---- 5 photos ----
        PageTemplate(501, "كبير أعلى يسار + أربعة",
            listOf(s(0.05f, 0.05f, 0.60f, 0.55f), s(0.64f, 0.05f, 0.97f, 0.30f),
                   s(0.64f, 0.34f, 0.97f, 0.55f), s(0.05f, 0.59f, 0.50f, 0.97f),
                   s(0.54f, 0.59f, 0.97f, 0.97f))),
        PageTemplate(502, "اثنان فوق + ثلاثة تحت",
            listOf(s(0.05f, 0.05f, 0.50f, 0.45f), s(0.54f, 0.05f, 0.97f, 0.45f),
                   s(0.05f, 0.49f, 0.33f, 0.97f), s(0.37f, 0.49f, 0.66f, 0.97f),
                   s(0.70f, 0.49f, 0.97f, 0.97f))),
        PageTemplate(503, "موزايك خمسة",
            listOf(s(0.05f, 0.05f, 0.45f, 0.52f), s(0.49f, 0.05f, 0.97f, 0.40f),
                   s(0.49f, 0.44f, 0.97f, 0.70f), s(0.05f, 0.56f, 0.45f, 0.97f),
                   s(0.49f, 0.74f, 0.97f, 0.97f))),
        PageTemplate(504, "خمسة بأحجام متفاوتة",
            listOf(s(0.05f, 0.05f, 0.33f, 0.55f), s(0.37f, 0.05f, 0.65f, 0.40f),
                   s(0.69f, 0.05f, 0.97f, 0.55f), s(0.05f, 0.59f, 0.60f, 0.97f),
                   s(0.64f, 0.59f, 0.97f, 0.97f))),
        PageTemplate(505, "عمود طويل + أربعة يمين",
            listOf(s(0.05f, 0.05f, 0.40f, 0.97f), s(0.44f, 0.05f, 0.70f, 0.50f),
                   s(0.74f, 0.05f, 0.97f, 0.50f), s(0.44f, 0.54f, 0.70f, 0.97f),
                   s(0.74f, 0.54f, 0.97f, 0.97f))),

        // ---- 6 photos ----
        PageTemplate(601, "ستة 3x2",
            listOf(s(0.05f, 0.05f, 0.33f, 0.50f), s(0.37f, 0.05f, 0.65f, 0.50f),
                   s(0.69f, 0.05f, 0.97f, 0.50f), s(0.05f, 0.54f, 0.33f, 0.97f),
                   s(0.37f, 0.54f, 0.65f, 0.97f), s(0.69f, 0.54f, 0.97f, 0.97f))),
        PageTemplate(602, "كبير يسار + خمسة",
            listOf(s(0.05f, 0.05f, 0.45f, 0.97f), s(0.49f, 0.05f, 0.73f, 0.34f),
                   s(0.77f, 0.05f, 0.97f, 0.34f), s(0.49f, 0.38f, 0.73f, 0.66f),
                   s(0.77f, 0.38f, 0.97f, 0.66f), s(0.49f, 0.70f, 0.97f, 0.97f))),

        // ---- 4 photos equal, fill page (DEFAULT) ----
        PageTemplate(101, "أربعة متساوية تملئ الصفحة",
            listOf(s(0f, 0f, 0.493f, 0.495f), s(0.507f, 0f, 1f, 0.495f),
                   s(0f, 0.505f, 0.493f, 1f), s(0.507f, 0.505f, 1f, 1f)))
    )

    fun byId(id: Int): PageTemplate =
        all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }
}
