package net.thunderbird.mailguard

data class Signature(
    val id: String,
    val accountId: String,
    val name: String,
    val plainText: String,
    val html: String? = null,
    val isDefault: Boolean = false,
)

/** Multi-account signature manager. Each account keeps its own list plus one default signature. */
class SignatureManager {
    private val signatures = LinkedHashMap<String, Signature>()

    fun add(signature: Signature): Signature {
        if (signature.isDefault) clearDefault(signature.accountId)
        signatures[signature.id] = signature
        return signature
    }

    fun update(signature: Signature) {
        if (signature.isDefault) clearDefault(signature.accountId)
        signatures[signature.id] = signature
    }

    fun delete(id: String) {
        signatures.remove(id)
    }

    fun get(id: String): Signature? = signatures[id]

    fun forAccount(accountId: String): List<Signature> = signatures.values.filter { it.accountId == accountId }

    fun defaultFor(accountId: String): Signature? = signatures.values.firstOrNull { it.accountId == accountId && it.isDefault }

    fun setDefault(accountId: String, signatureId: String) {
        val target = signatures[signatureId] ?: return
        if (target.accountId != accountId) return
        clearDefault(accountId)
        signatures[signatureId] = target.copy(isDefault = true)
    }

    /** Returns the signature text (with the RFC 3676 "-- " separator) or null when the account has none. */
    fun render(accountId: String, asHtml: Boolean = false, signatureId: String? = null): String? {
        val signature = signatureId?.let { signatures[it] } ?: defaultFor(accountId) ?: forAccount(accountId).firstOrNull() ?: return null
        return if (asHtml) {
            val html = signature.html ?: signature.plainText.replace("\n", "<br>")
            "<div class=\"tfa-signature\">-- <br>$html</div>"
        } else {
            "-- \n" + signature.plainText
        }
    }

    private fun clearDefault(accountId: String) {
        for ((id, sig) in signatures.entries.toList()) {
            if (sig.accountId == accountId && sig.isDefault) signatures[id] = sig.copy(isDefault = false)
        }
    }
}