package com.flowgen.ai.arena

/**
 * Satu kolom formulir agent. Setiap agent punya formulir sendiri supaya
 * pengguna tidak sekadar "chat biasa": yang diminta jelas, hasilnya terarah.
 */
data class ArenaFieldSpec(
    val key: String,
    val label: String,
    val hint: String,
    val multiline: Boolean = false,
    val required: Boolean = true,
    val presets: List<String> = emptyList()
)

/**
 * Definisi tampilan + perilaku satu agent di Arena Workspace.
 *
 * @param toolId id alat tujuan di tab Tools ("metadata", "clip", "video", …);
 *   "generate" berarti layar Generate. Null = hasil hanya bisa disalin.
 */
data class ArenaSpec(
    val code: String,
    val tagline: String,
    val intro: String,
    val primaryAction: String,
    val fields: List<ArenaFieldSpec>,
    val imageLabel: String? = null,
    val maxImages: Int = 0,
    /** >0 = agent ini membedah video: sejumlah frame diambil sebagai contact sheet. */
    val videoFrames: Int = 0,
    val videoLabel: String? = null,
    val historyContext: Boolean = false,
    val toolId: String? = null,
    val toolLabel: String? = null,
    val accent: Long = 0xFFFF3038
)

private const val ASPECT = "9:16 · 16:9 · 1:1"
private const val STYLES = "Cinematic · Anime · 3D · UGC · Dokumenter"

