package io.github.fate_grand_automata.scripts.event

internal object EventInfoFixtures {
    fun text(name: String) = checkNotNull(EventInfoFixtures::class.java.getResource("/eventinfo/$name")).readText()

    fun list(server: String) = checkNotNull(EventListing.parse(text("basic_event_$server.json")))

    fun detail(id: Int) = EventDetailParser.parse(text("ev_$id.json"))
}
