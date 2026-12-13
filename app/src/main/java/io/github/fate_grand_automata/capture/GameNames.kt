package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaCollectionNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

data class GameNameMap(
    val items: Map<Long, String> = emptyMap(),
    val servants: Map<Long, String> = emptyMap(),
    val equips: Map<Long, String> = emptyMap(),
    val itemIcons: Map<Long, String> = emptyMap(),
    val servantData: Map<Long, AtlasBasic> = emptyMap(),
    val equipData: Map<Long, AtlasBasic> = emptyMap(),
    val mysticData: Map<Long, AtlasBasic> = emptyMap(),
    val itemData: Map<Long, AtlasBasic> = emptyMap(),
    val svtData: Map<Long, AtlasBasic> = emptyMap(),
    val commandCodeData: Map<Long, AtlasBasic> = emptyMap(),
    val classBoards: Map<Long, ClassBoardSummary> = emptyMap(),
    val gachas: Map<Long, GachaSummary> = emptyMap(),
    /**
     * The `basic_servant` list of the account's own server alone (KR or JP), never merged with the other one;
     * [servantData] is merged, so it cannot give a per-server total. Empty when that list is not available.
     */
    val accountServants: Map<Long, AtlasBasic> = emptyMap(),
) {
    fun item(id: Long) = items[id] ?: "Item #$id"
    fun servant(id: Long) = servants[id] ?: "Servant #$id"
    fun equip(id: Long) = equips[id] ?: "CE #$id"
    fun drop(type: Int, id: Long): String = when (type) {
        1 -> servant(id)
        2 -> item(id)
        3 -> equip(id)
        else -> "Item #$id"
    }
}