/** Spesifikasi agent; kode yang tidak dikenal memakai formulir ide umum. */
fun arenaSpec(code: String): ArenaSpec = when (code) {
    "prompt" -> ArenaSpec(
        code = code,
        tagline = "Ide → prompt sinematik siap tempel",
        intro = "Isi ide dan gaya. Agent menyusun prompt bahasa Inggris, varian Indonesia, dan negative prompt untuk Google Flow.",
        primaryAction = "SUSUN PROMPT",
        fields = listOf(
            ArenaFieldSpec(
                key = "ide",
                label = "Ide video",
                hint = "mis. iklan parfum mewah di kota hujan",
                multiline = true,
                presets = listOf("Iklan parfum mewah", "Vlog kucing lucu", "Tutorial masak 30 detik")
            ),
            ArenaFieldSpec("gaya", "Gaya visual", STYLES, presets = listOf("Cinematic", "Anime", "3D", "UGC", "Dokumenter")),
            ArenaFieldSpec("rasio", "Rasio", ASPECT, presets = listOf("9:16", "16:9", "1:1")),
            ArenaFieldSpec("durasi", "Durasi", "4s · 6s · 8s · 10s", required = false, presets = listOf("4s", "6s", "8s", "10s"))
        ),
        imageLabel = "Foto referensi gaya (opsional)",
        maxImages = 2,
        toolId = "generate",
        toolLabel = "BUKA GENERATE",
        accent = 0xFFFF3038
    )

    "story" -> ArenaSpec(
        code = code,
        tagline = "Character sheet + shot list dari foto",
        intro = "Unggah foto referensi karakter (1-3), isi cerita, lalu agent menyusun character sheet konsisten dan shot list siap Bulk Flow.",
        primaryAction = "SUSUN STORYBOARD",
        fields = listOf(
            ArenaFieldSpec(
                key = "cerita",
                label = "Cerita / premis",
                hint = "mis. barista muda mencari resep kopi legendaris",
                multiline = true,
                presets = listOf("Petualangan anak di hutan", "Iklan skincare futuristik", "Dongeng naga ramah")
            ),
            ArenaFieldSpec("gaya", "Gaya visual", STYLES, presets = listOf("Cinematic", "Anime", "3D")),
            ArenaFieldSpec("shot", "Jumlah shot", "6 · 8 · 12", required = false, presets = listOf("6", "8", "12"))
        ),
        imageLabel = "Foto referensi karakter (maks 3)",
        maxImages = 3,
        toolId = "generate",
        toolLabel = "BUKA GENERATE",
        accent = 0xFFFF7A1F
    )

    "motion" -> ArenaSpec(
        code = code,
        tagline = "Bedah gerakan video → prompt siap tempel",
        intro = "Pilih video referensi. Agent mengambil 6 frame berurutan, membaca arah gerak, tempo, dan gerak kamera, lalu menuliskan prompt video + saran Motion Control.",
        primaryAction = "BEDAH GERAKAN",
        fields = listOf(
            ArenaFieldSpec(
                key = "fokus",
                label = "Yang disorot",
                hint = "mis. gerakan tangan penari, kamera ikut bergerak",
                multiline = true,
                presets = listOf("Gerakan tubuh", "Gerakan kamera", "Keduanya", "Tempo & irama")
            ),
            ArenaFieldSpec("detail", "Kedalaman", "Ringkas · Per fase", required = false, presets = listOf("Ringkas", "Per fase")),
            ArenaFieldSpec("durasi", "Durasi target", "4s · 6s · 8s · 10s", required = false, presets = listOf("4s", "6s", "8s", "10s"))
        ),
        videoFrames = 6,
        videoLabel = "Video yang dibedah (1 video → 6 frame)",
        toolId = "generate",
        toolLabel = "BUKA GENERATE",
        accent = 0xFF7B61FF
    )

    "metadata" -> ArenaSpec(
        code = code,
        tagline = "Judul, deskripsi, hashtag dari History",
        intro = "Lampirkan 5 aktivitas History terakhir, lalu agent menulis judul, deskripsi, hashtag, dan SEO ID/EN yang siap tempel.",
        primaryAction = "TULIS METADATA",
        fields = listOf(
            ArenaFieldSpec(
                key = "catatan",
                label = "Catatan tambahan",
                hint = "mis. fokus ke penonton Indonesia, nada santai",
                multiline = true,
                required = false,
                presets = listOf("Nada santai", "Fokus penonton ID", "Gaya profesional")
            )
        ),
        historyContext = true,
        toolId = "metadata",
        toolLabel = "BUKA METADATA",
        accent = 0xFF2F8BFF
    )

    "clip" -> ArenaSpec(
        code = code,
        tagline = "Hook & subtitle dari transkrip",
        intro = "Tempel transkrip bertimestamp dari alat Clip. Agent memilih segmen dengan hook terkuat dan memperbaiki subtitle.",
        primaryAction = "PILIH SEGMEN",
        fields = listOf(
            ArenaFieldSpec(
                key = "transkrip",
                label = "Transkrip (dengan timestamp)",
                hint = "00:00 halo semua… 00:12 hari ini kita…",
                multiline = true
            ),
            ArenaFieldSpec("durasi", "Durasi target", "15 · 30 · 45 detik", presets = listOf("15 dtk", "30 dtk", "45 dtk")),
            ArenaFieldSpec("platform", "Platform", "TikTok · Reels · Shorts", required = false, presets = listOf("TikTok", "Reels", "Shorts"))
        ),
        toolId = "clip",
        toolLabel = "BUKA CLIP",
        accent = 0xFFB44BFF
    )

    "ideas" -> ArenaSpec(
        code = code,
        tagline = "Kalender konten 7 / 30 hari",
        intro = "Tentukan niche dan platform. Agent menyusun rencana harian: judul, hook 3 detik, format visual, caption.",
        primaryAction = "SUSUN KALENDER",
        fields = listOf(
            ArenaFieldSpec(
                key = "niche",
                label = "Niche / audiens",
                hint = "mis. kuliner pedas untuk mahasiswa",
                multiline = true,
                presets = listOf("Kuliner pedas", "Tips produktivitas", "Fitness rumahan")
            ),
            ArenaFieldSpec("platform", "Platform", "TikTok · Reels · Shorts", presets = listOf("TikTok", "Reels", "Shorts")),
            ArenaFieldSpec("hari", "Rentang", "7 · 30 hari", presets = listOf("7 hari", "30 hari"))
        ),
        accent = 0xFF23C98B
    )

    "assets" -> ArenaSpec(
        code = code,
        tagline = "Rapikan nama file & caption aset",
        intro = "Tempel daftar nama file atau lampirkan History. Agent mengusulkan nama konsisten, deskripsi satu baris, dan caption.",
        primaryAction = "RAPIKAN ASET",
        fields = listOf(
            ArenaFieldSpec(
                key = "daftar",
                label = "Daftar file / aset",
                hint = "IMG_2331.MP4, Final Revisi 2.mov, poster_final_fix.png",
                multiline = true
            )
        ),
        historyContext = true,
        accent = 0xFF6C7BFF
    )

    "support" -> ArenaSpec(
        code = code,
        tagline = "Status fitur, update, aturan Flow",
        intro = "Pilih topik atau tulis pertanyaan. Agent menjelaskan sesuai konfigurasi fitur dan aturan durasi Google Flow.",
        primaryAction = "TANYAKAN",
        fields = listOf(
            ArenaFieldSpec(
                key = "topik",
                label = "Pertanyaan",
                hint = "mis. kenapa MaxAdz OFF?",
                multiline = true,
                presets = listOf("Kenapa fitur OFF?", "Cara update APK", "Durasi Flow 9 vs 10 detik", "Cara pakai Bulk Flow")
            )
        ),
        accent = 0xFF00C2C7
    )

    "admin" -> ArenaSpec(
        code = code,
        tagline = "Ringkasan operasional staff",
        intro = "Hanya Owner/Admin. Jawaban memakai data agregat: tanpa email, nomor telepon, atau data pribadi pengguna lain.",
        primaryAction = "MINTA RINGKASAN",
        fields = listOf(
            ArenaFieldSpec(
                key = "permintaan",
                label = "Yang ingin diringkas",
                hint = "mis. aktivitas 7 hari terakhir",
                multiline = true,
                presets = listOf("Aktivitas hari ini", "Agent paling dipakai", "Pemakaian token")
            )
        ),
        accent = 0xFFE0B23C
    )

    else -> ArenaSpec(
        code = code,
        tagline = "Agent Arena",
        intro = "Tulis permintaanmu untuk agent ini.",
        primaryAction = "JALANKAN",
        fields = listOf(
            ArenaFieldSpec(
                key = "pesan",
                label = "Permintaan",
                hint = "Tulis di sini…",
                multiline = true
            )
        )
    )
}

/**
 * Susun pesan terstruktur dari isian formulir. Label ikut dikirim supaya model
 * tahu konteks tiap nilai; kolom kosong dilewati.
 */
internal fun composeAgentMessage(spec: ArenaSpec, values: Map<String, String>): String {
    val lines = ArrayList<String>()
    for (field in spec.fields) {
        val value = values[field.key]?.trim().orEmpty()
        if (value.isEmpty()) continue
        lines.add("${field.label}: $value")
    }
    if (lines.isEmpty()) return ""
    if (spec.videoFrames > 0) {
        lines.add(
            0,
            "Lampiran: contact sheet ${spec.videoFrames} frame video berurutan " +
                "(kiri→kanan lalu atas→bawah, tiap frame bernomor + timestamp)."
        )
    }
    return lines.joinToString("\n")
}

/** Apakah semua kolom wajib sudah terisi. */
internal fun arenaFormReady(spec: ArenaSpec, values: Map<String, String>): Boolean =
    spec.fields.filter { it.required }.all { !values[it.key].isNullOrBlank() }
