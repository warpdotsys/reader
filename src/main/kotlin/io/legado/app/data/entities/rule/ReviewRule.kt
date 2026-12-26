package io.legado.app.data.entities.rule

/**
 * 段评规则。当前 Reader 先完整保留字段，避免导入/保存书源时丢失
 * legado-E 数据；段评 UI 与请求执行可在后续按需接入。
 */
data class ReviewRule(
    var reviewUrl: String? = null,
    var avatarRule: String? = null,
    var contentRule: String? = null,
    var postTimeRule: String? = null,
    var reviewQuoteUrl: String? = null,
    var voteUpUrl: String? = null,
    var voteDownUrl: String? = null,
    var postReviewUrl: String? = null,
    var postQuoteUrl: String? = null,
    var deleteUrl: String? = null
)
