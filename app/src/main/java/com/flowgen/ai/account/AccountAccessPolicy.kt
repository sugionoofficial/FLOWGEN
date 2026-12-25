package com.flowgen.ai.account

/**
 * Kebijakan akses akun murni (tanpa Android/jaringan) agar mudah diuji unit.
 *
 * Server tetap menjadi penegak akhir; kebijakan ini hanya mengatur gerbang
 * pemblokiran di aplikasi dan aksi Admin Center yang boleh ditampilkan/
 * dijalankan dari sisi klien.
 */
object AccountAccessPolicy {

    /** Role yang dikenal aplikasi, urutan dari terendah ke tertinggi. */
    val knownRoles: List<String> = listOf("user", "admin", "owner")

    private val blockedStatuses = setOf("suspended", "banned", "deleted")
    private val staffRoles = setOf("admin", "owner")

    /** Normalisasi role: trim + huruf kecil; nilai tak dikenal menjadi "user". */
    fun normalizeRole(role: String?): String {
        val normalized = role?.trim()?.lowercase().orEmpty()
        return if (normalized in knownRoles) normalized else "user"
    }

    fun isOwnerRole(role: String?): Boolean = normalizeRole(role) == "owner"

    fun isStaffRole(role: String?): Boolean = normalizeRole(role) in staffRoles

    /**
     * True hanya untuk status server suspended/banned/deleted
     * (case-insensitive, spasi tepi diabaikan). Status active, kosong, null,
     * atau nilai lain yang tidak dikenal tidak memblokir akun.
     */
    fun isBlockedStatus(status: String?): Boolean =
        status?.trim()?.lowercase().orEmpty() in blockedStatuses

    /**
     * Bolehkah [actorId]/[actorRole] mengubah akun [targetId]/[targetRole]
     * (status, edit, hapus)?
     *
     * - Tidak boleh mengubah akun sendiri (mencegah admin/owner mengunci
     *   atau menurunkan dirinya sendiri dari Admin Center).
     * - Akun Owner hanya boleh diubah oleh Owner lain.
     * - Selain itu aktor harus staff (admin/owner).
     * - ID aktor/target kosong dianggap tidak valid (fail-closed).
     */
    fun canAdminModify(
        actorId: String?,
        actorRole: String?,
        targetId: String?,
        targetRole: String?
    ): Boolean {
        val actor = actorId?.trim().orEmpty()
        val target = targetId?.trim().orEmpty()
        if (actor.isEmpty() || target.isEmpty()) return false
        if (actor == target) return false
        if (isOwnerRole(targetRole) && !isOwnerRole(actorRole)) return false
        return isStaffRole(actorRole)
    }

    /**
     * Bolehkah aktor menetapkan [newRole] ke akun target?
     * Selain aturan [canAdminModify], hanya Owner yang boleh memberi role
     * owner, dan [newRole] harus salah satu [knownRoles].
     */
    fun canAssignRole(
        actorId: String?,
        actorRole: String?,
        targetId: String?,
        targetRole: String?,
        newRole: String?
    ): Boolean {
        val normalizedNewRole = newRole?.trim()?.lowercase().orEmpty()
        if (normalizedNewRole !in knownRoles) return false
        if (!canAdminModify(actorId, actorRole, targetId, targetRole)) return false
        if (normalizedNewRole == "owner" && !isOwnerRole(actorRole)) return false
        return true
    }

    /** Pilihan role yang boleh diberikan aktor (owner hanya untuk Owner). */
    fun assignableRoles(actorRole: String?): List<String> =
        if (isOwnerRole(actorRole)) knownRoles else listOf("user", "admin")
}
