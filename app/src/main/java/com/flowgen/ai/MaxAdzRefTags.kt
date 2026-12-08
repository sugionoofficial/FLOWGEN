package com.flowgen.ai

/**
 * Penanda referensi di prompt MaxAdz.
 *
 * Setiap referensi yang terpasang punya penanda yang bisa dipakai di prompt —
 * foto → `@gambar1`, `@gambar2`, … dan video referensi → `@video1` — sama seperti
 * pola `@imageN` / `@videoN` di Google Flow, tetapi memakai istilah Indonesia.
 *
 * Penanda disinkronkan otomatis:
 *  - saat referensi dipasang → penanda ditambahkan di akhir prompt (bila prompt sudah berisi);
 *  - saat referensi dilepas → penanda dihapus dan nomor referensi lain digeser;
 *  - tepat sebelum Generate → seluruh penanda dirapikan lagi, jadi yang terkirim
 *    selalu cocok dengan referensi yang benar-benar ikut di-submit.
 */
internal object MaxAdzRefTags {
    const val IMAGE_KIND = "gambar"
    const val VIDEO_KIND = "video"

    private val TAG_RE = Regex("@(gambar|video)(\\d+)\\b", RegexOption.IGNORE_CASE)
    private val SPACES_RE = Regex("[ \\t]{2,}")

    fun imageTag(index: Int): String = "@$IMAGE_KIND${index + 1}"
    fun videoTag(index: Int = 0): String = "@$VIDEO_KIND${index + 1}"

    /** Penanda untuk [imageCount] foto + [videoCount] video, berurutan. */
    fun tags(imageCount: Int, videoCount: Int): List<String> =
        (0 until imageCount.coerceAtLeast(0)).map { imageTag(it) } +
            (0 until videoCount.coerceAtLeast(0)).map { videoTag(it) }

    /** Penanda yang sudah ada di teks (huruf kecil), sesuai urutan kemunculan. */
    fun present(text: String): List<String> = TAG_RE.findAll(text)
        .map { "@" + it.groupValues[1].lowercase() + it.groupValues[2] }
        .distinct()
        .toList()

    /** Buang semua kemunculan [tag] dari teks. */
    fun remove(text: String, tag: String): String {
        val target = tag.lowercase()
        val out = TAG_RE.replace(text) { m ->
            val found = "@" + m.groupValues[1].lowercase() + m.groupValues[2]
            if (found == target) "" else m.value
        }
        return tidy(out)
    }

    /**
     * Rapikan penanda agar cocok dengan jumlah referensi terpasang:
     *  - nomor tiap jenis diurutkan menurut kemunculan pertama → otomatis bergeser
     *    ketika sebuah referensi dihapus (mis. `@gambar1, @gambar3` → `@gambar1, @gambar2`);
     *  - nomor yang melebihi jumlah referensi dibuang;
     *  - penanda yang belum ada ditambahkan di akhir prompt.
     */
    fun normalize(text: String, imageCount: Int, videoCount: Int): String {
        val limits = mapOf(IMAGE_KIND to imageCount, VIDEO_KIND to videoCount)
        val ranks = mutableMapOf<String, MutableMap<Int, Int>>()
        TAG_RE.findAll(text).forEach { m ->
            val kind = m.groupValues[1].lowercase()
            val n = m.groupValues[2].toIntOrNull() ?: return@forEach
            val map = ranks.getOrPut(kind) { mutableMapOf() }
            map[n] = map.size + 1 // nomor baru = urutan kemunculan pertama
        }
        var out = TAG_RE.replace(text) { m ->
            val kind = m.groupValues[1].lowercase()
            val n = m.groupValues[2].toIntOrNull() ?: return@replace m.value
            val newNo = ranks[kind]?.get(n) ?: n
            if (newNo > (limits[kind] ?: 0)) "" else "@$kind$newNo"
        }
        out = tidy(out)
        val existing = present(out).toSet()
        val missing = tags(imageCount, videoCount).filter { it !in existing }
        if (missing.isEmpty()) return out
        val base = out.trimEnd()
        return if (base.isEmpty()) missing.joinToString(" ") else base + " " + missing.joinToString(" ")
    }

    private fun tidy(text: String): String = SPACES_RE.replace(text, " ").trim()
}
