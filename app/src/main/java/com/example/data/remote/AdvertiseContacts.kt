package com.example.data.remote

/**
 * Where a craftsman goes to buy a placement.
 *
 * Two constants because the buyer chooses the channel, and both are contact
 * targets for a conversation — never a payment link. The app is a broker: it
 * shows the placement and hands over the conversation, and the money changes
 * hands outside it (`docs/monetization-plan.md`).
 *
 * A blank value hides its button: a WhatsApp button pointing nowhere is
 * worse than no button, because it looks like the offer is broken.
 */
object AdvertiseContacts {
    /** Digits only, with country code, e.g. "213555123456". */
    const val WHATSAPP_NUMBER: String = "213541558675"

    /** Operator mailbox for buyers who cannot pay through Google Play. */
    const val EMAIL: String = "www.toufik.bendjeddah@gmail.com"

    /**
     * Telegram handle without the leading @. Left blank on purpose: a phone
     * number is not a t.me target (that needs the @username), and a dead
     * Telegram button is worse than none. Fill when a username exists.
     */
    const val TELEGRAM_USER: String = ""
}
