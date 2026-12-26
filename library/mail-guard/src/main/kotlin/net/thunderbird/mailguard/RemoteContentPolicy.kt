package net.thunderbird.mailguard

/** Global / per-sender remote content decisions for the "load images" button. */
class RemoteContentPolicy(
    private val now: () -> Long = { System.currentTimeMillis() },
    private val onceTokenLifetimeMillis: Long = 60_000,
) {
    private val trustedSenders = LinkedHashSet<String>()
    private val onceTokens = HashMap<String, Long>()

    enum class Decision { LOAD, BLOCK, LOAD_ONCE }

    fun decide(senderAddress: String, allowOnceToken: String? = null): Decision {
        val sender = normalize(senderAddress)
        if (sender in trustedSenders) return Decision.LOAD
        if (allowOnceToken != null) {
            val expires = onceTokens[allowOnceToken]
            val issuedFor = onceTokens.keys.firstOrNull { it == allowOnceToken }
            if (expires != null && expires >= now() && issuedFor != null) {
                // Token was issued for this sender? We prefix the token with the sender hash to keep one map.
                if (allowOnceToken == tokenFor(sender, expireAt = expires)) {
                    onceTokens.remove(allowOnceToken)
                    return Decision.LOAD_ONCE
                }
            }
        }
        return Decision.BLOCK
    }

    fun trustSender(senderAddress: String) {
        trustedSenders.add(normalize(senderAddress))
    }

    fun revokeSender(senderAddress: String) {
        trustedSenders.remove(normalize(senderAddress))
    }

    fun isTrusted(senderAddress: String): Boolean = normalize(senderAddress) in trustedSenders

    /** Issues a single-use token that lets one message load remote content. */
    fun issueOnceToken(senderAddress: String): String {
        val sender = normalize(senderAddress)
        val expiresAt = now() + onceTokenLifetimeMillis
        val token = tokenFor(sender, expiresAt)
        onceTokens[token] = expiresAt
        pruneExpired()
        return token
    }

    private fun tokenFor(sender: String, expireAt: Long): String =
        "rc1-" + Integer.toHexString(sender.hashCode()) + "-" + java.lang.Long.toHexString(expireAt)

    private fun pruneExpired() {
        val current = now()
        onceTokens.entries.removeAll { it.value < current }
    }

    private fun normalize(address: String): String = address.trim().lowercase().substringAfterLast('<').trimEnd('>')

    fun trustedSenderList(): List<String> = trustedSenders.toList()
}