/** Downloads public lists and missing JP item names; only public item ids enter requests. */
class GameNames(
    private val directory: File,
    private val download: (String) -> String = DEFAULT_DOWNLOAD,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var isScriptRunning: () -> Boolean = { ChaldeaSyncManager.isScriptRunning }

    internal constructor(
        directory: File,
        download: (String) -> String,
        now: () -> Long,
        isScriptRunning: () -> Boolean,
    ) : this(directory, download, now) {
        this.isScriptRunning = isScriptRunning
    }
    private data class CachedMetadata(val lastModified: Long, val length: Long, val data: Map<Long, AtlasBasic>)
    private data class JpNeed(
        val items: Boolean = false,
        val servants: Boolean = false,
        val equips: Boolean = false,
        val mystics: Boolean = false,
    ) {
        val any get() = items || servants || equips || mystics
        companion object {
            val All = JpNeed(items = true, servants = true, equips = true, mystics = true)
        }
    }

    private val mutex = Mutex()
    private var loaded: GameNameMap? = null
    private var hasMysticNames = false
    private val metadataCache = ConcurrentHashMap<String, CachedMetadata>()

    /** Cache-only servant, CE, and command-code collection numbers from KR and JP details files; never downloads or throws. */
    fun collectionNumbers(): ChaldeaCollectionNumbers = runCatching {
        fun readCachedMap(list: String): Map<Long, Long> {
            val out = LinkedHashMap<Long, Long>()
            for (server in listOf("KR", "JP")) {
                for ((id, basic) in cachedMetadata(list, server)) {
                    val colNo = basic.collectionNo
                    if (colNo != null && colNo > 0L) out[id] = colNo
                }
            }
            return out
        }
        ChaldeaCollectionNumbers(
            equips = readCachedMap("basic_equip"),
            commandCodes = readCachedMap("basic_command_code"),
            servants = readCachedMap("basic_servant"),
        )
    }.getOrDefault(ChaldeaCollectionNumbers.EMPTY)

    /** Cache-only rows of one Atlas list (for example `basic_servant`) of [server] (KR or JP); never downloads or throws. */
    fun cachedRows(list: String, server: String): Map<Long, AtlasBasic> =
        runCatching { cachedMetadata(list, server) }.getOrDefault(emptyMap())

    /** Ensures KR and JP servant, CE, and command-code lists are cached (respecting daily attempt limits). */
    suspend fun ensureChaldeaCollectionLists(shouldStop: () -> Boolean = { false }): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val before = collectionNumbers()
                for (list in listOf("basic_equip", "basic_command_code", "basic_servant")) {
                    for (server in listOf("KR", "JP")) {
                        if (shouldStop()) return@withLock collectionNumbers() != before
                        metadata(list, server = server)
                    }
                }
                collectionNumbers() != before
            }
        }

    suspend fun resolve(
        runs: List<RunGains>,
        outsideItemIds: List<Long> = emptyList(),
        includeCards: Boolean = false,
        hasJpAccount: Boolean = false,
        cardIds: Collection<Long> = emptyList(),
        extraServantIds: Collection<Long> = emptyList(),
        includeSvtData: Boolean = false,
    ): GameNameMap = withContext(Dispatchers.IO) {
        mutex.withLock {
            val kr = resolveKr(runs, outsideItemIds, servantIds = extraServantIds)
            val withCards = if (includeCards) {
                kr.copy(
                    svtData = metadata("basic_svt"),
                    commandCodeData = metadata("basic_command_code"),
                )
            } else if (includeSvtData) {
                // Only the names and icons of embers and Fou in battle drops; unlike the card path it never downloads while a script runs.
                kr.copy(svtData = metadata("basic_svt", allowDownload = !isScriptRunning()))
            } else {
                kr
            }
            // Servant faces come from servantData; only the callers that show faces (the login breakdown) ask for it.
            val names = if (extraServantIds.isEmpty()) {
                withCards
            } else {
                withCards.copy(
                    servantData = metadata("basic_servant"),
                )
            }
            val drops = runs.flatMap { it.items }
            val itemIds = drops.filter { it.type == 2 }.map { it.objectId } + outsideItemIds
            val servantIds = drops.filter { it.type == 1 }.map { it.objectId } + runs.flatMap { it.bond.keys }
            val equipIds = drops.filter { it.type == 3 }.map { it.objectId }
            val missingCards = includeCards && cardIds.any { it !in names.svtData }
            val need = if (hasJpAccount) {
                JpNeed.All
            } else {
                JpNeed(
                    items = itemIds.any { it !in names.items },
                    servants =
                    servantIds.any { it !in names.servants } ||
                        extraServantIds.any { it !in names.servants || it !in names.servantData } ||
                        missingCards,
                    equips = equipIds.any { it !in names.equips } || missingCards,
                )
            }
            jpFallback.merge(withJpLists(names, need, includeCards || includeSvtData), itemIds)
        }
    }

    private val jpFallback = JpItemFallback(directory, download, now)
    private val versions = AtlasVersions(directory, download, now)

    // Keep this cache KR-only, so JP results cannot suppress the existing KR refresh attempts.
    private fun resolveKr(
        runs: List<RunGains>,
        outsideItemIds: List<Long> = emptyList(),
        servantIds: Collection<Long> = emptyList(),
        equipIds: Collection<Long> = emptyList(),
        allowDownload: Boolean = true,
    ): GameNameMap {
        val cached =
            loaded ?: GameNameMap(read("nice_item"), read("basic_servant"), read("basic_equip"), read("item_icons"))
        val drops = runs.flatMap { it.items }
        var icons = cached.itemIcons
        val items = refresh(
            "nice_item",
            cached.items,
            drops.filter {
                it.type == 2
            }.map { it.objectId } + RunGains.FRUIT_IDS + outsideItemIds,
            allowDownload = allowDownload,
        ) {
            icons = it
        }
        // Older installs can have today's names/attempt without an icon map. Its retry budget is independent.
        if (!File(directory, "item_icons.json").isFile) {
            if (allowDownload) {
                runCatching {
                    if (!canAttempt("item_icons")) return@runCatching
                    val regionHash = versions.current()?.get("KR")
                    val body = download("https://api.atlasacademy.io/export/KR/nice_item.json")
                    check(parseNames(body).isNotEmpty())
                    icons = saveIcons(body)
                    saveMetadata("nice_item", parseBasic(body), regionHash)
                }
            }
        } else if (icons.isEmpty()) {
            icons = read("item_icons")
        }
        val servants = refresh(
            "basic_servant",
            cached.servants,
            drops.filter {
                it.type == 1
            }.map { it.objectId } + runs.flatMap { it.bond.keys } + servantIds,
            allowDownload = allowDownload,
        )
        val equips =
            refresh(
                "basic_equip",
                cached.equips,
                drops.filter {
                    it.type == 3
                }.map { it.objectId } + equipIds,
                allowDownload = allowDownload,
            )
        return GameNameMap(items, servants, equips, icons).also { loaded = it }
    }

    /** Servant and CE names for the friend manager; ids missing from the cache follow the usual daily refresh. */
    suspend fun friends(
        servantIds: Collection<Long>,
        equipIds: Collection<Long>,
        hasJpAccount: Boolean = false,
    ): GameNameMap = withContext(Dispatchers.IO) {
        mutex.withLock {
            val kr = resolveKr(emptyList(), servantIds = servantIds, equipIds = equipIds)
                .copy(servantData = metadata("basic_servant"))
            val need = if (hasJpAccount) {
                JpNeed.All
            } else {
                JpNeed(
                    servants = servantIds.any { it !in kr.servants || it !in kr.servantData },
                    equips = equipIds.any { it !in kr.equips },
                )
            }
            withJpLists(kr, need)
        }
    }

    /** Metadata has an independent migration budget when a legacy name-only cache exists. */
    suspend fun dashboard(states: Collection<AccountState> = emptyList(), hasJpAccount: Boolean = false): GameNameMap =
        dashboardTables(states.map(::DashboardStateTables), hasJpAccount)

    internal suspend fun dashboardTables(
        states: Collection<DashboardStateTables>,
        hasJpAccount: Boolean = false,
    ): GameNameMap {
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val allowDownload = !isScriptRunning()
                val names = resolveKr(emptyList(), allowDownload = allowDownload)
                val mysticFile = File(directory, "basic_mystic_code.json")
                val krHash = if (allowDownload) versions.current()?.get("KR") else null
                if (allowDownload &&
                    (
                        !hasMysticNames || !mysticFile.isFile ||
                            (krHash != null && readNamesHash("basic_mystic_code") != krHash)
                        )
                ) {
                    hasMysticNames =
                        refresh(
                            "basic_mystic_code",
                            read("basic_mystic_code"),
                            emptyList(),
                            allowDownload = true,
                        ).isNotEmpty()
                }
                fun ids(table: String, field: String) = states.flatMap { it.rows(table).orEmpty() }
                    .mapNotNull { it.number(field) }.toSet()
                val coinIds = states.flatMap { it.rows("userSvtCoin").orEmpty() }
                    .mapNotNull { row ->
                        val svtId = row.number("svtId") ?: return@mapNotNull null
                        row.number("num")?.takeIf { it > 0 } ?: return@mapNotNull null
                        svtId * 100 + 1
                    }.toSet()
                val required = mutableMapOf(
                    "nice_item" to ids("userItem", "itemId") + coinIds,
                    "basic_servant" to ids("userSvtCollection", "svtId"),
                    "basic_equip" to emptySet(),
                    "basic_mystic_code" to ids("userEquip", "equipId"),
                )
                val items = metadata("nice_item", required["nice_item"].orEmpty(), allowDownload = allowDownload)
                val servants = metadata("basic_servant", allowDownload = allowDownload)
                required["basic_equip"] = ids("userSvt", "svtId") - servants.keys
                val equips = metadata("basic_equip", allowDownload = allowDownload)
                val mystics = metadata("basic_mystic_code", allowDownload = allowDownload)
                val hasCommandCodeCollection = states.any { it.rows("userCommandCodeCollection") != null }
                val svtCards = cachedMetadata("basic_svt")
                val commandCodes = if (hasCommandCodeCollection) {
                    metadata("basic_command_code", allowDownload = allowDownload)
                } else {
                    cachedMetadata("basic_command_code")
                }
                val kr = names.copy(
                    items = names.items + items.mapNotNull { (id, row) ->
                        row.name?.takeIf { it.isNotBlank() }?.let { id to it }
                    }.toMap(),
                    servants = names.servants + servants.mapValues { it.value.name ?: "#${it.key}" },
                    equips = names.equips + equips.mapValues { it.value.name ?: "#${it.key}" },
                    itemIcons = names.itemIcons + items.mapNotNull { (id, row) -> row.icon?.let { id to it } }.toMap(),
                    servantData = servants, equipData = equips, mysticData = mystics, itemData = items,
                    svtData = svtCards, commandCodeData = commandCodes,
                )
                val allSvtIds = required["basic_servant"].orEmpty() + required["basic_equip"].orEmpty()
                val need = if (hasJpAccount) {
                    JpNeed.All
                } else {
                    JpNeed(
                        items = required["nice_item"].orEmpty().any { it !in kr.items && it !in kr.itemData },
                        servants = allSvtIds.any { it !in kr.servantData && it !in kr.equipData },
                        equips = allSvtIds.any { it !in kr.servantData && it !in kr.equipData },
                        mystics = required["basic_mystic_code"].orEmpty().any { it !in kr.mysticData },
                    )
                }
                val withJp = withJpLists(kr, need, allowDownload = allowDownload)
                val resolved = if (allowDownload) jpFallback.merge(withJp, required["nice_item"].orEmpty()) else withJp
                val needSvtCards = states.any { state ->
                    state.rows("userPresentBox").orEmpty().any { row ->
                        row.number("giftType") == 1L && row.number("objectId")?.let { id ->
                            id !in resolved.servantData && id !in resolved.equipData
                        } == true
                    }
                }
                val mergedSvtCards = if (needSvtCards) {
                    val krSvtCards = metadata("basic_svt", allowDownload = allowDownload)
                    if (hasJpAccount) {
                        metadata(
                            "basic_svt",
                            server = "JP",
                            allowDownload = allowDownload,
                        ) + krSvtCards
                    } else {
                        krSvtCards
                    }
                } else {
                    if (hasJpAccount) cachedMetadata("basic_svt", "JP") + resolved.svtData else resolved.svtData
                }
                val mergedCommandCodes = if (hasJpAccount) {
                    val jpCommandCodes = if (hasCommandCodeCollection) {
                        metadata("basic_command_code", server = "JP", allowDownload = allowDownload)
                    } else {
                        cachedMetadata("basic_command_code", "JP")
                    }
                    jpCommandCodes + resolved.commandCodeData
                } else {
                    resolved.commandCodeData
                }
                val region = if (hasJpAccount) "JP" else "KR"
                val hasClassBoards = states.any { it.rows("userClassBoardSquare") != null }
                val hasSummons = states.any { it.rows("userGacha") != null || it.rows("userGachaDrawLog") != null }
                val classBoards = if (hasClassBoards) {
                    fetchSummary(
                        list = "nice_class_board",
                        server = region,
                        idOf = ClassBoardSummary::id,
                        decode = { Json.decodeFromString<List<ClassBoardSummary>>(it) },
                        encode = { Json.encodeToString(it) },
                        parseStream = ::summarizeClassBoards,
                        allowDownload = allowDownload,
                    )
                } else {
                    emptyMap()
                }
                val gachas = if (hasSummons) {
                    fetchSummary(
                        list = "nice_gacha",
                        server = region,
                        idOf = GachaSummary::id,
                        decode = { Json.decodeFromString<List<GachaSummary>>(it) },
                        encode = { Json.encodeToString(it) },
                        parseStream = ::summarizeGachas,
                        allowDownload = allowDownload,
                    )
                } else {
                    emptyMap()
                }
                val accountServants = if (hasJpAccount) cachedMetadata("basic_servant", "JP") else servants
                resolved.copy(
                    accountServants = accountServants,
                    svtData = mergedSvtCards,
                    commandCodeData = mergedCommandCodes,
                    classBoards = classBoards,
                    gachas = gachas,
                )
            }
        }
    }

    /**
     * The `nice_war` summary of the account's own [server] (KR or JP), never the other server's (owner, #730). Read from
     * the cache, and refreshed by the Atlas hash only when [allowDownload] and no script runs. [force] (the block's
     * retry) skips the wait between failed attempts. Empty when there is no usable list.
     */
    suspend fun questWars(server: String, allowDownload: Boolean, force: Boolean = false): List<QuestWarSummary> =
        withContext(Dispatchers.IO) {
            if (server != "KR" && server != "JP") return@withContext emptyList()
            mutex.withLock {
                fetchSummary(
                    list = "nice_war",
                    server = server,
                    idOf = QuestWarSummary::id,
                    decode = { Json.decodeFromString<List<QuestWarSummary>>(it) },
                    encode = { Json.encodeToString(it) },
                    parseStream = ::summarizeWars,
                    allowDownload = allowDownload && !isScriptRunning(),
                    ignoreCooldown = force,
                    // A summary cached before parentWarId existed reads every war as parentless: drop it so it is rebuilt.
                    usable = { wars -> wars.all { it.parentWarId != null } },
                ).values.toList()
            }
        }

    /**
     * The `nice_shop` and `nice_event` shop summaries of the account's own [server], with the same rules as [questWars]:
     * own server only, cache first, refreshed by the Atlas hash only when [allowDownload] and no script runs.
     */
    suspend fun shopNames(server: String, allowDownload: Boolean, force: Boolean = false): ShopNames =
        withContext(Dispatchers.IO) {
            if (server != "KR" && server != "JP") return@withContext ShopNames()
            mutex.withLock {
                val allow = allowDownload && !isScriptRunning()
                val shops = fetchSummary(
                    list = "nice_shop",
                    server = server,
                    idOf = ShopSummary::id,
                    decode = { Json.decodeFromString<List<ShopSummary>>(it) },
                    encode = { Json.encodeToString(it) },
                    parseStream = ::summarizeShops,
                    allowDownload = allow,
                    ignoreCooldown = force,
                )
                val events = fetchSummary(
                    list = "nice_event",
                    server = server,
                    idOf = EventShopSummary::id,
                    decode = { Json.decodeFromString<List<EventShopSummary>>(it) },
                    encode = { Json.encodeToString(it) },
                    parseStream = ::summarizeEventShops,
                    allowDownload = allow,
                    ignoreCooldown = force,
                )
                ShopNames(shops.values.toList(), events.values.toList())
            }
        }

    /** JP exports have their own files and budgets. Never feed the merged result back into loaded. */
    private fun withJpLists(
        kr: GameNameMap,
        need: JpNeed,
        includeCards: Boolean = false,
        allowDownload: Boolean = true,
    ): GameNameMap {
        if (!need.any) return kr
        val items = if (need.items) {
            metadata("nice_item", server = "JP", allowDownload = allowDownload).filterKeys {
                it !in
                    kr.items &&
                    it !in kr.itemData
            }
        } else {
            emptyMap()
        }
        val servants = if (need.servants) {
            metadata("basic_servant", server = "JP", allowDownload = allowDownload).filterKeys {
                it !in
                    kr.servants &&
                    it !in kr.servantData
            }
        } else {
            emptyMap()
        }
        val equips = if (need.equips) {
            metadata("basic_equip", server = "JP", allowDownload = allowDownload).filterKeys {
                it !in
                    kr.equips &&
                    it !in kr.equipData
            }
        } else {
            emptyMap()
        }
        val mystics = if (need.mystics) {
            metadata(
                "basic_mystic_code",
                server = "JP",
                allowDownload = allowDownload,
            )
        } else {
            emptyMap()
        }
        fun names(rows: Map<Long, AtlasBasic>) = rows.mapNotNull { (id, row) ->
            row.name?.takeIf { it.isNotBlank() }?.let { id to it }
        }.toMap()
        return kr.copy(
            items = names(items) + kr.items,
            servants = names(servants) + kr.servants,
            equips = names(equips) + kr.equips,
            itemIcons = items.mapNotNull { (id, row) -> row.icon?.let { id to it } }.toMap() + kr.itemIcons,
            itemData = items + kr.itemData,
            servantData = servants + kr.servantData,
            equipData = equips + kr.equipData,
            mysticData = mystics + kr.mysticData,
            svtData = if (includeCards) servants + equips + kr.svtData else kr.svtData,
        )
    }

    private fun cachePrefix(list: String, server: String): String = if (server == "JP") "jp_$list" else list

    private fun cachedMetadata(list: String, server: String = "KR"): Map<Long, AtlasBasic> {
        val cache = cachePrefix(list, server)
        val file = File(directory, "${cache}_details.json")
        val memory = metadataCache[cache]?.takeIf {
            file.isFile && file.lastModified() == it.lastModified &&
                file.length() == it.length
        }?.data
        return memory ?: runCatching {
            val data = Json.decodeFromString<List<AtlasBasic>>(file.readText()).associateBy { it.id }
            if (file.isFile) metadataCache[cache] = CachedMetadata(file.lastModified(), file.length(), data)
            data
        }.getOrDefault(emptyMap())
    }

    private fun metadata(
        list: String,
        required: Set<Long> = emptySet(),
        server: String = "KR",
        allowDownload: Boolean = true,
    ): Map<Long, AtlasBasic> {
        val cache = cachePrefix(list, server)
        val stem = "${cache}_details"
        val cached = cachedMetadata(list, server)
        return fetchStem(
            list = list,
            server = server,
            stem = stem,
            cached = cached,
            allowDownload = allowDownload,
            currentWithoutHash = {
                // Card exports refresh by age, including when an unknown id is absent from Atlas.
                if (server == "KR" && list == "nice_item") required.all { it in cached } else !isStale(stem)
            },
            parseStream = { stream -> parseBasic(stream.bufferedReader(Charsets.UTF_8).readText()) },
            encode = { rows -> Json.encodeToString(rows) },
            idOf = AtlasBasic::id,
            onSaved = { file, map ->
                metadataCache[cache] = CachedMetadata(file.lastModified(), file.length(), map)
            },
        )
    }

    /** Reads and refreshes a compact Atlas summary file without putting it in [metadataCache]. */
    private fun <T> fetchSummary(
        list: String,
        server: String,
        idOf: (T) -> Long,
        decode: (String) -> List<T>,
        encode: (List<T>) -> String,
        parseStream: (InputStream) -> List<T>,
        allowDownload: Boolean = !isScriptRunning(),
        ignoreCooldown: Boolean = false,
        usable: (List<T>) -> Boolean = { true },
    ): Map<Long, T> {
        val stem = "${cachePrefix(list, server)}_summary"
        var rejected = false
        val cached = runCatching {
            val rows = decode(File(directory, "$stem.json").readText())
            rejected = !usable(rows)
            check(!rejected)
            rows.associateBy(idOf)
        }.getOrDefault(emptyMap())
        // A cache the current version cannot use is replaced at once, not after the wait that follows a download. Only
        // when the last attempt is the one that saved that cache: a failed attempt since then keeps the wait.
        val freshAfterUpdate = rejected && run {
            fun stamp(suffix: String) =
                runCatching { File(directory, "$stem.$suffix").readText().trim().toLong() }.getOrNull()
            val attempt = stamp("attempt")
            attempt == null || stamp("fetched")?.let { attempt <= it } == true
        }
        return fetchStem(
            list = list,
            server = server,
            stem = stem,
            cached = cached,
            allowDownload = allowDownload,
            currentWithoutHash = { !isStale(stem) },
            parseStream = parseStream,
            encode = encode,
            idOf = idOf,
            ignoreCooldown = ignoreCooldown || freshAfterUpdate,
        )
    }

    private fun <T> fetchStem(
        list: String,
        server: String,
        stem: String,
        cached: Map<Long, T>,
        allowDownload: Boolean,
        currentWithoutHash: () -> Boolean,
        parseStream: (InputStream) -> List<T>,
        encode: (List<T>) -> String,
        idOf: (T) -> Long,
        onSaved: (File, Map<Long, T>) -> Unit = { _, _ -> },
        ignoreCooldown: Boolean = false,
    ): Map<Long, T> {
        if (!allowDownload) return cached
        val regionHash = versions.current()?.get(server)
        val current = if (regionHash != null) {
            cached.isNotEmpty() && readHashFile(File(directory, "$stem.hash")) == regionHash
        } else {
            currentWithoutHash()
        }
        if (cached.isNotEmpty() && current) return cached
        val cooldownMs = if (regionHash != null) HOUR_MS else DAY_MS
        return runCatching {
            if (!canAttempt(stem, if (ignoreCooldown) 0L else cooldownMs)) return cached
            val parsed = downloadAndParse("https://api.atlasacademy.io/export/$server/$list.json", parseStream)
            check(parsed.isNotEmpty())
            saveStem(stem, parsed, encode(parsed), regionHash, idOf, onSaved)
        }.getOrDefault(cached)
    }

    private fun <T> downloadAndParse(address: String, parseStream: (InputStream) -> List<T>): List<T> =
        if (download === DEFAULT_DOWNLOAD) {
            downloadPublicStream(address, parseStream)
        } else {
            download(address).byteInputStream().use(parseStream)
        }

    private fun saveMetadata(list: String, rows: List<AtlasBasic>, regionHash: String?): Map<Long, AtlasBasic> =
        saveStem(
            stem = "${list}_details",
            rows = rows,
            encoded = Json.encodeToString(rows),
            regionHash = regionHash,
            idOf = AtlasBasic::id,
            onSaved = { file, map ->
                metadataCache[list] = CachedMetadata(file.lastModified(), file.length(), map)
            },
        )

    private fun <T> saveStem(
        stem: String,
        rows: List<T>,
        encoded: String,
        regionHash: String?,
        idOf: (T) -> Long,
        onSaved: (File, Map<Long, T>) -> Unit = { _, _ -> },
    ): Map<Long, T> {
        val file = File(directory, "$stem.json")
        writeCaptureFile(file, encoded)
        if (regionHash != null) writeCaptureFile(File(directory, "$stem.hash"), regionHash)
        File(directory, "$stem.attempt").writeText(now().toString())
        File(directory, "$stem.fetched").writeText(now().toString())
        val map = rows.associateBy(idOf)
        onSaved(file, map)
        return map
    }

    private fun namesHashFile(list: String): File = File(directory, "$list.json.hash")

    private fun readNamesHash(list: String): String? = readHashFile(namesHashFile(list))

    private fun readHashFile(file: File): String? = runCatching {
        file.readText().trim().takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun isStale(stem: String): Boolean {
        val fetched = runCatching { File(directory, "$stem.fetched").readText().toLong() }.getOrNull() ?: return true
        return now() - fetched >= METADATA_MAX_AGE_MS
    }

    private fun read(list: String): Map<Long, String> = runCatching {
        Json.parseToJsonElement(File(directory, "$list.json").readText()).jsonObject.mapNotNull { (id, name) ->
            id.toLongOrNull()?.let { key -> (name as? JsonPrimitive)?.contentOrNull?.let { key to it } }
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun canAttempt(list: String, cooldownMs: Long = DAY_MS): Boolean {
        val attempt = File(directory, "$list.attempt")
        val last = runCatching { attempt.readText().toLong() }.getOrNull()
        if (last != null && now() - last < cooldownMs) return false
        directory.mkdirs()
        attempt.writeText(now().toString())
        return true
    }

    private fun saveIcons(body: String): Map<Long, String> {
        val icons = parseIcons(body)
        writeCaptureFile(
            File(directory, "item_icons.json"),
            JsonObject(icons.mapKeys { it.key.toString() }.mapValues { JsonPrimitive(it.value) }).toString(),
        )
        return icons
    }

    private fun refresh(
        list: String,
        cache: Map<Long, String>,
        ids: List<Long>,
        allowDownload: Boolean = true,
        onIcons: (Map<Long, String>) -> Unit = {
        },
    ): Map<Long, String> {
        if (!allowDownload) return cache
        val regionHash = versions.current()?.get("KR")
        val current = if (regionHash != null) {
            File(directory, "$list.json").isFile && cache.isNotEmpty() && readNamesHash(list) == regionHash
        } else {
            cache.isNotEmpty() && ids.all { it in cache }
        }
        if (current) return cache
        val cooldownMs = if (regionHash != null) HOUR_MS else DAY_MS
        return runCatching {
            if (!canAttempt(list, cooldownMs)) return cache
            File(directory, "${list}_details.attempt").writeText(now().toString())
            // A names fetch also satisfies the icon attempt, even if that fetch fails.
            if (list == "nice_item") {
                File(directory, "item_icons.attempt").writeText(now().toString())
            }
            val body = download("https://api.atlasacademy.io/export/KR/$list.json")
            val basic = parseBasic(body)
            val names = basic.mapNotNull { row -> row.name?.takeIf { it.isNotBlank() }?.let { row.id to it } }.toMap()
            check(names.isNotEmpty())
            if (list == "nice_item") onIcons(saveIcons(body))
            saveMetadata(list, basic, regionHash)
            val target = File(directory, "$list.json")
            val tmp = File(directory, "$list.tmp")
            try {
                tmp.writeText(
                    JsonObject(
                        names.mapKeys {
                            it.key.toString()
                        }.mapValues { JsonPrimitive(it.value) },
                    ).toString(),
                )
                check(tmp.renameTo(target) || (target.delete() && tmp.renameTo(target)))
            } finally {
                tmp.delete()
            }
            if (regionHash != null) {
                writeCaptureFile(namesHashFile(list), regionHash)
            }
            names
        }.getOrDefault(cache)
    }

    companion object {
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 86_400_000L
        private const val METADATA_MAX_AGE_MS = 7 * DAY_MS

        internal fun parseBasic(body: String): List<AtlasBasic> =
            (Json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val id = row.number("id") ?: return@mapNotNull null
                val image =
                    row.text("face") ?: row.text("icon")
                        ?: (row["item"] as? JsonObject)?.let { it.text("male") ?: it.text("female") }
                AtlasBasic(
                    id,
                    row.text("name"),
                    row.text("type"),
                    row.text("className"),
                    row.number("rarity"),
                    row.number("collectionNo"),
                    image?.takeIf(IconFileStore::isPublicIcon),
                )
            }

        internal fun parseNames(body: String): Map<Long, String> =
            (Json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val id = (row["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                val name =
                    (row["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                id to name
            }.toMap()

        /** Restrict image requests to Atlas's public HTTPS asset host. */
        internal fun parseIcons(body: String): Map<Long, String> =
            (Json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val id = (row["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                val icon = (row["icon"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                if (IconFileStore.isPublicIcon(icon)) id to icon else null
            }.toMap()

        private val streamJson = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        internal fun summarizeClassBoards(body: String): List<ClassBoardSummary> =
            body.byteInputStream().use(::summarizeClassBoards)

        @OptIn(ExperimentalSerializationApi::class)
        internal fun summarizeClassBoards(stream: InputStream): List<ClassBoardSummary> =
            streamJson.decodeToSequence<RawClassBoard>(stream, DecodeSequenceMode.ARRAY_WRAPPED)
                .mapNotNull { raw ->
                    val id = raw.id ?: return@mapNotNull null
                    val squareIds = linkedSetOf<Long>()
                    val lockIds = linkedSetOf<Long>()
                    for (sq in raw.squares) {
                        if ("blank" in sq.flags) continue
                        val sqId = sq.id ?: continue
                        if (sq.lock is JsonObject) {
                            lockIds.add(sqId)
                        } else {
                            squareIds.add(sqId)
                        }
                    }
                    ClassBoardSummary(
                        id = id,
                        name = raw.name?.takeIf { it.isNotBlank() } ?: "#$id",
                        icon = raw.icon?.takeIf(IconFileStore::isPublicIcon),
                        squareTotal = squareIds.size,
                        lockTotal = lockIds.size,
                        squareIds = squareIds,
                        lockIds = lockIds,
                    )
                }
                .toList()

        internal fun summarizeGachas(body: String): List<GachaSummary> = body.byteInputStream().use(::summarizeGachas)

        @OptIn(ExperimentalSerializationApi::class)
        internal fun summarizeGachas(stream: InputStream): List<GachaSummary> =
            streamJson.decodeToSequence<RawGacha>(stream, DecodeSequenceMode.ARRAY_WRAPPED)
                .mapNotNull { raw ->
                    val id = raw.id ?: return@mapNotNull null
                    GachaSummary(
                        id = id,
                        name = raw.name?.takeIf { it.isNotBlank() } ?: "#$id",
                        type = raw.type,
                        openedAt = raw.openedAt,
                        closedAt = raw.closedAt,
                    )
                }
                .toList()

        internal fun summarizeWars(body: String): List<QuestWarSummary> = body.byteInputStream().use(::summarizeWars)

        /**
         * The export is over 20 MB of text (KR 21 MiB, JP 24 MiB), so one war at a time is decoded and only the fields of
         * [QuestWarSummary] are kept; phases, gifts, scripts and the rest are skipped by the decoder without a tree.
         */
        @OptIn(ExperimentalSerializationApi::class)
        internal fun summarizeWars(stream: InputStream): List<QuestWarSummary> {
            val wars = streamJson.decodeToSequence<RawWar>(stream, DecodeSequenceMode.ARRAY_WRAPPED)
                .mapNotNull { raw ->
                    val id = raw.id ?: return@mapNotNull null
                    val seen = HashSet<Long>()
                    val quests = raw.spots.flatMap { spot ->
                        spot.quests.mapNotNull { quest ->
                            val questId = quest.id?.takeIf { seen.add(it) } ?: return@mapNotNull null
                            QuestNameSummary(
                                id = questId,
                                name = quest.name?.takeIf { it.isNotBlank() },
                                spot = (quest.spotName ?: spot.name)?.takeIf { it.isNotBlank() },
                                type = quest.type,
                                lv = quest.recommendLv?.takeIf { it.isNotBlank() },
                                raid = "raid" in quest.flags,
                                noBattle = "noBattle" in quest.flags,
                            )
                        }
                    }
                    QuestWarSummary(
                        id = id,
                        name = raw.name?.takeIf { it.isNotBlank() },
                        longName = raw.longName?.replace('\n', ' ')?.takeIf { it.isNotBlank() },
                        eventId = raw.eventId,
                        eventName = raw.eventName?.takeIf { it.isNotBlank() },
                        parentWarId = raw.parentWarId,
                        quests = quests,
                    )
                }
                .toList()
            // A list without a single quest is not a usable export; the old summary stays.
            check(wars.any { it.quests.isNotEmpty() })
            return wars
        }

        /** Atlas event names put their subtitle on a second line, often with a space before the break. */
        private val LINE_BREAK = Regex("""\s*\n\s*""")

        private fun RawShop.summary(): ShopSummary? {
            val shopId = id ?: return null
            val item = cost?.item
            return ShopSummary(
                id = shopId,
                name = name?.takeIf { it.isNotBlank() },
                costItem = item?.id ?: 0,
                costName = item?.name?.takeIf { it.isNotBlank() },
                cost = cost?.amount ?: 0,
                limit = limitNum,
                openedAt = openedAt,
                closedAt = closedAt,
            )
        }

        internal fun summarizeShops(body: String): List<ShopSummary> = body.byteInputStream().use(::summarizeShops)

        /** `nice_shop` is 4.5-6.5 MiB of text; decoded one shop at a time, keeping only [ShopSummary]'s fields. */
        @OptIn(ExperimentalSerializationApi::class)
        internal fun summarizeShops(stream: InputStream): List<ShopSummary> =
            streamJson.decodeToSequence<RawShop>(stream, DecodeSequenceMode.ARRAY_WRAPPED).mapNotNull {
                it.summary()
            }.toList()
                .also { check(it.isNotEmpty()) }

        internal fun summarizeEventShops(body: String): List<EventShopSummary> =
            body.byteInputStream().use(::summarizeEventShops)

        /**
         * `nice_event` is 35-41 MiB of text (missions, rewards, lotteries and more); decoded one event at a time, keeping
         * only the events that have a shop and only [EventShopSummary]'s fields.
         */
        @OptIn(ExperimentalSerializationApi::class)
        internal fun summarizeEventShops(stream: InputStream): List<EventShopSummary> =
            streamJson.decodeToSequence<RawEvent>(stream, DecodeSequenceMode.ARRAY_WRAPPED).mapNotNull { raw ->
                val id = raw.id ?: return@mapNotNull null
                val shops = raw.shop.mapNotNull { it.summary() }
                if (shops.isEmpty()) return@mapNotNull null
                EventShopSummary(
                    id,
                    raw.name?.replace(LINE_BREAK, " ")?.takeIf {
                        it.isNotBlank()
                    },
                    raw.startedAt,
                    raw.endedAt,
                    shops,
                )
            }.toList().also { check(it.isNotEmpty()) }
    }
}

@Serializable
private data class RawCostItem(val id: Long? = null, val name: String? = null)

@Serializable
private data class RawCost(val item: RawCostItem? = null, val amount: Long = 0)

@Serializable
private data class RawShop(
    val id: Long? = null,
    val name: String? = null,
    val cost: RawCost? = null,
    val limitNum: Long = 0,
    val openedAt: Long = 0,
    val closedAt: Long = 0,
)

@Serializable
private data class RawEvent(
    val id: Long? = null,
    val name: String? = null,
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val shop: List<RawShop> = emptyList(),
)

@Serializable
private data class RawQuest(
    val id: Long? = null,
    val name: String? = null,
    val type: String? = null,
    val flags: List<String> = emptyList(),
    val recommendLv: String? = null,
    val spotName: String? = null,
)

@Serializable
private data class RawSpot(val name: String? = null, val quests: List<RawQuest> = emptyList())

@Serializable
private data class RawWar(
    val id: Long? = null,
    val name: String? = null,
    val longName: String? = null,
    val eventId: Long = 0,
    val eventName: String? = null,
    val parentWarId: Long = 0,
    val spots: List<RawSpot> = emptyList(),
)

@Serializable
private data class RawClassBoardSquare(
    val id: Long? = null,
    val flags: List<String> = emptyList(),
    val lock: JsonElement? = null,
)

@Serializable
private data class RawClassBoard(
    val id: Long? = null,
    val name: String? = null,
    val icon: String? = null,
    val squares: List<RawClassBoardSquare> = emptyList(),
)

@Serializable
private data class RawGacha(
    val id: Long? = null,
    val name: String? = null,
    val type: String? = null,
    val openedAt: Long? = null,
    val closedAt: Long? = null,
)

private val DEFAULT_DOWNLOAD: (String) -> String = ::downloadPublicList

private fun downloadPublicList(address: String): String =
    downloadPublicStream(address) { it.bufferedReader(Charsets.UTF_8).readText() }

private fun <T> downloadPublicStream(address: String, parse: (InputStream) -> T): T {
    val connection = URL(address).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = false
        // Asked for explicitly, as the weekly route and event downloads do: nice_war is 21-24 MiB plain and 1.3-1.5 MB gzip.
        connection.setRequestProperty("Accept-Encoding", "gzip")
        check(connection.responseCode == 200)
        decodedBody(connection.inputStream, connection.contentEncoding).buffered().use(parse)
    } finally {
        connection.disconnect()
    }
}

/** Once a request sets Accept-Encoding itself, HttpURLConnection no longer unzips the body, so a gzip body is unzipped here. */
internal fun decodedBody(stream: InputStream, contentEncoding: String?): InputStream =
    if (contentEncoding.equals("gzip", ignoreCase = true)) GZIPInputStream(stream) else stream
