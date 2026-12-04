package com.example.ui.components

import com.example.data.db.CraftsmanEntity

/**
 * The values in the craftsman profile editor, as a value object.
 *
 * The editor used to communicate back to the ViewModel by joining the six
 * fields into one string with `|` and splitting it again on the other side.
 * Two defects followed from that:
 *
 *  1. A description containing a pipe ("Plombier | urgence") produced seven
 *     parts, the ViewModel silently returned, and the dialog still announced
 *     "Saved successfully". The edit was lost without a word.
 *
 *  2. Every field started empty — except the wilaya, which started at 16 — so
 *     a craftsman in Ouargla (30) who edited only his description was silently
 *     moved to Algiers. That is not a formatting problem: it changes where the
 *     customer is told to find him.
 *
 * A typed value object removes the delimiter, and [initial] fills the form
 * from the craftsman that already exists, so "unchanged" means unchanged
 * rather than "blank, therefore keep the old value".
 */
data class CraftsmanProfileEdit(
    val name: String,
    val phone: String,
    val wilayaCode: Int,
    val commune: String,
    val dailyRateDzd: Int,
    val description: String
) {
    companion object {
        /** The form a craftsman should see when he opens the editor. */
        fun initial(craftsman: CraftsmanEntity?): CraftsmanProfileEdit =
            if (craftsman == null) {
                // No published row yet: the profile is being created from
                // scratch, so there is nothing to preserve.
                CraftsmanProfileEdit(
                    name = "",
                    phone = "",
                    wilayaCode = 16,
                    commune = "",
                    dailyRateDzd = 0,
                    description = ""
                )
            } else {
                CraftsmanProfileEdit(
                    name = craftsman.name,
                    phone = craftsman.phone,
                    wilayaCode = craftsman.wilayaCode,
                    commune = craftsman.commune,
                    dailyRateDzd = craftsman.dailyRateDzd,
                    description = craftsman.description
                )
            }
    }
}
