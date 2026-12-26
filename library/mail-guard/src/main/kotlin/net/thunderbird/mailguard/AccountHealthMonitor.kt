package net.thunderbird.mailguard

enum class FailureKind { AUTH, NETWORK, PROTOCOL, RATE_LIMIT, UNKNOWN }

enum class HealthState(val severity: Int) {
    ONLINE(0),
    QUOTA_WARNING(1),
    NEVER_SYNCED(2),
    QUOTA_FULL(3),
    OFFLINE(4),
    SYNC_FAILED(5),
    AUTH_REQUIRED(6),
}

data class AccountHealth(
    val accountId: String,
    val state: HealthState,
    val lastSuccessAtMillis: Long?,
    val lastAttemptAtMillis: Long?,
    val lastError: String?,
    val lastFailureKind: FailureKind?,
    val consecutiveFailures: Int,
    val quotaUsedMb: Double?,
    val quotaTotalMb: Double?,
) {
    val quotaPercent: Int?
        get() {
            val used = quotaUsedMb
            val total = quotaTotalMb
            return if (used != null && total != null && total > 0) ((used / total) * 100).toInt().coerceIn(0, 100) else null
        }
}

/** Per-account sync/auth/quota state used by the account status panel. */
class AccountHealthMonitor {
    private data class MutableState(
        var lastSuccessAt: Long? = null,
        var lastAttemptAt: Long? = null,
        var lastError: String? = null,
        var lastFailureKind: FailureKind? = null,
        var consecutiveFailures: Int = 0,
        var quotaUsedMb: Double? = null,
        var quotaTotalMb: Double? = null,
    )

    private val accounts = LinkedHashMap<String, MutableState>()

    fun recordSyncSuccess(accountId: String, atMillis: Long = System.currentTimeMillis()) {
        state(accountId).apply {
            lastSuccessAt = atMillis
            lastAttemptAt = atMillis
            lastError = null
            lastFailureKind = null
            consecutiveFailures = 0
        }
    }

    fun recordFailure(
        accountId: String,
        kind: FailureKind,
        message: String,
        atMillis: Long = System.currentTimeMillis(),
    ) {
        state(accountId).apply {
            lastAttemptAt = atMillis
            lastError = message
            lastFailureKind = kind
            consecutiveFailures++
        }
    }

    fun updateQuota(accountId: String, usedMb: Double, totalMb: Double) {
        state(accountId).apply {
            quotaUsedMb = usedMb
            quotaTotalMb = totalMb
        }
    }

    fun status(accountId: String): AccountHealth {
        val s = state(accountId)
        val state = deriveState(s)
        return AccountHealth(
            accountId = accountId,
            state = state,
            lastSuccessAtMillis = s.lastSuccessAt,
            lastAttemptAtMillis = s.lastAttemptAt,
            lastError = s.lastError,
            lastFailureKind = s.lastFailureKind,
            consecutiveFailures = s.consecutiveFailures,
            quotaUsedMb = s.quotaUsedMb,
            quotaTotalMb = s.quotaTotalMb,
        )
    }

    /** All accounts ordered by severity (most broken first). */
    fun snapshot(): List<AccountHealth> = accounts.keys.map(::status).sortedByDescending { it.state.severity }

    fun isAuthenticatedFailure(accountId: String): Boolean = state(accountId).lastFailureKind == FailureKind.AUTH &&
        state(accountId).consecutiveFailures > 0

    private fun deriveState(s: MutableState): HealthState {
        val used = s.quotaUsedMb
        val total = s.quotaTotalMb
        val quotaRatio = if (used != null && total != null && total > 0) used / total else null
        return when {
            s.consecutiveFailures > 0 && s.lastFailureKind == FailureKind.AUTH -> HealthState.AUTH_REQUIRED
            quotaRatio != null && quotaRatio >= 0.95 -> HealthState.QUOTA_FULL
            s.consecutiveFailures > 0 && s.lastFailureKind == FailureKind.NETWORK -> HealthState.OFFLINE
            s.consecutiveFailures > 0 -> HealthState.SYNC_FAILED
            quotaRatio != null && quotaRatio >= 0.8 -> HealthState.QUOTA_WARNING
            s.lastSuccessAt == null -> HealthState.NEVER_SYNCED
            else -> HealthState.ONLINE
        }
    }

    private fun state(accountId: String): MutableState = accounts.getOrPut(accountId) { MutableState() }
}