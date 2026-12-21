# Native data, JNI layouts, decoder and test contracts

## Test data

- **In the repository:** small fixtures with no account data. Synthetic frames, crops that device QA already commits under `docs/reference-images/`, and captured traffic only after it is sanitized.
- **Local only (`build/`):** labelled real-play samples and raw captured traffic. They contain account data and are never committed.
- **Sanitized traffic** means: user and session identifiers, auth keys, signatures, friend codes and names replaced with fixed dummy values, and the result reviewed by the planner before the first commit of that kind.
- CI therefore checks logic and memory limits on fixtures. Accuracy on real-play samples is measured locally by the planner and recorded under `docs/qa/`.

## Facts kept from source comments (#887)

The comments that held these facts were removed from the Rust sources (owner decision, 2026-12-05, #887). A `// docs/agents/rust-native.md` marker in a file points here or to the reader section above that already holds the fact.

### Test binaries and model tests

- **Test binaries.** Every test file under `native/fga-ffi/tests/` and `native/fga-sensing/tests/` is its own test binary (its own process), which the process-wide recogniser slots need; so are the engine lock, a lock's poison (poisoning is process-wide) and the process's thread count. A test file of `fga-ffi` that loads the real model or fills the engine slot has one test only: the loaded engine or recogniser is process-wide state, and a second test in the binary would race with it. `ort_threads.rs` has one test only for another reason: the thread count is process-wide and the harness runs every test on a thread of its own, so a second test would change the count while the first measures. The counting helpers of `ort_threads.rs` are tested in `ort_thread_helpers.rs`, a binary of its own, because `ort_threads.rs` must run alone in its process while it counts.
- **Environment of the model tests.** Without the real model or samples a model test prints that and returns, because neither may be committed ("Test data" above). `FGA_OCR_MODEL` alone is enough for the tests whose crops are committed under `docs/reference-images/` (NP level, skill level, NP turns, bond, weekly, gift count); `FGA_OCR_SAMPLES` is also needed for the tests on the local samples. In `fga-sensing`'s `model.rs` exactly one of the two variables set is a broken local setup and fails, so it cannot pass silently. `korean_model.rs` needs `FGA_OCR_MODEL` (PP-OCRv6 small) and `FGA_OCR_MODEL_KR` (korean_PP-OCRv5_rec_mobile) and says so and returns without them; it reads the 16 local KR name and spot ribbon crops of `FGA_OCR_SAMPLES_KR` (`name-01.png` to `spot-08.png` and `index.tsv`, cut from the owner's captures, never committed), besides the name band of the committed `Kr/weekly-route/30.png`; without `FGA_OCR_SAMPLES_KR` or `FGA_OCR_SAMPLES` it leaves those crops out and says so. Its other reads are checked to give the same reply, bit for bit apart from the time field, before the Korean recogniser is loaded, while it is loaded and after it was unloaded (the committed crops of the NP level, skill level, NP change turns, bond and weekly model tests, the JP weekly name and spot bands, and with `FGA_OCR_SAMPLES` the 370 score samples); the gift box count crops of the device cases are a separate check there: the count stays on the engine's own recogniser.
- **Fixed samples.** The 25 samples of `model.rs`, `ocr_model.rs` and `tests/common` are every 15th file of the local set (spread over the whole set; 25 of the 370 samples). The sample PNGs store gray as equal R, G and B plus alpha, so the first channel is the gray value, and the device test decodes them the same way; the `fga-sensing` sample reader decodes them with OpenCV's `cvtColor` weights, as `cv2.imread(..., IMREAD_GRAYSCALE)` did in the Python check, which maps equal channels to themselves. The `Sample` field for the Kotlin reader holds what the Kotlin reader returned in the stage 0 replay of that crop.
- **Frames and crops.** The product model tests cut each crop where the app cuts it at 720p (`BondLocations`, `nameRegion` after the "Lv." find, `servantNpChangeTurnsRegion`, `SkillLevelLocations`, `QuestPanelAnchor.ap`) from committed frames (1280x720 for skill level and weekly, 720 tall for bond; the NP turns frames are the committed Servant details frames, KR and JP). Only PNG frames are used, since the tests decode PNG only: the WebP wide bond frame and the WebP weekly frames are left out. A frame is gray as the app's OpenCV conversion makes it (BT.601 weights in 14-bit fixed point); a gray PNG is used as it is. The NP level suffix crops were found as the exact sub-images of the research's crops of the same eight lines.
- **KR weekly geometry (`korean_model.rs`, #795).** The weekly name band lies 41 px left of and 69 px above the panel AP, and the spot ribbon band at (200, 468), at 720p. The KR frame `Kr/weekly-route/30.png` has its AP at (819, 204). The name crop is the app's `QuestPanelMatch.inkBounds`: the band cut to its bright glyphs plus 2 px (3 px past the last glyph). `KOREAN_TEXTS` holds what the Korean recogniser read on each local KR crop when it was added; the app's catalogue rule takes the catalogue spelling from them: the ribbon's outline marks `<` and `>` are trimmed, and the read `웍스 아일랜드` is one edit from the catalogue spelling `윅스아일랜드` with every other KR name three or more edits away.
- **Widths in the model tests (#549).** The Python results used RapidOCR's 320, and the confidences depend on the padded width, so the probe and `fga-sensing` comparisons with Python load at 320. A narrower input changes the confidences, so a narrower run compares texts only; on the 25 samples the PC evaluation found the texts unchanged at 160. 256 is the narrower width the earlier reader used. `ocrLoad` loads at the tract defaults, as the product engine does, so the `rust-reader` device case reads at the product's width; its read of a crop must equal the one at 320 to the last bit and differ from the one at 256 (whether the reader accepts the crop plays no part, so only texts are printed). The engine's reply must equal the probe's at 320 in every field and differ from the probe's at 256 in its confidence. ONNX Runtime plans no width, so it pads to 320 as well.
- **Blank-looking samples.** On `0002.png`, `0005.png`, `0052.png` and `0068.png` the Python check read `_`, `X`, `X` and `A`; `model.rs` compares free reads with those and checks that the allowed set keeps only score characters.
- **Support-score cases (`model.rs`, #555).** The seven fixed crops (a plain +62, a compound +62/+16 (two crops, `0183.png` and `0000.png`), a class value that is not 62, a crop with no score, a `+62/+16` with the lower part of the digits cut off (valid text, labelled not to be accepted), and a compound whose leading plus is faint) are one per case, and the reasons are the reader's own, so a rule that stops firing fails there with the file name. No stored sample is refused for its format at the default (the refused ones are blank, clipped or low-confidence), so `Reason::Format` is guarded by the unit tests of `format.rs` and of the reader, not by a real crop.
- **Cut sweep (`support_score_eval`, `model.rs`, `wrong_values.rs`).** The automation acts only on class 62 and a compound's Grand 16, so a 62 or a 16 that is not the true value (F62, F16) is a wrong pick and must not occur; any other wrong number acts as a miss (OTHER), and `measured_other` is what the reader returned on that backend when it was measured, a bound that shows a regression, not a target. The test runs the sweep on a fixed handful of samples, every shift (right and left by 1 to 20 columns, down and up by 1 to 10 rows) of ten crops whose value is known, plus four more compounds (`0014.png`, `0021.png`, `0034.png`, `0084.png`, class 0, 6, 1 and 2 with Grand 16) read only at the left shifts of 17 to 20 columns, which leave only a `+16` (it reads as an ordinary score of 16, a number that is not 62 and so a miss for the automation, but one the sweep should keep seeing); the full sweep is the evaluation tool's (`support_score_eval`). `cut_sweep_has_no_wrong_pick` is given 48 as `measured_other`: in one run at the default, tract and ort alike, over the whole sweep, 48 results were OTHER (another wrong number), split by direction right 44, left 4, down 0, up 0 (`--nocapture` prints the split); the wrong numbers are Grand 1 (41), Grand 10 (3) and class 16 (4, the far-left `+16` crops the sweep injects, which read as an ordinary 16 and so are a miss), none a 62 or a Grand 16. Every sample of this test has its exact truth, so a value is wrong exactly when it differs from it, and F62, F16 and OTHER partition the wrong values. The last three labelled samples are compounds whose Grand score is not 16: a cut that leaves `+10/+1` must not be taken for a 16. The shifted crops are SYNTHETIC: what moves out is lost, as in a real cut, and what moves in is the median gray of its row (for columns) or of its column (for rows), which looks like panel background. A value is judged against: the label where it gives the number, the special value (62, 16) where only the flag is true, else what the reader returned on the unshifted crop (no wrong value was ever seen there), else nothing is known; `py_text` is deliberately not used. A field that has no Grand score at all (an ordinary `+NN`) has every Grand value wrong. A 62 or 16 that is not wrong is either `correct` (the truth is known and equal) or `no_truth` (nothing is known: no label, no flag, and the unshifted read was unknown), so none is counted nowhere. Zero wrong picks also holds for a reader that never answers, so some 62 or 16 must have been accepted on a cut crop (the smallest shifts leave the field whole).
- **Digit classes in the model test.** The among-digits denominator of the PP-OCRv6 small list is the ten ASCII digits, ten superscripts, ten subscripts, nine circled and ten fullwidth digits, 49 classes (see [The among-digits rule](native-readers.md#the-among-digits-rule-owner-direction-2026-12-01)).
- **ONNX Runtime threads (#535, `ort_threads.rs`).** ONNX Runtime's threading documentation says the intra-op pool of N threads counts the calling thread, so a session built with N creates N - 1 threads of its own, kept until the session is dropped. The test counts `/proc/self/task` around a load and a read; the counting runs on Linux (CI) and Android only, and elsewhere the same loads and reads run with a fixed counter. `pthread_join` can return before the kernel removes the thread's entry, so a count right after a drop is read again, at most a bounded number of times with a pause between, until it is back at the baseline or below. The documentation says nothing of creating pool threads later, and a thread is listed as soon as the call that creates it returns, so the counts after the load and the read are taken without waiting. The default thread count is one per physical core as ONNX Runtime detects it, which neither `std` nor a container's CPU quota tells reliably, so it is only observed. The first load also builds the process's ONNX Runtime environment; with one thread it starts no pool thread, so the count after it is the baseline of every measurement.
- **Stand-in ONNX models (`tests/common`, `ort_threads.rs`).** Small valid models (opset 13, an `ir_version`) built in the test, so a recogniser slot can be filled without the real model, which CI does not have: input a float tensor `[1, 3, 48, W]` with `W` symbolic, one node (`Identity` for the slot tests), and the recogniser's character list in the metadata. A read on the Identity graph is an engine error, so a test can tell a filled slot from an empty one. The messages are written by hand in protobuf wire format, just enough for ONNX: `ModelProto.ir_version` (8), a `TypeProto.tensor_type` whose `elem_type` is FLOAT (1) and whose shape is a `TensorShapeProto` of `dim` entries, each a `dim_value` (a number) or the `dim_param` `width` (the symbolic width).

### JNI reply layouts

Each reply is one Java `int[]`, with a magic of its own so that no other parser takes it for its reply; the codes are the lines of `native/fga-ffi/src/score_engine/wire-codes.txt`, which the Rust and the Kotlin tests both read. A value and its reason travel separately, so an unknown can never read as a value. The text field is length-prefixed (n code points) and bounded by `MAX_TEXT_CHARS`, a longer text being a misread whose tail the log does not need; in the score reply the bound also keeps the Java array small whatever the model emits. Error messages name a path or a size, and longer ones are cut at `MAX_ERROR_CHARS`. A value always comes with `NO_REASON`, and `ScoreWire.kt` refuses every other combination. The golden vectors of each layout are decoded in the Kotlin wire tests as well (`ScoreWireTest.kt`, `NpLevelWireTest.kt`, `SkillLevelWireTest.kt`, `NpTurnsWireTest.kt`, `BondWireTest.kt`, `WeeklyWireTest.kt`, `GiftCountWireTest.kt`).

**Score reply (`readScore`, magic `FSC2`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | class score 0..=62, or `NO_VALUE` |
| 3 | Grand score 0..=16, or `NO_VALUE` |
| 4 | display form (`display_code`) |
| 5 | class reason (`reason_code`), `NO_REASON` with a value |
| 6 | Grand reason, as index 5 |
| 7 | text confidence as `f32` bits, NaN when there is none |
| 8 | weakest character confidence as `f32` bits, NaN when there is none |
| 9 | microseconds inside Rust, saturated at `i32::MAX` |
| 10 | flags: `FLAG_SIGN_CORRECTED`, 0 otherwise |
| 11 | n, the number of code points that follow |
| 12.. | the recognised text, or the error message, as Unicode code points |

**NP level reply (`readNpLevel`, magic `FNL1`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | level 1..=5, or `NO_VALUE` |
| 3 | reason (`reason_code`), `NO_REASON` with a level |
| 4 | text confidence as `f32` bits, NaN when there is none |
| 5 | digit confidence as `f32` bits, NaN when there is none |
| 6 | microseconds inside Rust, saturated at `i32::MAX` |
| 7 | flags: `FLAG_AMONG_DIGITS` or 0; the Kotlin parser refuses any other bit |
| 8 | the digit's confidence among the digit classes as `f32` bits, NaN when there is none |
| 9 | n, the number of code points that follow |
| 10.. | the recognised text, or the error message, as Unicode code points |

**Skill level reply (`readSkillLevel`, magic `FSL1`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | level in the crop's range (0..=10), or `NO_VALUE` |
| 3 | reason (`reason_code`), `NO_REASON` with a level |
| 4 | text confidence as `f32` bits, NaN when there is none |
| 5 | the weakest level digit's confidence as `f32` bits, NaN when there is none |
| 6 | microseconds inside Rust, saturated at `i32::MAX` |
| 7 | flags: `FLAG_AMONG_DIGITS` or 0; the Kotlin parser refuses any other bit |
| 8 | the weakest level digit's confidence among the digit classes as `f32` bits, NaN when there is none |
| 9 | n, the number of code points that follow |
| 10.. | the recognised text, or the error message, as Unicode code points |

**NP change turns reply (`readNpTurns`, magic `FNT1`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | turns (1..=9), or `NO_VALUE` |
| 3 | reason (`reason_code`), `NO_REASON` with turns |
| 4 | text confidence as `f32` bits, NaN when there is none |
| 5 | the digit's confidence as `f32` bits, NaN when there is none |
| 6 | microseconds inside Rust, saturated at `i32::MAX` |
| 7 | flags; none is defined yet, so always 0 and the Kotlin parser refuses any other |
| 8 | n, the number of code points that follow |
| 9.. | the recognised text, or the error message, as Unicode code points |

**Bond reply (`readBond`, magic `FBD1`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | a gain's base or a level, or `NO_VALUE` |
| 3 | a gain's bonus, or `NO_VALUE` for a level and for unknown |
| 4 | reason (`reason_code`), `NO_REASON` with a value |
| 5 | text confidence as `f32` bits, NaN when there is none |
| 6 | the weakest digit's confidence as `f32` bits, NaN when there is none |
| 7 | microseconds inside Rust, saturated at `i32::MAX` |
| 8 | flags: `FLAG_AMONG_DIGITS` or 0; the Kotlin parser refuses any other bit |
| 9 | the weakest digit's confidence among the digit classes as `f32` bits, NaN when there is none |
| 10 | n, the number of code points that follow |
| 11.. | the recognised text, or the error message, as Unicode code points |

**Weekly route reply (`readWeekly`, magic `FWK1`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | an AP (1..=99), or `NO_VALUE` for a text and for unknown |
| 3 | reason (`reason_code`); `NO_REASON` with an AP and with a text |
| 4 | text confidence as `f32` bits, NaN when there is none |
| 5 | the weakest character's confidence as `f32` bits, NaN when there is none |
| 6 | microseconds inside Rust, saturated at `i32::MAX` |
| 7 | flags; none is defined yet, so always 0 and the Kotlin parser refuses any other |
| 8 | n, the number of code points that follow (the length prefix of the text field) |
| 9.. | the recognised text, or the error message, as Unicode code points |
| 9 + n | m, the number of character confidences that follow: n or 0 |
| 10 + n.. | each character's own confidence as `f32` bits, in text order |
| 10 + n + m | k, the number of characters whose candidates follow: n or 0 |
| 11 + n + m.. | per character, `CANDIDATES` pairs: a candidate's code point (`CANDIDATE_BLANK` for the CTC blank, `CANDIDATE_OTHER` for a class that is not one character) and its probability as `f32` bits, most probable first |

**Gift box count reply (`readGiftCount`, magic `FGC1`)**

| Index | Meaning |
|---|---|
| 0 | `MAGIC` |
| 1 | `STATUS_READ` or `STATUS_ERROR` |
| 2 | count 1..=999, or `NO_VALUE` |
| 3 | reason (`reason_code`), `NO_REASON` with a count |
| 4 | text confidence as `f32` bits, NaN when there is none |
| 5 | the weakest digit's confidence as `f32` bits, NaN when there is none |
| 6 | microseconds inside Rust, saturated at `i32::MAX` |
| 7 | flags: `FLAG_AMONG_DIGITS` or 0; the Kotlin parser refuses any other bit |
| 8 | the digit's confidence among the digit classes as `f32` bits, NaN when there is none |
| 9 | n, the number of code points that follow |
| 10.. | the recognised text, or the error message, as Unicode code points |

A request that names a crop kind (skill level, bond, weekly) does so by a code (`crop_code`, the `*_crop` lines of `wire-codes.txt`). In the skill level reply a current level of 0 is the value 0 with `NO_REASON`. In the weekly reply a name or spot answer is its text: the value word is `NO_VALUE` and the reason `NO_REASON`, and only the app's catalogue match turns it into a name; a text longer than `MAX_TEXT_CHARS` is cut, so a cut name can only fail that match. In the NP change turns and weekly replies the flags word is always 0 (none is defined) and the Kotlin parser refuses any other value; in the NP level, skill level, bond and gift count replies the only flag is the among-digits bit (`FLAG_AMONG_DIGITS`: the value was accepted by the among-digits rule after the floors refused it) and the parser refuses any other bit; the score reply's flag is `FLAG_SIGN_CORRECTED`.


**Capture reply (`RustCapture.parse`, design 0027 C1-3, #879)**

`io.github.fate_grand_automata.capture.RustCapture.parse(path, payload, contentEncoding)` answers one Java `byte[]` (`native/fga-ffi/src/capture_jni.rs`); `RustCaptureParser` maps it.

| Reply | Meaning | `RustCaptureParser` | `CaptureDropReason` |
|---|---|---|---|
| more than one byte, first byte `{` | the schema 2 JSON of `fga_capture::parse`, unchanged | `ParsedResponseJson.decode(bytes)`, read as a stream | none: recorded |
| one byte 2..=10 | `fga_capture::Refusal::code` | `null` | none, as `KotlinCaptureParser` returns `null` for an exception |
| one byte 11 | `Refusal::OutOfMemory`, or the payload copy's fallible allocation failed, or the JSON reply array could not be built | throws `RustCaptureOutOfMemory` | `OutOfMemory` |
| one byte 100 | a panic anywhere in the call | throws `RustCaptureFailure` | `HandlerFailure` |
| one byte 101 | a null or unreadable `path` or `payload`, a `path` or `contentEncoding` longer than 64 KiB in modified UTF-8 (`MAX_TEXT_BYTES`, the HTTP head limit), or a Java exception pending after the argument reads | throws `RustCaptureFailure` | `HandlerFailure` |
| any other one byte, a JSON that does not decode, `null` | not produced by the library | throws `RustCaptureFailure` | `HandlerFailure` |

- A null `contentEncoding` is a response without the header, not a bad argument.
- The payload is copied in 16 KiB pieces into a `Vec` reserved with `try_reserve_exact`; the strings are bounded before they are converted. The output `Vec` is dropped as soon as it is copied into the Java array. Nothing is kept between calls.
- `RustCaptureParser` lets one native call run at a time in the process, so Rust's memory outside the Java heap is bounded by one parse (design 0027, C-8). The proxy has already relayed the response when the parse runs.
- `ParsedResponseJson` reads with a nesting limit of 401: the reply wraps the parsed body in one more object than the 400 levels that the parse accepts.
- A variant without the engine (`BuildConfig.NATIVE_READER` false) never loads the library and is unavailable at once; a load failure is unavailable with the loader's message. While unavailable the parser returns `null` and records no dropped response, `CaptureTracker.engineUnavailable` holds the reason and the capture screen shows it while capture is on (C-7). There is no Kotlin fallback.

- **Bounds of the text field.** A score text holds at most `+NN/+MM`; an NP level `Lv.N`; a skill level at most `Lv.10/10`; a gift count `x` and at most three digits; a turns digit set leaves at most a few digits; a bond gain line a few dozen characters; a JP quest or spot name at most about twenty characters.
- **Weekly candidates (#803).** Per character a reply may carry the three most probable classes of the output step the character came from, read from the same output. The app adds a variant form's probability to the character's own and weighs the character against what close catalogue neighbours have at that place, counting 1 minus the three probabilities for every class that is not listed. They travel (k = n) only with a text answer whose confidences travel and whose every character's first candidate is that character with that confidence (the decoder makes it so for a text crop, which has no allowed set); otherwise k = 0. A reply holds at most 11 + 8 x `MAX_TEXT_CHARS` values. The character confidences (m = n) let the app hold a catalogue entry that differs from another in one character to that character's own confidence; they are sent (m = n) whenever the recogniser gave one finite confidence per character of the sent text, and otherwise not (m = 0): an error message or an unread crop has none.
- **Score reply flags.** Index 10 came with the sign correction (`docs/qa/0025-stage-0-baseline.md`, section 4.19), and with it the magic changed from `FSC1` to `FSC2`, so a library and a parser of different layouts cannot meet without the parser refusing the reply (an engine error, which sends the row to the existing reader). `FLAG_SIGN_CORRECTED` means the reader decided on the text with a misread sign read as `+` (the text in the reply is the one the recogniser read); it is for the diagnostics records only: the values mean the same either way.

### Engine settings and bounds

- **Thread bound.** The largest intra-op or tract thread count accepted (`MAX_INTRA_THREADS`, tract's `MAX_TRACT_THREADS`, both 16, the same bound) is a chosen bound, not a measured one: above the core count of current phone CPUs (10 at most), so a measurement never needs more, while a mistaken argument such as `Int.MAX_VALUE` cannot make the backend create that many threads. Arguments are checked before the lock is taken.
- **Plans (tract).** The input width is pinned per plan: with a symbolic width tract took 59 ms per crop against 25 ms pinned on the PC (#524). A crop narrower than the minimum width gives that width, planned at load; wider crops get a plan of their own on first use. Plans are kept up to `MAX_PLANS` (3), since each carries its own optimised graph; the load-time one is never dropped and the oldest of the others goes first. The ONNX export records intermediate shapes with its own symbols (`DynamicDimension.0`), which tract cannot unify with a pinned input shape, so it re-infers them. A contiguous view of the output (`[40 x 18710]` at width 320) is one memcpy instead of an element-by-element collect, about 7% of a read at width 320 on arm64.
- **The parsed model is dropped after the load (design 0028 P3, issue #924).** A `TractBackend` loaded from a file (`load_file`, `load_file_with`, `load_file_staged`; the product engine and its Korean recogniser load this way) keeps only the plans and the file's path: the parsed `InferenceModel` is dropped inside the load, after the stage mark `Planned` and before `Loaded`, so the probes' marks (`LoadStart`, `Parsed`, `Analysed`, `Planned`, `Loaded`) keep their order and the memory reading at `Loaded` is taken after the drop (on MuMu `VmRSS` fell there by about 31 MB; on the tablet the allocator kept the freed pages at first, and the saving showed after the reads, `docs/qa/ocr-drop-parsed.md`). In the stage probe's `loadStages`, `finishUs` (`Planned` to `Loaded`) now includes freeing the parsed model. On the tablet the drop was about 19 to 23 MB less `VmRSS` per loaded model, at the same read speed (`docs/qa/ocr-shared-plan.md`, configuration I); the product engine, with the game in front, held about 22 MB less native heap after the load and after 370 reads, at the same read speed (`docs/qa/ocr-drop-parsed.md`). A backend loaded from bytes (`load_bytes`, `load_bytes_with`) has no file to read again and keeps its parsed model; `holds_parsed()` tells which. A width that is not in the plan cache is planned from the file: parse, analyse, plan, cache the plan as before and drop the parsed model again (the same steps as `SharedTract` after `drop_parsed`, through the shared `parse` and `analyse`). A failure there (the file gone or unreadable) is an ordinary backend error of that read, the cache keeps what it had and the planned widths still read. The plan is built by the same `plan_for` from the same file, so the output is the same: the PC tests compare a dropped and a kept backend exactly, on the stand-in model and with `FGA_OCR_MODEL` on the fixed samples at 320, 400, 480 and a wide crop.
  - **Cache and reloads.** The cache holds `MAX_PLANS` (3) plans; the load-time plan is never evicted, so two other widths stay cached and the oldest of them goes first (`entries.remove(1)`). With at most two widths above the load width in use, each reads the file once per run. With three or more, every use of a width that was evicted reads the file again.
  - **Cost of a reload.** On the tablet a new width took 85 to 92 ms in all with the model dropped: reread 9.7 to 11.1 ms, analysis 4.0 to 4.6 ms, the rest the plan; the plan alone took 72 to 82 ms with the model kept (`docs/qa/ocr-shared-plan.md`, configuration I against H and J). So the drop adds about 14 to 16 ms per reload. The temporary memory overlaps: until the parsed model is dropped again, the proto or the parsed model, the clone inside `plan_for`, the new plan and the cached plans are held together (a full cache evicts only after the new plan is built). The tablet measured +75 to 78 MB right after such a plan, against +45 to 47 MB with the model kept.
  - **The width test.** `fga-ffi/tests/reader_widths.rs` installs the product engine with a recording backend. For each read kind in its own `kinds()` list it scans every size up to `MAX_CROP_WIDTH` x `MAX_CROP_HEIGHT` (2048x256, the largest crop the preprocessing takes) through the size checks of `score_engine`'s reads, then reads, for every accepted height, the widest accepted width through the reader's own path, and asserts that every model input is 320 (the widest ratio is the bond gain crop, 216x37; the weekly name and spot crops read with `recognize_fitted`). A new crop of an existing kind (`Crop::ALL`) or a larger accepted size is caught on its own. A new `score_engine` read function is not seen until it is added to `kinds()`: **a new read function must be added there.**
  - **Rule for a future reader whose accepted crops map above 320 at the model height:** it pays the reloads and the memory above, and the width test fails until the reader is added to it and that cost is accepted, or the reader fits its crops to 320 (`recognize_fitted`).
- **Probe timing.** The probes time the recogniser only: JNI copies and the allowed set are not engine cost. A probe load drops the old model before the new one loads, so two models never sit in memory together and a memory reading after a reload shows one; a failed load therefore leaves none.
- **Executor scope.** `multithread_tract_scope` restores the previous executor only when its closure returns, and `Executor::multithread` panics when the pool cannot be built; the paragraph on tract's executor above explains how the backend catches, restores and raises the panic again, so the caller's panic guard drops the recogniser that stopped mid-run. One thread is tract's own single-threaded path, so a build with the `tract-threads` feature runs one thread exactly as a build without it; more than one thread needs the feature, which builds tract-linalg with `multithread-mm` and gives the backend a rayon pool of that many threads of its own. tract-linalg reads the executor from a thread-local override first, so it is set per call and per thread, for the one-thread backend too (`SingleThread`), and no other tract model in the process changes how it runs; without the feature nothing sets an override, so tract runs on its process default, `SingleThread`.
- **Reader width and defaults.** The tract defaults (the reader width 320 on one thread) are the settings the stored samples, the device probe and the live scans were measured with (`docs/qa/0025-stage-0-baseline.md`, sections 4.15 and 4.16). The reader gives the model the crop without its label rows (#639), and only with that trim and the width 320 did every real device crop of both servers read under shifted and rescaled copies as well; narrower widths lose reads ([reader width and row trim](native-readers.md#the-readers-width-and-row-trim)). A test pins `score_engine::settings`, so a change reaches the product only on purpose.
- **Non-finite output.** A broken SIMD kernel (an emulator is the expected cause) produces NaN or infinity. NaN loses every comparison, so a row of it would decode as the blank and the crop would read as empty; the probe's comparison (each element must be finite and provably within the tolerance) and `Probabilities::new` therefore refuse non-finite values, which must surface as an error, and `inf - inf` must not count as a zero difference. The scan costs far less than the inference.

- **Output dimensions (`backend/mod.rs`).** ONNX Runtime reports dimensions as `i64`. A negative one (ONNX's "unknown") must not become a size of zero, which would read as an empty output instead of a broken one.
- **Backends (`backend/mod.rs`, #524).** Each inference runtime is behind its own Cargo feature, and both are off by default, so a build that picks neither carries no runtime. A backend is one loaded model: the load is the expensive part, so it is built once and run for every crop.
- **Probes (`probes/mod.rs`).** Each stage 1-0 probe returns plain text, so the JNI layer only converts, and each also runs as a host test. `panicProbe` proves the panic guard on the device: the caller sees an error, not a crash.

### Decoder, character list and preprocessing

- **Character list.** PaddleOCR ONNX exports carry their characters in the metadata entry `character`, one per line. RapidOCR reads it with Python's `str.splitlines()`, then puts the CTC blank in front (class 0) and a space at the end (the last class). For PP-OCRv6 small that is 18,708 lines and 18,710 classes. The same layout is kept so that a class number means the same character as in the Python check. The 49 digit classes are the ten ASCII digits, ten superscripts (U+00B9, U+00B2, U+00B3, U+2070, U+2074 to U+2079), ten subscripts, nine circled digits (U+2460 to U+2468) and ten fullwidth digits. The 110 code points that NFKC maps to one ASCII digit are those of Python 3.13's `unicodedata` 15.1 (eleven for each digit; superscript, subscript, circled, fullwidth, mathematical and segmented digits, the ASCII ones included, listed by range so that no Unicode table crate is needed); a weak digit whose missing probability went to another digit's fullwidth or superscript form was nearly read as that digit, so these forms count in the among-digits denominator (`docs/qa/engine-digit-recovery.md`). The unit tests of `among_digits.rs` use the research's values: the JP gain digit 0.7264 with every digit class summing to 0.7264, and the KR level 7 at 0.8793 of 0.8826.
- **Decoding.** `ctc::decode` follows RapidOCR's `CTCLabelDecode`: the PaddleOCR export ends in a softmax, so each row sums to one; the score is the mean of the kept steps' probabilities, each rounded to five decimals, the mean rounded again, and 0 for an empty text; the argmax is numpy's (the first of equal maxima wins) and the rounding is numpy's `round(5)` (round half to even). A tie in the candidates goes to the lower class number. The among-digits sum is over the whole softmax row, also when an allowed set restricted which class could win the step, and the candidates are over the whole row, the blank included. Per emitted symbol the decoder also keeps the sum of the whole softmax row of its step (`char_step_sums`, which a sound output holds at 1 up to rounding) and the smallest value of that row (`char_step_mins`, which a sound output never has below 0), what a reader that weighs the candidates checks before it trusts them (#803).
- **Preprocessing (`docs/qa/0025-stage-0-baseline.md`, section 4.5).** The PC check that chose the model fed the crop upscaled 4x with OpenCV's `INTER_CUBIC` (the measured Python path), then RapidOCR resized it to height 48 (the height the model was trained on) with OpenCV's default `INTER_LINEAR`. Both resamplers copy OpenCV's own 8-bit code on x86 (pixel-centre alignment, replicated borders, weights in 11-bit fixed point), including its SIMD rounding steps, because the model reads small crops where one grey level can matter. Cubic (A = -0.75): integer horizontal pass, float vertical pass rounded half to even; identical to OpenCV 5.1 with IPP switched off on all 370 samples; the Python check ran with IPP on, whose cubic resize differs from OpenCV's own code on 53 of the 10.6 million upscaled pixels, by one grey level each, the one place the Rust code does not match the Python check. Linear: OpenCV's (not bit-exact) `INTER_LINEAR` with its SIMD vertical pass, which drops low bits in three steps; identical to OpenCV on all 370 samples; like OpenCV it does not average the pixels it skips when shrinking. The cubic taps follow OpenCV's SSE order (last tap first, each product added separately, no fused multiply-add), and the linear vertical pass drops 4 bits, keeps the high 16 of each product and rounds the last 2. OpenCV derives the step from the size ratio, not from a requested factor, and computes each source position in f32. For the linear resampler, OpenCV pins positions outside the source to the border pixel with full weight, but only horizontally; vertically it clamps the row indices and keeps the weights. The input is normalised in float32 steps as numpy does: divide by 255, subtract 0.5, divide by 0.5.
- **Widths and limits.** The default minimum width is RapidOCR's `rec_img_shape` width 320 (narrower crops are padded, never shrunk below), the width the Python results used; the tract backend's reader width is the same. The model emits one output step per 8 input columns (40 steps at 320, 4 at 32), so the smallest minimum width a caller may choose is `SMALLEST_MIN_WIDTH` = 8: a narrower input has no step at all. Size limits: matching runs on 720p frames, at most about 1,680 px wide (21:9 at a height of 720), and a text line there is well under 100 px tall, so a crop past the limits is not a text line and is refused before anything is allocated; within them every size product stays far below 2^31, so it cannot overflow where `usize` is 32 bits (armeabi-v7a), the largest being the cubic pass's buffer, `MAX_CROP_HEIGHT` * `MAX_UPSCALE` * `MAX_IMAGE_WIDTH` = 2048 * 16384 = 2^25 values. The widest model input is `MAX_MODEL_WIDTH` = 4,096: a line across a 1,680 px frame at 20 px high (smaller than any game text at 720p) needs 48 x 84 = 4,032, and the output then has 512 steps of 18,710 classes, about 38 MB, the most one crop should cost. The widest crop the recogniser takes is a full 720p frame width with margin and the tallest is more than twice the tallest text line in a 720p frame. The maximum upscale (`MAX_UPSCALE`, 8) is twice the measured 4x, to leave room for trying other scales; the widest and tallest image the resamplers take or produce are a maximal crop at the maximal upscale.
- **Support-score clipping (`clipping.rs`).** The reader decides from the pixels whether the score field is cut off at the bottom: text that runs into a textureless band has lost the lower part of every digit, whatever it reads as. There is no left or right rule (owner decision, after the cut sweep showed what such rules cost in labelled reads): a cut can only shorten a number, so it cannot create the 62 or the 16 the automation acts on, and on real screens `+62/+16` fills the crop edge to edge, so ink at the left or right edge does not separate a whole field from a cut one; what a cut at the sides does to other numbers is measured by the sweep and counts as misses. The 60x30 score region is assumed. A pixel at or below the outline threshold belongs to the dark outline the game draws around score digits; the black columns at the right are outside the game screen (the capture is narrower than the crop), so the content ends at the last column that is not all zero; when no row has texture (an empty panel or a dark band, where the model may still read a digit out of noise) the field is refused, and an all-black crop counts too, since there is nothing to read in it either. A row without texture has steps between neighbouring pixels, and a spread, within the limits of the constants; a flat band shorter than its minimum height is a smooth background, not the end of the content; the rows above a flat band are searched for outline pixels; and a background with texture everywhere, as the game panel has, is not mistaken for the band (a perfectly flat one would look like it).

## Models

A classifier model changes what a reader returns, so it is handled like a template image.

- The training script and its fixed settings live in `tools/`. Keep model binaries under local `build/` by default. Record provenance and the model hash. A named exception needs planner approval and the repository checks.
- Each model has a record: the training script version, the count of training and evaluation samples per label, and the evaluation result table. Evaluation samples are never used for training.
- A PR that replaces a model shows the before and after accuracy table on the same evaluation set.
