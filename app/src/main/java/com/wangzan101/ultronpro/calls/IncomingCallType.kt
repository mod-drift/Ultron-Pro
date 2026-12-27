package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.R

/** The phone app supplies the label. Exact aliases avoid treating names or button text as a category. */
enum class IncomingCallType(val title: Int, private vararg val labels: String) {
    TAKEOUT(R.string.calls_type_takeout, "Takeaway", "Takeaway delivery", "Takeaway food delivery", "Delivery rider", "Food and beverage delivery", "food delivery service", "food delivery"),
    PARCEL(R.string.calls_type_parcel, "Express", "Express logistics", "Logistics Express", "express delivery", "Express service", "courier"),
    DELIVERY(R.string.calls_type_delivery, "Delivery", "Logistics", "Logistics phone number", "Express food delivery", "Express takeaway", "Express delivery/takeaway", "Express delivery/takeaway", "Express delivery/food delivery", "Express delivery, takeaway", "Express delivery or takeaway", "Delivery"),
    SALES(R.string.calls_type_sales, "Advertisement", "advertising promotion", "Advertising sales calls", "Telemarketing", "marketing calls", "cold calling", "advertising marketing", "promotion"),
    BROKER(R.string.calls_type_broker, "real estate agency", "Real estate agency phone number", "real estate agency", "intermediary", "Intermediary phone number"),
    FINANCIAL_SALES(R.string.calls_type_financial_sales, "Insurance and financial management", "insurance sales", "financial promotion"),
    SPAM(R.string.calls_type_spam, "Harassment", "harassing phone calls", "Spam", "Suspected spam"),
    FRAUD(R.string.calls_type_fraud, "Scam", "Scam call", "Fraudulent calls", "fishing", "Phishing call"),
    HIGH_RISK(R.string.calls_type_high_risk, "high risk", "high risk calls", "High risk calls"),
    BUSINESS(R.string.calls_type_business, "bank", "Bank customer service", "banking services", "Operator", "Operator customer service", "Carrier services", "Customer service hotline", "Customer service phone number", "Customer service call", "Business calls", "Business call", "Enterprise number"),
    TRANSPORT(R.string.calls_type_transport, "Taxi", "Online car hailing");

    companion object {
        private val byLabel = entries.flatMap { type -> type.labels.map { it.lowercase() to type } }.toMap()
        private const val count = "[0-9]{1,5}(?:\u4f4d\u7528\u6237|\u4e2a\u7528\u6237|\u4eba|\u6b21)"
        private val prefix = Regex("^(?:(?:\u8be5\u53f7\u7801|\u6b64\u53f7\u7801)?(?:\u5df2\u88ab|\u88ab|\u5df2\u6709|\u5df2)?$count(?:\u6807\u8bb0|\u6807\u6ce8)(?:\u4e3a|\u6210)?|(?:\u53f7\u7801\u6807\u8bb0|\u6765\u7535\u6807\u8bb0)[\uff1a:])\\s*[\uff1a:]?\\s*")
        private val suffix = Regex("\\s*(?:[\uff08(]\\s*(?:$count(?:\u6807\u8bb0|\u6807\u6ce8)|[^\uff08\uff09()]{1,10}(?:\u6807\u8bb0|\u6807\u6ce8))\\s*[\uff09)]|$count(?:\u6807\u8bb0|\u6807\u6ce8))$")
        private val bareSource = Regex("\\s*[\uff08(][^\uff08\uff09()]{1,10}[\uff09)]$")

        internal fun fromLabel(text: String, requireMark: Boolean = false): IncomingCallType? {
            if (text.length !in 2..80) return null
            val raw = text.trim()
            var word = raw.replaceFirst(prefix, "")
            repeat(2) {
                word = word.replaceFirst(suffix, "").trim()
                // When it is confirmed that the context is marked, the parentheses at the end are regarded as the source signature and removed (the specific source is not named)
                if (word.contains(Regex("\u6807\u8bb0|\u6807\u6ce8"))) word = word.replaceFirst(bareSource, "").trim()
            }
            if (requireMark && word == raw) return null
            word = word.removeSurrounding("\u201c", "\u201d").removeSurrounding("\u300c", "\u300d").removeSurrounding("\u3010", "\u3011")
                .removeSurrounding("\"").trim().removePrefix("suspected").removePrefix("suspected of")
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
