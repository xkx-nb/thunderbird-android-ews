package net.thunderbird.mailguard

import java.io.File

data class SenderRecord(
    val address: String,
    var received: Int = 0,
    var replied: Int = 0,
    var spamReports: Int = 0,
    var dkimPass: Int = 0,
    var dkimFail: Int = 0,
    var firstSeenEpochMillis: Long = 0,
    var lastSeenEpochMillis: Long = 0,
    var isContact: Boolean = false,
)

enum class ReputationTier { TRUSTED, KNOWN, NEUTRAL, SUSPICIOUS, UNKNOWN }

data class ReputationScore(
    val address: String,
    /** 0..100, higher = more trustworthy. */
    val score: Int,
    val tier: ReputationTier,
    val reasons: List<String>,
)

/**
 * Local sender reputation store. Everything stays on-device.
 * Score contributions (starting point for unknown senders = 40):
 *   contact +15, replied ratio up to +20, received count up to +10 (-5 if spam reports),
 *   DKIM pass ratio up to +20, failures -15 each capped, spam report -35.
 */
class ReputationStore(private val persistFile: File? = null) {
    private val records = LinkedHashMap<String, SenderRecord>()

    init {
        persistFile?.takeIf { it.isFile }?.let(::load)
    }

    fun recordReceived(address: String, dkimPassed: Boolean? = null, atEpochMillis: Long = System.currentTimeMillis()) {
        val record = record(address)
        record.received++
        if (record.firstSeenEpochMillis == 0L) record.firstSeenEpochMillis = atEpochMillis
        record.lastSeenEpochMillis = atEpochMillis
        when (dkimPassed) {
            true -> record.dkimPass++
            false -> record.dkimFail++
            null -> Unit
        }
        save()
    }

    fun recordReplied(address: String) {
        record(address).replied++
        save()
    }

    fun recordSpam(address: String) {
        record(address).spamReports++
        save()
    }

    fun markContact(address: String) {
        record(address).isContact = true
        save()
    }

    fun get(address: String): SenderRecord? = records[normalize(address)]

    fun all(): List<SenderRecord> = records.values.toList()

    fun score(address: String): ReputationScore {
        val record = records[normalize(address)]
            ?: return ReputationScore(normalize(address), 40, ReputationTier.UNKNOWN, listOf("no local history"))
        var score = 40
        val reasons = ArrayList<String>()
        if (record.isContact) {
            score += 15
            reasons.add("in contacts (+15)")
        }
        if (record.received > 0) {
            val receivedBonus = minOf(10, record.received)
            score += receivedBonus
            reasons.add("history of ${record.received} messages (+$receivedBonus)")
        }
        if (record.replied > 0) {
            val ratio = record.replied.toDouble() / maxOf(1, record.received)
            val replyBonus = (ratio.coerceAtMost(1.0) * 20).toInt()
            score += replyBonus
            reasons.add("replied to them ${record.replied} times (+$replyBonus)")
        }
        val dkimTotal = record.dkimPass + record.dkimFail
        if (dkimTotal > 0) {
            val passRatio = record.dkimPass.toDouble() / dkimTotal
            val dkimBonus = (passRatio * 20).toInt()
            score += dkimBonus
            reasons.add("DKIM passed ${record.dkimPass}/$dkimTotal (+$dkimBonus)")
            if (record.dkimFail > 0) {
                val penalty = minOf(30, record.dkimFail * 15)
                score -= penalty
                reasons.add("DKIM failed ${record.dkimFail} times (-$penalty)")
            }
        }
        if (record.spamReports > 0) {
            val penalty = minOf(60, record.spamReports * 35)
            score -= penalty
            reasons.add("marked as spam ${record.spamReports} times (-$penalty)")
        }
        score = score.coerceIn(0, 100)
        val tier = when {
            record.spamReports > 0 && score < 40 -> ReputationTier.SUSPICIOUS
            score >= 75 -> ReputationTier.TRUSTED
            score >= 55 -> ReputationTier.KNOWN
            score >= 35 -> ReputationTier.NEUTRAL
            else -> ReputationTier.SUSPICIOUS
        }
        return ReputationScore(record.address, score, tier, reasons)
    }

    private fun record(address: String): SenderRecord =
        records.getOrPut(normalize(address)) { SenderRecord(normalize(address)) }

    private fun normalize(address: String): String {
        val angle = Regex("<([^>]+)>").find(address)
        return (angle?.groupValues?.get(1) ?: address).trim().lowercase()
    }

    private fun save() {
        val file = persistFile ?: return
        val text = buildString {
            for (r in records.values) {
                append(listOf(
                    r.address, r.received, r.replied, r.spamReports, r.dkimPass, r.dkimFail,
                    r.firstSeenEpochMillis, r.lastSeenEpochMillis, if (r.isContact) 1 else 0,
                ).joinToString("\t")).append('\n')
            }
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(file)
    }

    private fun load(file: File) {
        file.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size < 9) return@forEachLine
            val record = SenderRecord(
                address = parts[0],
                received = parts[1].toIntOrNull() ?: 0,
                replied = parts[2].toIntOrNull() ?: 0,
                spamReports = parts[3].toIntOrNull() ?: 0,
                dkimPass = parts[4].toIntOrNull() ?: 0,
                dkimFail = parts[5].toIntOrNull() ?: 0,
                firstSeenEpochMillis = parts[6].toLongOrNull() ?: 0,
                lastSeenEpochMillis = parts[7].toLongOrNull() ?: 0,
                isContact = parts[8] == "1",
            )
            records[record.address] = record
        }
    }
}