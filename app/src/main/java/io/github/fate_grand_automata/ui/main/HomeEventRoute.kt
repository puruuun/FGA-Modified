package io.github.fate_grand_automata.ui.main

import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.ui.account.accountForEvent

internal fun homeEventRoute(server: String, eventId: Int, accounts: List<CaptureAccount>): Route.EventProgress =
    Route.EventProgress(eventId, accountForEvent(server, accounts)?.id)
