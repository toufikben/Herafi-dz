package com.example.data.remote

/**
 * Where a craftsman goes to buy a placement.
 *
 * Two constants because the buyer chooses the channel, and both are contact
 * targets for a conversation — never a payment link. The app is a broker: it
 * shows the placement and hands over the conversation, and the money changes
 * hands outside it (`docs/monetization-plan.md`).
 *
 * Empty by default, and the buttons are hidden when the value is blank: a
 * WhatsApp button pointing nowhere is worse than no button, because it looks
 * like the offer is broken. Fill these in when the operating accounts exist.
 */
object AdvertiseContacts {
    /** Digits only, with country code, e.g. "213555123456". */
    const val WHATSAPP_NUMBER: String = ""

    /** Telegram handle without the leading @. */
    const val TELEGRAM_USER: String = ""
}
