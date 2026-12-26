package net.thunderbird.mailguard

/** Undirected, weighted communication graph between mail addresses. */
class RelationshipGraph {
    data class Edge(val a: String, val b: String, val weight: Int)
    data class Node(val address: String, val degree: Int, val sent: Int, val received: Int)

    private val adjacency = LinkedHashMap<String, LinkedHashMap<String, Int>>()
    private val sentCount = HashMap<String, Int>()
    private val receivedCount = HashMap<String, Int>()

    fun addMessage(from: String, to: List<String>, cc: List<String> = emptyList()) {
        val sender = normalize(from)
        if (sender.isEmpty()) return
        sentCount[sender] = (sentCount[sender] ?: 0) + 1
        for (recipientRaw in to + cc) {
            val recipient = normalize(recipientRaw)
            if (recipient.isEmpty() || recipient == sender) continue
            receivedCount[recipient] = (receivedCount[recipient] ?: 0) + 1
            link(sender, recipient)
        }
    }

    private fun link(a: String, b: String) {
        val mapA = adjacency.getOrPut(a) { LinkedHashMap() }
        mapA[b] = (mapA[b] ?: 0) + 1
        val mapB = adjacency.getOrPut(b) { LinkedHashMap() }
        mapB[a] = (mapB[a] ?: 0) + 1
    }

    fun neighbors(address: String): Map<String, Int> = adjacency[normalize(address)]?.toMap() ?: emptyMap()

    fun edges(minWeight: Int = 1): List<Edge> {
        val seen = HashSet<String>()
        val result = ArrayList<Edge>()
        for ((a, neighbors) in adjacency) {
            for ((b, weight) in neighbors) {
                if (weight < minWeight) continue
                val key = if (a < b) "$a|$b" else "$b|$a"
                if (seen.add(key)) result.add(Edge(a, b, weight))
            }
        }
        return result.sortedByDescending { it.weight }
    }

    fun nodes(minDegree: Int = 1): List<Node> = adjacency.keys
        .map { address ->
            Node(
                address = address,
                degree = adjacency[address]?.size ?: 0,
                sent = sentCount[address] ?: 0,
                received = receivedCount[address] ?: 0,
            )
        }
        .filter { it.degree >= minDegree }
        .sortedByDescending { it.degree }

    /** Very small Graphviz DOT export so the UI or a desktop tool can draw the relation map. */
    fun toDot(): String = buildString {
        append("graph mail_relations {\n")
        for (node in nodes()) {
            val label = "${node.address}\\nsent ${node.sent} / recv ${node.received}"
            append("  \"${node.address}\" [label=\"$label\"];\n")
        }
        for (edge in edges()) {
            append("  \"${edge.a}\" -- \"${edge.b}\" [weight=${edge.weight}];\n")
        }
        append("}\n")
    }

    private fun normalize(raw: String): String {
        val angle = Regex("<([^>]+)>").find(raw)
        return (angle?.groupValues?.get(1) ?: raw).trim().lowercase()
    }
}