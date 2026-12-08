package com.genecast.sms2wecom

/**
 * 关键词解析与匹配，短信广播通道与通知监听通道共用同一套规则：
 * 1) 逗号、中文逗号、分号、中文分号、换行分隔
 * 2) 忽略大小写
 * 3) 包含匹配（非全文/精确匹配）
 * 4) 发件人、通知标题、正文任一字段包含关键词即命中
 * 5) 多段短信先合并正文再匹配
 * 6) 关键词为空 → 不限关键词，全部转发
 */
object KeywordMatcher {

    fun parse(raw: String): List<String> =
        raw.split(',', '，', ';', '；', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /**
     * 在多个字段中查找命中的关键词。
     * 返回 null 有两种含义，调用方需先用 keywords.isEmpty() 区分：
     * 未设置关键词（全部转发） / 未命中。
     */
    fun hit(keywords: List<String>, vararg fields: CharSequence?): String? {
        if (keywords.isEmpty()) return null
        val haystack = fields.filterNotNull().joinToString("\n")
        if (haystack.isBlank()) return null
        return keywords.firstOrNull { haystack.contains(it, ignoreCase = true) }
    }
}
