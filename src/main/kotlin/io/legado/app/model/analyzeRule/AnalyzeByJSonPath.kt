package io.legado.app.model.analyzeRule

import com.jayway.jsonpath.JsonPath
import com.jayway.jsonpath.ReadContext

/**
 * JSONPath 求值：把入参统一解析成 ReadContext，再按 && / || / %% 组合多条规则。
 */
class AnalyzeByJSonPath(json: Any) {

    private var ctx: ReadContext = Companion.parse(json)

    private fun expandTemplates(rule: String, depth: Int = 0): String {
        if (depth >= 8 || "{$." !in rule) return rule
        val ruleAnalyzes = RuleAnalyzer(rule, true)
        val expanded = ruleAnalyzes.innerRule("{$.") { getString(it) }
        return if (expanded.isEmpty() || expanded == rule) rule else expandTemplates(expanded, depth + 1)
    }

    fun getString(rule: String): String? {
        if (rule.isEmpty()) return null
        val expandedRule = expandTemplates(rule)
        val ruleAnalyzes = RuleAnalyzer(expandedRule, true)
        val rules = ruleAnalyzes.splitRule("&&", "||").map { it.trim() }
        if (rules.size == 1) {
            return try {
                val ob = ctx.read<Any>(expandedRule)
                if (ob is List<*>) ob.joinToString("\n") else ob.toString()
            } catch (e: Exception) {
                null
            }
        }
        val textList = arrayListOf<String>()
        for (rl in rules) {
            val temp = getString(rl)
            if (!temp.isNullOrEmpty()) {
                textList.add(temp)
                if (ruleAnalyzes.elementsType == "||") break
            }
        }
        return textList.joinToString("\n")
    }

    @JvmName("getStringList\$reader_pro")
    fun getStringList(rule: String): List<String> {
        val result = ArrayList<String>()
        if (rule.isEmpty()) return result
        val expandedRule = expandTemplates(rule)
        val ruleAnalyzes = RuleAnalyzer(expandedRule, true)
        val rules = ruleAnalyzes.splitRule("&&", "||", "%%").map { it.trim() }
        if (rules.size == 1) {
            try {
                val obj = ctx.read<Any>(expandedRule)
                if (obj is List<*>) {
                    for (o in obj) result.add(o.toString())
                } else {
                    result.add(obj.toString())
                }
            } catch (e: Exception) {
            }
            return result
        }
        val results = ArrayList<List<String>>()
        for (rl in rules) {
            val temp = getStringList(rl)
            if (temp.isNotEmpty()) {
                results.add(temp)
                if (temp.isNotEmpty() && ruleAnalyzes.elementsType == "||") break
            }
        }
        if (results.isNotEmpty()) {
            if ("%%" == ruleAnalyzes.elementsType) {
                for (i in results[0].indices) {
                    for (temp in results) {
                        if (i < temp.size) result.add(temp[i])
                    }
                }
            } else {
                for (temp in results) result.addAll(temp)
            }
        }
        return result
    }

    @JvmName("getObject\$reader_pro")
    fun getObject(rule: String): Any {
        return ctx.read(expandTemplates(rule))
    }

    @JvmName("getList\$reader_pro")
    fun getList(rule: String): ArrayList<Any>? {
        val result = ArrayList<Any>()
        if (rule.isEmpty()) return result
        val expandedRule = expandTemplates(rule)
        val ruleAnalyzes = RuleAnalyzer(expandedRule, true)
        val rules = ruleAnalyzes.splitRule("&&", "||", "%%").map { it.trim() }
        if (rules.size == 1) {
            try {
                return ctx.read<ArrayList<Any>>(expandedRule)
            } catch (e: Exception) {
            }
            return result
        }
        val results = ArrayList<ArrayList<Any>>()
        for (rl in rules) {
            val temp = getList(rl)
            if (temp != null && temp.isNotEmpty()) {
                results.add(temp)
                if (temp.isNotEmpty() && ruleAnalyzes.elementsType == "||") break
            }
        }
        if (results.isNotEmpty()) {
            if ("%%" == ruleAnalyzes.elementsType) {
                for (i in results[0].indices) {
                    for (temp in results) {
                        if (i < temp.size) temp[i]?.let { result.add(it) }
                    }
                }
            } else {
                for (temp in results) result.addAll(temp)
            }
        }
        return result
    }
    companion object {
        fun parse(json: Any): ReadContext {
            return when (json) {
                is ReadContext -> json
                is String -> JsonPath.parse(json)
                else -> JsonPath.parse(json)
            }
        }
    }
}
