package io.github.fate_grand_automata.util.portraits

import io.github.fate_grand_automata.repoInput
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupportImageLookupTest {
    @Test fun `share internal IDs use JP numbers and distinguish regional exclusive identities`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(jp)
        source.catalogs["KR"] = listOf(kr, record(123, 90, "한정"))
        source.catalogs["NA"] = listOf(record(456, 90, "Exclusive"))
        val lookup = SupportImageLookup(source)
        for (kind in SupportCatalogKind.entries) {
            assertEquals("No.90 네로 클라우디우스(브라이드)", lookup.byId(kind, jp.id, "ko")!!.folderName)
            assertEquals("KR.No.90 한정", lookup.byId(kind, 123, "ko")!!.folderName)
            assertEquals("NA.No.90 Exclusive", lookup.byId(kind, 456, "ko")!!.folderName)
            assertNull(lookup.byId(kind, 999, "ko"))
        }
    }

    private fun record(id: Int = 100600, number: Int = 90, name: String = "ネロ・クラウディウス〔ブライド〕", clazz: String = "saber") =
        SupportCatalogRecord(id, number, name, name, clazz, 5, "https://static.atlasacademy.io/JP/Faces/f_1006000.png")
    private val jp get() = record()
    private val kr get() = record(number = 900, name = "네로 클라우디우스(브라이드)")
    private fun entry(kind: SupportCatalogKind = SupportCatalogKind.Servant) = SupportCatalogEntry(
        kind,
        if (kind == SupportCatalogKind.CE) 9400340 else 100600,
        if (kind == SupportCatalogKind.CE) 34 else 90,
        "이름",
        "saber",
        5,
        null,
        setOf("이름"),
    )
    private fun detail(
        region: String = "JP",
        kind: SupportCatalogKind = SupportCatalogKind.Servant,
        id: Int = if (kind == SupportCatalogKind.CE) 9400340 else 100600,
    ) = """{"id":$id,"type":"${if (kind == SupportCatalogKind.CE) "servantEquip" else "normal"}","extraAssets":{
        "${if (kind == SupportCatalogKind.CE) "equipFace" else "faces"}":{"ascension":{"1":"https://static.atlasacademy.io/$region/${if (kind == SupportCatalogKind.CE) "EquipFaces" else "Faces"}/f_1006000.png"}}}}"""

    private class Source : SupportCatalogSource {
        val calls = mutableListOf<String>()
        val catalogs = mutableMapOf<String, List<SupportCatalogRecord>>()
        val details = mutableMapOf<String, String?>()
        val names = mutableMapOf<String, Map<Int, Set<String>>>()
        var dictionary = SupportKoreanDictionary()
        var failKr = false
        override suspend fun koreanNames(): SupportKoreanDictionary {
            calls += "ko-names"
            return dictionary
        }
        override suspend fun servantNames(region: String): Map<Int, Set<String>> {
            calls += "names:$region"
            return names[region].orEmpty()
        }
        override suspend fun catalog(kind: SupportCatalogKind, region: String): List<SupportCatalogRecord> {
            calls += "catalog:$region"
            if (failKr && region == "KR") throw PortraitImportException(PortraitImportError.Network)
            return catalogs[region].orEmpty()
        }
        override suspend fun detail(kind: SupportCatalogKind, region: String, id: Int): String? {
            calls += "detail:$region:$id"
            return details[region]
        }
    }

    @Test fun `effective app languages select regional names with Japanese fallback`() {
        val cases = mapOf(
            "ko-KR" to "KR", "ja-JP" to "JP", "en-GB" to "NA", "zh-Hans" to "CN",
            "zh-Hant" to "TW", "zh-TW" to "TW", "zh-HK" to "TW", "fr-FR" to "JP", "" to "JP",
        )
        cases.forEach { (tag, region) -> assertEquals(region, SupportImageCatalog.languageRegion(tag)) }
    }

    @Test fun `localized names join by internal id and keep the JP collection number`() {
        val result = SupportImageCatalog.merge(SupportCatalogKind.Servant, listOf(jp), listOf(kr), emptyList()).single()
        assertEquals(100600, result.id)
        assertEquals(90, result.number)
        assertEquals("No.90 네로 클라우디우스(브라이드)", result.folderName)
        assertEquals(result, SupportImageCatalog.search(listOf(result), "네로").single())
        assertEquals(result, SupportImageCatalog.search(listOf(result), "ネロ").single())
    }

    @Test fun `an unreleased item keeps its Japanese name even if regional numbers collide`() {
        val olga = record(4000100, 444, "Ｕ－オルガマリー")
        val unrelated = record(999999, 444, "다른 서번트")
        val result =
            SupportImageCatalog.merge(SupportCatalogKind.Servant, listOf(olga), listOf(unrelated), emptyList()).single()
        assertEquals("Ｕ－オルガマリー", result.name)
        assertTrue(SupportImageCatalog.search(listOf(result), "다른").isEmpty())
        assertTrue(SupportImageCatalog.search(listOf(result), "u 올가").isEmpty())
        assertEquals(result, SupportImageCatalog.search(listOf(result), "U オルガマリー").single())
    }

    @Test fun `same names with different classes remain separate choices`() {
        val variants = listOf(record(301300, 70, "스카사하", "lancer"), record(602400, 133, "스카사하", "assassin"))
        val results = SupportImageCatalog.search(
            SupportImageCatalog.merge(SupportCatalogKind.Servant, variants, variants, variants),
            "스카사하",
        )
        assertEquals(listOf(70, 133), results.map { it.number })
        assertEquals(
            2,
            results.map { it.className }.toSet().size,
        )
    }

    @Test fun `number lookup is exact and unicode names ignore case spacing and punctuation`() {
        val all = SupportImageCatalog.merge(
            SupportCatalogKind.Servant,
            listOf(jp, record(2, 900, "Other")),
            emptyList(),
            emptyList(),
        )
        assertEquals(90, SupportImageCatalog.search(all, "９０").single().number)
        assertEquals(90, SupportImageCatalog.search(all, "ネロ クラウディウス ブライド").single().number)
        assertTrue(SupportImageCatalog.search(all, "9").isEmpty())
        for (bad in listOf(
            "",
            "   ",
            "///",
            "0",
            "2147483648",
            "99999999999999",
        )) {
            assertFailsWith<PortraitImportException> { SupportImageCatalog.search(all, bad) }
        }
    }

    @Test fun `search does not silently truncate large result sets`() {
        val records = (1..201).map { record(it, it, "Test $it") }
        val entries = SupportImageCatalog.merge(SupportCatalogKind.CE, records, emptyList(), emptyList())
        assertEquals(201, SupportImageCatalog.search(entries, "Test").size)
    }

    @Test fun `catalog excludes enemies exp cards zero collection numbers and unnamed records`() {
        val text = """[{"id":1,"collectionNo":1,"name":"Good","type":"normal"},
        {"id":2,"collectionNo":2,"name":"Enemy","type":"enemyCollectionDetail"},
        {"id":3,"collectionNo":0,"name":"Hidden","type":"normal"},
        {"id":4,"collectionNo":4,"name":"","type":"normal"}]"""
        assertEquals(listOf(1), SupportImageCatalog.parse(text, SupportCatalogKind.Servant).map { it.id })
        assertEquals(emptyList(), SupportImageCatalog.parse(text, SupportCatalogKind.CE))
    }

    @Test fun `CE catalog searches both translated and Japanese names without changing identity`() {
        val jpCe = record(9400340, 34, "カレイドスコープ")
        val krCe = record(9400340, 34, "컬라이더스코프")
        val all = SupportImageCatalog.merge(SupportCatalogKind.CE, listOf(jpCe), listOf(krCe), emptyList())
        for (query in listOf("34", "컬라이더", "カレイド")) {
            val hit = SupportImageCatalog.search(all, query).single()
            assertEquals(9400340, hit.id)
            assertEquals(
                "No.34 컬라이더스코프",
                hit.folderName,
            )
        }
    }

    @Test fun `large regional campaign numbers do not break the entire CE catalog`() {
        val japanese = SupportImageCatalog.parse(
            """[
            {"id":9400340,"collectionNo":34,"type":"servantEquip","name":"カレイドスコープ"},
            {"id":9310560,"collectionNo":2397,"type":"servantEquip","name":"藤丸立香はわからない"}
        ]""",
            SupportCatalogKind.CE,
        )
        val korean = SupportImageCatalog.parse(
            """[
            {"id":9400340,"collectionNo":34,"type":"servantEquip","name":"컬라이더스코프"},
            {"id":9310560,"collectionNo":23970,"type":"servantEquip","name":"후지마루 리츠카는 잘 모르겠다"},
            {"id":90082001,"collectionNo":202022,"type":"servantEquip","name":"5th Anniversary"}
        ]""",
            SupportCatalogKind.CE,
        )
        val entries = SupportImageCatalog.merge(SupportCatalogKind.CE, japanese, korean, emptyList())
        assertEquals("컬라이더스코프", SupportImageCatalog.search(entries, "34").single().name)
        assertEquals("후지마루 리츠카는 잘 모르겠다", SupportImageCatalog.search(entries, "2397").single().name)
        assertEquals(2, entries.size)
    }

    @Test fun `lookup uses only necessary catalogs and invalid queries do no network work`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(jp)
        source.catalogs["KR"] = listOf(kr)
        val lookup = SupportImageLookup(source)
        assertEquals("네로 클라우디우스(브라이드)", lookup.search(SupportCatalogKind.Servant, "90", "ko-KR").single().name)
        assertEquals(listOf("catalog:JP", "catalog:KR"), source.calls)
        source.calls.clear()
        assertFailsWith<PortraitImportException> { lookup.search(SupportCatalogKind.CE, "0", "ko") }
        assertTrue(source.calls.isEmpty())
    }

    @Test fun `JP art wins and stops before other servers`() = runBlocking {
        val source = Source()
        source.details["JP"] = detail().replace(
            "}}}}",
            "},\"2\":{\"2\":\"https://static.atlasacademy.io/JP/Faces/f_1006002.png\"}}}}",
        )
        source.details["KR"] = detail("KR")
        val pictures = SupportImageLookup(source).portraits(entry())
        assertEquals(2, pictures.size)
        assertTrue(pictures.all { "/JP/" in it.url })
        assertEquals(listOf("detail:JP:100600"), source.calls)
    }

    @Test fun `JP portraits do not require a regional counterpart`() = runBlocking {
        val source = Source()
        source.details["JP"] = detail()
        assertTrue(SupportImageLookup(source).portraits(entry()).single().url.contains("/JP/"))
    }

    @Test fun `JP lookup does not fetch its detail twice`() = runBlocking {
        val source = Source()
        source.details["JP"] = detail()
        SupportImageLookup(source).portraits(entry())
        assertEquals(listOf("detail:JP:100600"), source.calls)
    }

    @Test fun `wrong identity and wrong image families stop before storage`() {
        assertFailsWith<PortraitImportException> { SupportAssetMetadata.parse(detail(id = 999), entry(), "JP") }
        assertFailsWith<PortraitImportException> { SupportAssetMetadata.parse(detail("KR"), entry(), "JP") }
        assertFailsWith<PortraitImportException> {
            SupportAssetMetadata.parse(detail().replace("Faces/", "CharaGraph/"), entry(), "JP")
        }
        val ce = entry(SupportCatalogKind.CE)
        assertEquals(1, SupportAssetMetadata.parse(detail(kind = SupportCatalogKind.CE), ce, "JP").size)
        assertFailsWith<PortraitImportException> {
            SupportAssetMetadata.parse(detail(kind = SupportCatalogKind.CE).replace("EquipFaces/", "Faces/"), ce, "JP")
        }
    }

    @Test fun `unsupported or empty asset data never generates a speculative crop`() = runBlocking {
        val source = Source()
        source.details["JP"] = """{"id":100600,"type":"normal","extraAssets":{}}"""
        assertEquals(
            PortraitImportError.Image,
            assertFailsWith<PortraitImportException> { SupportImageLookup(source).portraits(entry()) }.reason,
        )
        source.details.clear()
        assertEquals(
            PortraitImportError.NotFound,
            assertFailsWith<PortraitImportException> { SupportImageLookup(source).portraits(entry()) }.reason,
        )
    }

    @Test fun `generated CE folders and ordinary filenames display without truncating No dot`() {
        assertEquals("No.34 컬라이더스코프", ServantPortraitFolder.displayName("No.34 컬라이더스코프"))
        assertEquals("Kaleidoscope", ServantPortraitFolder.displayName("Kaleidoscope.png"))
        assertEquals("No.34 Test", ServantPortraitFolder.displayName("No.34 Test.PNG"))
        assertEquals(
            setOf("No.34 새 이름", "Black Grail.png"),
            ServantPortraitFolder.renameSelections(setOf("No.34 Old", "Black Grail.png"), 34, "No.34 새 이름"),
        )
        assertEquals("No.34 새 이름", ServantPortraitFolder.resolve("No.34 Old", listOf("No.34 새 이름")))
    }

    @Test fun `ascension alias finds both Melusine versions even when a basic name already matches`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(
            record(304800, 312, "妖精騎士ランスロット", "lancer"),
            record(901700, 390, "メリュジーヌ", "ruler"),
        )
        source.catalogs["KR"] = listOf(record(304800, 312, "요정기사 랜슬롯", "lancer"), record(901700, 390, "멜뤼진", "ruler"))
        source.names["JP"] = mapOf(304800 to setOf("メリュジーヌ"))
        source.names["KR"] = mapOf(304800 to setOf("멜뤼진"), 999999 to setOf("멜뤼진"))
        val lookup = SupportImageLookup(source)
        for (query in listOf("멜뤼진", "멜 뤼 진", "멜뤼", "メリュジーヌ")) {
            assertEquals(
                setOf(312, 390),
                lookup.search(SupportCatalogKind.Servant, query, "ko").map {
                    it.number
                }.toSet(),
            )
        }
        val lancer = lookup.search(SupportCatalogKind.Servant, "요정기사랜슬롯", "ko").single()
        assertEquals(312, lancer.number)
        assertEquals("요정기사 랜슬롯", lancer.name)
    }

    @Test fun `number and CE lookups never request the extra servant name tables`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(jp)
        SupportImageLookup(source).search(SupportCatalogKind.Servant, "９０", "ja")
        SupportImageLookup(source).search(SupportCatalogKind.CE, "ネロ", "ja")
        assertFalse(source.calls.any { it.startsWith("names:") })
    }
    private val tamamo = 2301100
    private fun dictSource(): Source {
        val source = Source()
        source.catalogs["JP"] = listOf(jp, record(tamamo, 448, "玉兎", "foreigner"))
        source.catalogs["KR"] = listOf(kr)
        source.dictionary = SupportKoreanDictionary(
            names = mapOf(tamamo to setOf("옥토끼", "료기 시키", "옥토끼 카구야"), 100600 to setOf("사전전용이름")),
            aliases = mapOf(tamamo to setOf("미실장별명"), 100600 to setOf("지속별명")),
        )
        return source
    }

    @Test
    fun `KR-missing servant is found by both dictionary names and aliases and keeps its JP display`() = runBlocking {
        val lookup = SupportImageLookup(dictSource())
        for (query in listOf("카구야", "옥토", "료기", "료기시키", "옥토끼 카구야", "미실장별명")) {
            val hit = lookup.search(SupportCatalogKind.Servant, query, "ko-KR").single()
            assertEquals(tamamo, hit.id)
            assertEquals(448, hit.number)
            assertEquals("玉兎", hit.name)
            assertEquals("No.448 玉兎", hit.folderName)
            assertNull(hit.sourceRegion)
        }
    }

    @Test fun `KR-released servant is found by aliases while dictionary names are ignored`() = runBlocking {
        val lookup = SupportImageLookup(dictSource())
        assertTrue(lookup.search(SupportCatalogKind.Servant, "사전전용", "ko-KR").isEmpty())
        assertEquals(90, lookup.search(SupportCatalogKind.Servant, "지속별명", "ko-KR").single().number)
        assertEquals(90, lookup.search(SupportCatalogKind.Servant, "네로", "ko-KR").single().number)
        val aliasesOnly = dictSource().apply { dictionary = SupportKoreanDictionary(aliases = dictionary.aliases) }
        assertEquals(
            90,
            SupportImageLookup(aliasesOnly).search(SupportCatalogKind.Servant, "지속별명", "ko-KR").single().number,
        )
    }

    @Test fun `number and CE searches do not use the dictionary`() = runBlocking {
        val source = dictSource()
        assertEquals(448, SupportImageLookup(source).search(SupportCatalogKind.Servant, "448", "ko-KR").single().number)
        assertFalse("ko-names" in source.calls)
        source.calls.clear()
        source.dictionary =
            SupportKoreanDictionary(names = mapOf(2301100 to setOf("옥토끼")), aliases = mapOf(2301100 to setOf("미실장별명")))
        assertTrue(SupportImageLookup(source).search(SupportCatalogKind.CE, "옥토끼", "ko-KR").isEmpty())
        assertTrue(SupportImageLookup(source).search(SupportCatalogKind.CE, "미실장별명", "ko-KR").isEmpty())
        assertFalse("ko-names" in source.calls)
    }

    @Test fun `empty dictionary does not break search`() = runBlocking {
        val source = dictSource()
        source.dictionary = SupportKoreanDictionary()
        assertEquals(90, SupportImageLookup(source).search(SupportCatalogKind.Servant, "ネロ", "ko-KR").single().number)
        assertTrue(SupportImageLookup(source).search(SupportCatalogKind.Servant, "옥토끼", "ko-KR").isEmpty())
    }

    @Test
    fun `non-Korean language with a failing KR catalog still searches and applies dictionary names and aliases`() =
        runBlocking {
            val source = dictSource()
            source.failKr = true
            val lookup = SupportImageLookup(source)
            assertEquals(tamamo, lookup.search(SupportCatalogKind.Servant, "카구야", "ja").single().id)
            assertEquals(tamamo, lookup.search(SupportCatalogKind.Servant, "미실장별명", "ja").single().id)
            assertEquals(90, lookup.search(SupportCatalogKind.Servant, "사전전용", "ja").single().number)
            assertEquals(90, lookup.search(SupportCatalogKind.Servant, "지속별명", "ja").single().number)
        }

    @Test fun `non-Korean language checks the KR catalog before applying dictionary names`() = runBlocking {
        val lookup = SupportImageLookup(dictSource())
        assertTrue(lookup.search(SupportCatalogKind.Servant, "사전전용", "ja").isEmpty())
        assertEquals(90, lookup.search(SupportCatalogKind.Servant, "지속별명", "ja").single().number)
        assertEquals(tamamo, lookup.search(SupportCatalogKind.Servant, "옥토끼", "ja").single().id)
    }

    @Test fun `dictionary parser reads valid input with ko-only and aliases rows and ignores unknown fields`() {
        val parsed = SupportKoreanNames.parse(
            """{"source":"x","extra":1,"servants":[
            {"id":2301100,"no":448,"jp":"玉兎","note":true,"ko":["옥토끼","료기 시키"]},
            {"id":406100,"ko":["사이카 마고이치"],"aliases":["김충선"]},
            {"id":306000,"ko":["미유"]}]}""",
        )
        assertEquals(
            SupportKoreanDictionary(
                names = mapOf(2301100 to setOf("옥토끼", "료기 시키"), 406100 to setOf("사이카 마고이치"), 306000 to setOf("미유")),
                aliases = mapOf(406100 to setOf("김충선")),
            ),
            parsed,
        )
    }

    @Test fun `dictionary parser skips bad ids and blank names or aliases`() {
        val parsed = SupportKoreanNames.parse(
            """{"servants":[
            {"id":0,"ko":["영"],"aliases":["영별명"]},{"id":-5,"ko":["음수"]},
            {"id":10,"ko":["", "  ", "좋음"],"aliases":["", "  ", "별명"]},
            {"id":11,"ko":[],"aliases":["", "  "]}] }""",
        )
        assertEquals(
            SupportKoreanDictionary(
                names = mapOf(10 to setOf("좋음")),
                aliases = mapOf(10 to setOf("별명")),
            ),
            parsed,
        )
    }

    @Test fun `dictionary parser rejects invalid structure`() {
        for (bad in listOf(
            "", "not json", "[]", "{}", """{"servants":{}}""", """{"servants":[1]}""",
            """{"servants":[{"ko":["a"]}]}""", """{"servants":[{"id":"x","ko":["a"]}]}""",
            """{"servants":[{"id":1}]}""", """{"servants":[{"id":1,"aliases":["a"]}]}""",
            """{"servants":[{"id":1,"ko":[3]}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":"bad"}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":123}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":null}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":{}}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":[3]}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":[null]}]}""",
            """{"servants":[{"id":1,"ko":["a"],"aliases":[true]}]}""",
        )) {
            assertEquals(
                PortraitImportError.Metadata,
                assertFailsWith<PortraitImportException> { SupportKoreanNames.parse(bad) }.reason,
                bad,
            )
        }
    }
    private fun bundledDictionary(): SupportKoreanDictionary {
        val file = repoInput("fga.servantNamesKo")
        assertTrue(file.isFile, file.absolutePath)
        return SupportKoreanNames.parse(file.readText(Charsets.UTF_8))
    }
    private fun idsWithAlias(alias: String) = bundledDictionary().aliases.filterValues { alias in it }.keys

    @Test fun `bundled dictionary asset parses with the pinned names and alias totals`() {
        val parsed = bundledDictionary()
        assertEquals(48, parsed.names.size)
        assertEquals(174, parsed.aliases.size)
        assertEquals(232, parsed.aliases.values.sumOf { it.size })
        assertEquals(setOf("사이카 마고이치"), parsed.names.getValue(406100))
        assertEquals(setOf("마츠나가 단죠", "마츠나가 히사히데"), parsed.names.getValue(705500))
        assertTrue(parsed.names.getValue(2301100).containsAll(listOf("옥토끼", "료기 시키", "옥토끼 카구야")))
        assertTrue(parsed.names.getValue(2501700).containsAll(listOf("다이너마이트 리큐", "큐티 코마")))
    }

    @Test fun `bundled dictionary asset keeps the reviewed nickname examples on their servants`() {
        assertEquals(setOf(100100), idsWithAlias("청밥"))
        assertEquals(setOf(200100), idsWithAlias("홍차"))
        assertEquals(setOf(201600), idsWithAlias("홍얼"))
        assertEquals(setOf(601500), idsWithAlias("키리츠쿠"))
        assertEquals(setOf(504500, 704700), idsWithAlias("캐밥"))
        assertEquals(setOf(601800, 702400, 2500300, 2501600), idsWithAlias("엑밥"))
        assertEquals(setOf(2300700, 2300800), idsWithAlias("자비즈"))
        assertEquals(setOf(1001700), idsWithAlias("히비치카"))
        assertEquals(setOf(406100, 205200), idsWithAlias("김충선"))
        assertEquals(setOf(705500), idsWithAlias("버미육"))
    }

    @Test fun `bundled nickname finds only the archer Emiya among the three Emiyas`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(
            record(200100, 11, "エミヤ", "archer"),
            record(201600, 99, "エミヤ〔オルタ〕", "archer"),
            record(601500, 300, "エミヤ〔キリツグ〕", "assassin"),
        )
        source.catalogs["KR"] = listOf(
            record(200100, 11, "에미야", "archer"),
            record(201600, 99, "에미야〔얼터〕", "archer"),
            record(601500, 300, "에미야〔키리츠구〕", "assassin"),
        )
        source.dictionary = bundledDictionary()
        val lookup = SupportImageLookup(source)
        assertEquals(listOf(200100), lookup.search(SupportCatalogKind.Servant, "홍차", "ko-KR").map { it.id })
        assertEquals(listOf(201600), lookup.search(SupportCatalogKind.Servant, "홍얼", "ko-KR").map { it.id })
        assertEquals(listOf(601500), lookup.search(SupportCatalogKind.Servant, "키리츠쿠", "ko-KR").map { it.id })
    }

    @Test fun `missing JP images fall back to KR and stop before NA`() = runBlocking {
        val source = Source()
        source.details["KR"] = detail("KR")
        source.details["NA"] = detail("NA")
        assertTrue(SupportImageLookup(source).portraits(entry()).single().url.contains("/KR/"))
        assertEquals(listOf("detail:JP:100600", "detail:KR:100600"), source.calls)
    }

    @Test fun `empty JP images and missing KR images fall back to NA for both kinds`() = runBlocking {
        for (kind in SupportCatalogKind.entries) {
            val target = entry(kind)
            val source = Source()
            source.details[
                "JP",
            ] =
                """{"id":${target.id},"type":"${if (kind == SupportCatalogKind.CE) "servantEquip" else "normal"}","extraAssets":{}}"""
            source.details["NA"] = detail("NA", kind)
            assertTrue(SupportImageLookup(source).portraits(target).single().url.contains("/NA/"))
            assertEquals(listOf("JP", "KR", "NA"), source.calls.map { it.split(':')[1] })
        }
    }

    @Test fun `invalid JP identity fails without trying another server`() = runBlocking {
        val source = Source()
        source.details["JP"] = detail(id = 999)
        source.details["KR"] = detail("KR")
        assertEquals(
            PortraitImportError.Metadata,
            assertFailsWith<PortraitImportException> { SupportImageLookup(source).portraits(entry()) }.reason,
        )
        assertEquals(listOf("detail:JP:100600"), source.calls)
    }

    @Test fun `search falls back to KR only after no JP result and supports regional campaign numbers`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(jp)
        source.catalogs["KR"] = listOf(record(90082001, 202022, "한국 전용 예장"))
        val target = SupportImageLookup(source).search(SupportCatalogKind.CE, "202022", "ja").single()
        assertEquals(90082001, target.id)
        assertEquals("KR.No.202022 한국 전용 예장", target.folderName)
        assertEquals(listOf("catalog:JP", "catalog:KR"), source.calls)
    }

    @Test fun `NA is searched last and successful JP results never request NA`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(jp)
        source.catalogs["NA"] = listOf(record(555, 123, "NA exclusive CE"))
        val lookup = SupportImageLookup(source)
        assertEquals(90, lookup.search(SupportCatalogKind.CE, "90", "ja").single().number)
        assertEquals(listOf("catalog:JP"), source.calls)
        source.calls.clear()
        assertEquals("NA", lookup.search(SupportCatalogKind.CE, "exclusive", "ja").single().sourceRegion)
        assertEquals(listOf("catalog:JP", "catalog:KR", "catalog:NA"), source.calls)
    }

    @Test fun `all three empty search results stop without CN or TW requests`() = runBlocking {
        val source = Source()
        assertTrue(SupportImageLookup(source).search(SupportCatalogKind.CE, "9999", "ja").isEmpty())
        assertEquals(listOf("catalog:JP", "catalog:KR", "catalog:NA"), source.calls)
    }

    @Test fun `fallback search keeps the JP number and localized name for a shared identity`() = runBlocking {
        val source = Source()
        source.catalogs["JP"] = listOf(jp)
        source.catalogs["KR"] = listOf(kr)
        source.catalogs["NA"] = listOf(record(name = "Nero Bride", number = 999))
        val result = SupportImageLookup(source).search(SupportCatalogKind.Servant, "Nero Bride", "ko").single()
        assertEquals(90, result.number)
        assertEquals("네로 클라우디우스(브라이드)", result.name)
        assertNull(result.sourceRegion)
        assertEquals("No.90 네로 클라우디우스(브라이드)", result.folderName)
    }

    @Test fun `regional fallback folders never resolve or rename another regions selections`() {
        val regional = ServantPortraitFolder.name(90, "지역 전용", "KR")
        assertEquals(90, ServantPortraitFolder.number(regional))
        assertNull(ServantPortraitFolder.resolve(regional, listOf("No.90 기존 이미지", "NA.No.90 다른 이미지")))
        assertEquals(
            setOf("No.90 기존 이미지", regional),
            ServantPortraitFolder.renameSelections(setOf("No.90 기존 이미지", "KR.No.90 예전 이름"), 90, regional),
        )
        assertEquals("KR.No.202022 새 이름", ServantPortraitFolder.resolve("KR.No.202022", listOf("KR.No.202022 새 이름")))
    }
}
