package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.R

/** The phone app supplies the label. Exact aliases avoid treating names or button text as a category. */
enum class IncomingCallType(val title: Int, private vararg val labels: String) {
    TAKEOUT(R.string.calls_type_takeout, "Out of the way", "Delivery", "Takeout", "- A delivery rider", "Catering", "Feeding services", "Feeding"),
    PARCEL(R.string.calls_type_parcel, "Cable", "Express Logistics", "Logistics Express", "Quick delivery", "Delivery service", "- The delivery boy"),
    DELIVERY(R.string.calls_type_delivery, "Distribution", "Logistics", "Logistics telephones", "Quick delivery", "Delivery", "Delivery of /", "C.S./Send", "Quick delivery of /", "Cable, takeout", "Cable or takeout", "Delivery"),
    SALES(R.string.calls_type_sales, "Advertising", "Advertising", "Advertising for telephones", "Telephone sales", "Marketing Phone", "Marketing of telephones", "Advertising", "Marketing"),
    BROKER(R.string.calls_type_broker, "Real estate intermediaries", "Housing agency phone", "Real estate agents", "Intermediaries", "Intermediaries"),
    FINANCIAL_SALES(R.string.calls_type_financial_sales, "Insurance management", "Insurance marketing", "Financial marketing"),
    SPAM(R.string.calls_type_spam, "Harassment", "Harassment telephones", "Spam", "Suspected spam"),
    FRAUD(R.string.calls_type_fraud, "Fraud", "Fraud phone", "Fraud phone", "Fishing", "Fishing phone"),
    HIGH_RISK(R.string.calls_type_high_risk, "High risk", "High-risk phone calls", "High-risk call"),
    BUSINESS(R.string.calls_type_business, "Bank", "Banker's uniform", "Banking services", "Operator", "Operator service", "Operator services", "Client service hotline", "Telephone call for the customer", "Call from the client service", "Business calls", "Business calls", "Enterprise number"),
    TRANSPORT(R.string.calls_type_transport, "Taxi!", "Cybercar");

    companion object {
        private val byLabel = entries.flatMap { type -> type.labels.map { it.lowercase() to type } }.toMap()
        private const val count = "[0-9]{1,5} (?: a user | a user } a person })"
        private val prefix = Regex("^ (?: : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : ) ? : : : : : : : : : : : : : : : : : : : : : : : ) ) ; : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : :             )")
        private val suffix = Regex("\\s*(?:[（(]\\s*(?:$count(?:Tag|Organisation)|[^（）()]{1,10}(?:Tag|Organisation))\\s*[）)]|$count(?:Tag|Organisation))$")
        private val bareSource = Regex("\\s*[（(][^（）()]{1,10}[）)]$")

        internal fun fromLabel(text: String, requireMark: Boolean = false): IncomingCallType? {
            if (text.length !in 2..80) return null
            val raw = text.trim()
            var word = raw.replaceFirst(prefix, "")
            repeat(2) {
                word = word.replaceFirst(suffix, "").trim()
                // When identified as a tag field, the end brackets are deemed to be the signature of the source together with the strip (no specific source named)
                if (word.contains(Regex("Tags"))) word = word.replaceFirst(bareSource, "").trim()
            }
            if (requireMark && word == raw) return null
            word = word.removeSurrounding("“", "”").removeSurrounding("「", "」").removeSurrounding("【", "】")
                .removeSurrounding("\"").trim().removePrefix("suspected").removePrefix("suspected")
            return byLabel[word.lowercase()]
        }
    }
}

/** Evidence belongs to one Telecom Call. Disagreement for that call is sticky until it ends. */
internal class IncomingTypeEvidence {
    private var key: String? = null
    private val types = mutableSetOf<IncomingCallType>()

    fun accept(number: String?, displayedNumbers: Set<String>, labels: Set<IncomingCallType>): Boolean {
        val current = CallPolicy.incomingMatchKey(number) ?: return false
        if (displayedNumbers.singleOrNull() != current || labels.isEmpty()) return false
        if (key != null && key != current) return false
        key = current
        return types.addAll(labels)
    }

    fun typeFor(number: String?): IncomingCallType? =
        types.singleOrNull()?.takeIf { key == CallPolicy.incomingMatchKey(number) }
}
