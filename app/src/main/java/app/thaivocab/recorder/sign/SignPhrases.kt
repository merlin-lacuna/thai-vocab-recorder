package app.thaivocab.recorder.sign

import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

/** A rectangle as fractions (0–1) of the image width and height. */
data class SignBox(val x: Float, val y: Float, val w: Float, val h: Float)

/** One phrase on a sign, as the "read-sign" server function returns it. */
data class SignPhrase(val thai: String, val english: String, val box: SignBox)

data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The phrases in the answer of "read-sign". */
fun parsePhrases(json: JSONObject): List<SignPhrase> {
    val list = json.optJSONArray("phrases") ?: return emptyList()
    return (0 until list.length()).map { i ->
        val p = list.getJSONObject(i)
        val b = p.getJSONObject("box")
        SignPhrase(
            thai = p.getString("thai"),
            english = p.optString("english"),
            box = SignBox(
                b.getDouble("x").toFloat(), b.getDouble("y").toFloat(),
                b.getDouble("w").toFloat(), b.getDouble("h").toFloat(),
            ),
        )
    }
}

/**
 * The pixel area of [box] in an image of [width] x [height] pixels. A margin of a quarter
 * of the box height is added on each side, so the cut-out shows the whole letters. The
 * result is inside the image and at least 1 pixel wide and high.
 */
fun cropRect(box: SignBox, width: Int, height: Int): PixelRect {
    val m = box.h * 0.25f
    val left = floor((box.x - m * height / width) * width).toInt().coerceIn(0, width - 1)
    val top = floor((box.y - m) * height).toInt().coerceIn(0, height - 1)
    val right = ceil((box.x + box.w + m * height / width) * width).toInt().coerceIn(left + 1, width)
    val bottom = ceil((box.y + box.h + m) * height).toInt().coerceIn(top + 1, height)
    return PixelRect(left, top, right, bottom)
}
