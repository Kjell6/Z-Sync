package de.kjell.zencompanion

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import de.kjell.zencompanion.ui.screens.addressShouldApplyToField
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The composer's state-based field is the source of truth while typing. */
class AddressFieldSyncTests {
    @Test
    fun theFieldsOwnEchoIsNotWrittenBack() {
        val synced = TextFieldValue("https://exa", TextRange(11))
        assertFalse(
            addressShouldApplyToField(
                screen = TextFieldValue("https://exa", TextRange(11)),
                fieldText = "https://exa",
                fieldSelection = TextRange(11),
                synced = synced,
            ),
        )
    }

    @Test
    fun anEchoIsSkippedEvenWhenTheFieldHasTypedFurther() {
        // Fast typing: the screen still carries an older echo of what the
        // field sent, while the field already has the next characters.
        val synced = TextFieldValue("https://exa", TextRange(11))
        assertFalse(
            addressShouldApplyToField(
                screen = TextFieldValue("https://exa", TextRange(11)),
                fieldText = "https://exam",
                fieldSelection = TextRange(12),
                synced = synced,
            ),
        )
    }

    @Test
    fun aProgrammaticChangeIsApplied() {
        // Completing a suggestion changes the screen value to something the
        // field never sent.
        val synced = TextFieldValue("goog", TextRange(4))
        assertTrue(
            addressShouldApplyToField(
                screen = TextFieldValue("google.com", TextRange(10)),
                fieldText = "goog",
                fieldSelection = TextRange(4),
                synced = synced,
            ),
        )
    }

    @Test
    fun clearingIsApplied() {
        val synced = TextFieldValue("typed", TextRange(5))
        assertTrue(
            addressShouldApplyToField(
                screen = TextFieldValue("", TextRange.Zero),
                fieldText = "typed",
                fieldSelection = TextRange(5),
                synced = synced,
            ),
        )
    }

    @Test
    fun aProgrammaticValuesSelectionIsAppliedToTheSameText() {
        val synced = TextFieldValue("google.com", TextRange(10))
        assertTrue(
            addressShouldApplyToField(
                screen = TextFieldValue("google.com", TextRange(0, 10)),
                fieldText = "google.com",
                fieldSelection = TextRange(10),
                synced = synced,
            ),
        )
    }

    @Test
    fun anEchoDuringCompositionIsSkipped() {
        val synced = TextFieldValue(
            text = "hel",
            selection = TextRange(3),
            composition = TextRange(0, 3),
        )
        assertFalse(
            addressShouldApplyToField(
                screen = synced,
                fieldText = "hel",
                fieldSelection = TextRange(3),
                synced = synced,
            ),
        )
    }

    @Test
    fun aProgrammaticChangeDuringCompositionIsApplied() {
        val synced = TextFieldValue(
            text = "hel",
            selection = TextRange(3),
            composition = TextRange(0, 3),
        )
        assertTrue(
            addressShouldApplyToField(
                screen = TextFieldValue("hello world", TextRange(11)),
                fieldText = "hel",
                fieldSelection = TextRange(3),
                synced = synced,
            ),
        )
    }

    @Test
    fun anOlderPublishedValueArrivingLateDoesNotRevertTyping() {
        assertFalse(
            addressShouldApplyToField(
                screen = TextFieldValue("https://exa", TextRange(11)),
                fieldText = "https://exam",
                fieldSelection = TextRange(12),
                synced = TextFieldValue("https://exam", TextRange(12)),
                recentlyPublished = listOf(
                    TextFieldValue("https://exa", TextRange(11)),
                    TextFieldValue("https://exam", TextRange(12)),
                ),
            ),
        )
    }
}
