package app.thaivocab.core.sync

import app.thaivocab.core.data.CaptureContext
import org.json.JSONArray
import java.net.URLEncoder

/** A label in a filter. [value] is what the server matches: a label key or a teacher name. */
data class LabelOption(val value: String, val name: String)

/** Built-in labels plus the user's own visible labels from the table capture_contexts. */
fun loadLabels(api: SupabaseApi, token: String): List<LabelOption> = labelOptions(
    api.select(token, "capture_contexts", "select=key,label,hidden,sort_order&hidden=eq.false&order=sort_order,label")
)

/** [rows]: rows of capture_contexts with the columns key and label. */
fun labelOptions(rows: JSONArray): List<LabelOption> =
    CaptureContext.BUILT_IN.map { LabelOption(it.teacher ?: it.key, it.label) } +
        List(rows.length()) { i ->
            val o = rows.getJSONObject(i)
            LabelOption(o.getString("key"), o.getString("label"))
        }

/**
 * PostgREST filter for rows of vocab_items with one of the [labels], ready for a query
 * string: `or=(context.eq."x",teacher.eq."x",...)`, URL-encoded. A label value is a label
 * key (column context) or a teacher name (column teacher). Returns null for no labels.
 * Same form as `chooseWord` in supabase/functions/daily-quiz/index.ts.
 */
fun labelFilter(labels: List<String>): String? {
    val values = labels.map { it.replace(Regex("[\",()]"), "") }.filter { it.isNotBlank() }
    if (values.isEmpty()) return null
    val conditions = values.flatMap { listOf("context.eq.\"$it\"", "teacher.eq.\"$it\"") }
    return "or=" + URLEncoder.encode("(${conditions.joinToString(",")})", "UTF-8").replace("+", "%20")
}
