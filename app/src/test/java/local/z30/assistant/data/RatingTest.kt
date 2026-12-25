package local.z30.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RatingTest {
    @Test fun initialRatingIsUnset() {
        assertEquals(0, Rating("photo").stars)
    }

    @Test fun onlyZeroToFiveStarsAreAllowed() {
        for (value in 0..5) assertEquals(value, Rating("photo", stars = value).stars)
        for (value in listOf(-1, 6)) {
            assertThrows(IllegalArgumentException::class.java) { Rating("photo", stars = value) }
        }
    }
}
