package app.thaivocab.recorder.sign

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SignPhrasesTest {
    @Test fun parsesPhrases() {
        val json = JSONObject(
            """{"phrases":[{"thai":"เปิด","english":"open","box":{"x":0.1,"y":0.2,"w":0.3,"h":0.1}}]}"""
        )
        assertEquals(listOf(SignPhrase("เปิด", "open", SignBox(0.1f, 0.2f, 0.3f, 0.1f))), parsePhrases(json))
    }

    @Test fun missingListGivesEmptyList() {
        assertEquals(emptyList<SignPhrase>(), parsePhrases(JSONObject("{}")))
    }

    @Test fun cropAddsMarginOfQuarterBoxHeight() {
        // Box 200 x 40 px at (100, 100) in a 1000 x 1000 image; margin 10 px on each side.
        val r = cropRect(SignBox(0.1f, 0.1f, 0.2f, 0.04f), 1000, 1000)
        assertEquals(PixelRect(90, 90, 310, 150), r)
    }

    @Test fun cropStaysInsideImage() {
        val r = cropRect(SignBox(0.95f, 0.95f, 0.05f, 0.05f), 1000, 500)
        assertEquals(1000, r.right)
        assertEquals(500, r.bottom)
    }

    @Test fun emptyBoxGivesAtLeastOnePixel() {
        val r = cropRect(SignBox(1f, 1f, 0f, 0f), 100, 100)
        assertEquals(true, r.right > r.left && r.bottom > r.top)
    }

    @Test fun tapChoosesSmallestBox() {
        val big = SignPhrase("ร้านกาแฟ", "", SignBox(0f, 0f, 1f, 1f))
        val small = SignPhrase("สด", "", SignBox(0.4f, 0.4f, 0.2f, 0.2f))
        assertEquals(1, app.thaivocab.recorder.ui.boxAt(listOf(big, small), 0.5f, 0.5f))
        assertEquals(0, app.thaivocab.recorder.ui.boxAt(listOf(big, small), 0.1f, 0.1f))
    }
}
