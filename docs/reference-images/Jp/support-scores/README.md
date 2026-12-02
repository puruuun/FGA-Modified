# JP support score regression crops

These anonymous 55×30 crops come from the numeric score region of actual BlueStacks
JP support screens, normalized from 1920×1080 to FGA's 1280×720 matching space.
No account, friend name or servant portrait is included.

`manifest.json` labels each crop independently of OCR. `grand16` is true only for
a complete compound `Class/+16` field. `compactClass62` is true only for a complete
`+62/Grand` field. Ordinary `+62`, `+51`, `+9`, Grand `+0`, obscured/empty regions
and clipped digits are negative examples for these **compound template fallbacks**.
They are not a test of the unchanged ordinary-score OCR/legacy matcher.

`ordinaryClass62` additionally labels the ordinary +62 examples. The policy checks
combine the unchanged ordinary +62 matcher and the compound fields: Class only
accepts both forms, while any enabled Grand condition rejects ordinary displays.

The crops are device QA's labelled support score fixtures (`cases/support.json`): the engine reads
them through the product binding and the case checks each field against its label. They include Grand
`+0`, ordinary displays and incomplete images. This is JP screenshot coverage, not an assertion
that every server, future UI font or device aspect ratio has been validated.

The first reproduced failure was `+56/+16`: the original whole-pair OCR returned
`56/416` (confidence 33), `56/+16` (60), `+6` (50), `56/+16` (55) with the bundled
English trained data and Tesseract 5.5.1. Every result was below the existing 75/85
acceptance thresholds. Those thresholds are unchanged by the template recovery.
