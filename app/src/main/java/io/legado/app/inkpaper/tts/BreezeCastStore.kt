package io.legado.app.inkpaper.tts

import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import io.legado.app.utils.GSON
import splitties.init.appCtx
import java.io.File
import java.security.MessageDigest

data class CharacterCastEntry(
    val name: String,
    val aliases: List<String> = emptyList(),
    val gender: String = "U",
    val ageGroup: String = "adult",
    val persona: String = "",
    val voiceId: String = "",
    val voiceName: String = "",
    val lockedByUser: Boolean = false,
    val lineCount: Int = 0,
    val lastSeenChapterIndex: Int = -1,
)

data class AiCharacterHint(
    val name: String,
    val gender: String = "U",
    val ageGroup: String = "adult",
    val persona: String = "",
    val preferredVoiceId: String = "",
)

data class ResolvedVoice(
    val voiceId: String,
    val voiceName: String,
    val speakerDisplay: String,
)

class BreezeCastStore(
    private val storeDirProvider: () -> File,
    private val profileProvider: () -> String,
) {
    constructor(storeDirProvider: () -> File) : this(storeDirProvider, { "" })
    private val lock = Any()

    @Volatile
    private var cachedCatalog: List<BreezeVoiceProfile>? = null

    @Volatile
    private var cachedCatalogProfile: String? = null

    private val bookCastCache = HashMap<String, MutableList<CharacterCastEntry>>()

    private fun dir(): File {
        val folder = storeDirProvider()
        if (!folder.isDirectory) folder.mkdirs()
        return folder
    }

    /** Effective backend profile: empty for legacy/cloud, otherwise e.g. `local_studio`. */
    private fun currentProfile(): String {
        val profile = profileProvider().trim()
        return if (profile == CLOUD_PROFILE_ID) "" else profile
    }

    private fun profileSuffix(profile: String): String {
        return if (profile.isEmpty()) "" else "_$profile"
    }

    private fun catalogFile(profile: String): File {
        return File(dir(), "voices_catalog${profileSuffix(profile)}.json")
    }

    private fun bookCastFile(bookUrl: String, profile: String): File {
        val hash = MessageDigest.getInstance("MD5")
            .digest(bookUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir(), "book_${hash}${profileSuffix(profile)}.json")
    }

    private fun bookCastCacheKey(bookUrl: String, profile: String): String {
        return "$profile\u0000$bookUrl"
    }

    fun getVoiceCatalog(): List<BreezeVoiceProfile> = synchronized(lock) {
        val profile = currentProfile()
        if (cachedCatalogProfile == profile) {
            cachedCatalog?.let { return it }
        }
        val file = catalogFile(profile)
        val parsed = if (!file.isFile || file.length() == 0L) {
            emptyList()
        } else {
            runCatching {
                val type = object : TypeToken<List<BreezeVoiceProfile>>() {}.type
                GSON.fromJson<List<BreezeVoiceProfile>>(file.readText(Charsets.UTF_8), type).orEmpty()
            }.getOrDefault(emptyList())
        }
        cachedCatalog = parsed
        cachedCatalogProfile = profile
        parsed
    }

    fun saveVoiceCatalog(voices: List<BreezeVoiceProfile>) = synchronized(lock) {
        val profile = currentProfile()
        cachedCatalog = voices
        cachedCatalogProfile = profile
        runCatching {
            catalogFile(profile).writeText(GSON.toJson(voices), Charsets.UTF_8)
        }
    }

    fun findVoiceName(voiceId: String): String {
        if (voiceId.isBlank()) return ""
        return getVoiceCatalog().firstOrNull { it.voiceId == voiceId }?.name
            ?: voiceId.take(12)
    }

    fun getBookCast(bookUrl: String): List<CharacterCastEntry> = synchronized(lock) {
        loadBookCastLocked(bookUrl).sortedByDescending { it.lineCount }
    }

    private fun loadBookCastLocked(bookUrl: String): MutableList<CharacterCastEntry> {
        val profile = currentProfile()
        val cacheKey = bookCastCacheKey(bookUrl, profile)
        bookCastCache[cacheKey]?.let { return it }
        val file = bookCastFile(bookUrl, profile)
        val loaded = if (file.isFile && file.length() > 0L) {
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                val element = JsonParser.parseString(raw)
                if (!element.isJsonArray) mutableListOf()
                else {
                    val type = object : TypeToken<List<CharacterCastEntry>>() {}.type
                    GSON.fromJson<List<CharacterCastEntry>>(element, type)?.toMutableList() ?: mutableListOf()
                }
            }.getOrElse { mutableListOf() }
        } else {
            mutableListOf()
        }
        bookCastCache[cacheKey] = loaded
        return loaded
    }

    private fun saveBookCastLocked(bookUrl: String, entries: List<CharacterCastEntry>) {
        runCatching {
            bookCastFile(bookUrl, currentProfile()).writeText(GSON.toJson(entries), Charsets.UTF_8)
        }
    }

    /** Serialise the locally persisted cast for the given book (used for Studio sync). */
    fun exportBookCastJson(bookUrl: String): String = synchronized(lock) {
        GSON.toJson(loadBookCastLocked(bookUrl))
    }

    /**
     * Merge a remote (Studio) cast into the local one by name/alias.
     *
     * User locks are protected: a lock pointing at a voice that is not part of the
     * current catalog (`validVoiceIds`) is downgraded and re-picked locally instead
     * of being kept broken or throwing.
     */
    fun mergeRemoteCast(
        bookUrl: String,
        remoteEntries: List<CharacterCastEntry>,
        validVoiceIds: Set<String> = getVoiceCatalog().map { it.voiceId }.toSet(),
        defaultNarratorId: String = "",
        defaultMaleId: String = "",
        defaultFemaleId: String = "",
        defaultElderId: String = "",
    ): List<CharacterCastEntry> = synchronized(lock) {
        val entries = loadBookCastLocked(bookUrl)
        val catalog = getVoiceCatalog()
        for (raw in remoteEntries) {
            val cleanName = raw.name.trim()
            if (cleanName.isEmpty()) continue
            val incoming = raw.copy(
                name = cleanName,
                aliases = raw.aliases.map { it.trim() }
                    .filter { it.isNotEmpty() && it != cleanName }
                    .distinct(),
            )
            val index = findCastIndex(entries, incoming)
            if (index < 0) {
                entries.add(incoming)
            } else {
                entries[index] = mergeCastPair(entries[index], incoming, validVoiceIds)
            }
        }
        for (i in entries.indices) {
            entries[i] = sanitizeMergedVoice(
                entry = entries[i],
                catalog = catalog,
                usedEntries = entries,
                validVoiceIds = validVoiceIds,
                defaultNarratorId = defaultNarratorId,
                defaultMaleId = defaultMaleId,
                defaultFemaleId = defaultFemaleId,
                defaultElderId = defaultElderId,
            )
        }
        saveBookCastLocked(bookUrl, entries)
        entries.toList()
    }

    private fun entryNames(entry: CharacterCastEntry): Set<String> {
        return buildSet {
            if (entry.name.isNotBlank()) add(entry.name)
            for (alias in entry.aliases) {
                if (alias.isNotBlank()) add(alias)
            }
        }
    }

    private fun findCastIndex(
        entries: List<CharacterCastEntry>,
        candidate: CharacterCastEntry,
    ): Int {
        val candidateNames = entryNames(candidate)
        return entries.indexOfFirst { entry ->
            entry.name == candidate.name || candidateNames.any { it in entryNames(entry) }
        }
    }

    private fun mergeAliases(
        current: CharacterCastEntry,
        incoming: CharacterCastEntry,
    ): List<String> {
        val merged = LinkedHashSet<String>()
        for (raw in current.aliases + incoming.name + incoming.aliases) {
            val clean = raw.trim()
            if (clean.isNotEmpty() && clean != current.name) merged.add(clean)
        }
        return merged.toList()
    }

    private fun isKnownVoice(voiceId: String, validVoiceIds: Set<String>): Boolean {
        return validVoiceIds.isEmpty() || voiceId in validVoiceIds
    }

    private fun mergeCastPair(
        current: CharacterCastEntry,
        incoming: CharacterCastEntry,
        validVoiceIds: Set<String>,
    ): CharacterCastEntry {
        val incomingLockUsable = incoming.lockedByUser && isKnownVoice(incoming.voiceId, validVoiceIds)
        val incomingVoiceUsable = incoming.voiceId.isNotBlank() &&
            isKnownVoice(incoming.voiceId, validVoiceIds)
        val lockedByUser = incoming.lockedByUser || current.lockedByUser
        val voiceId: String
        val voiceName: String
        when {
            incomingLockUsable -> {
                voiceId = incoming.voiceId
                voiceName = incoming.voiceName
            }
            current.lockedByUser -> {
                voiceId = current.voiceId
                voiceName = current.voiceName
            }
            incomingVoiceUsable -> {
                voiceId = incoming.voiceId
                voiceName = incoming.voiceName
            }
            else -> {
                voiceId = current.voiceId
                voiceName = current.voiceName
            }
        }
        return current.copy(
            gender = if (incoming.gender.isBlank() || incoming.gender == "U") current.gender else incoming.gender,
            ageGroup = if (incoming.ageGroup.isBlank() || incoming.ageGroup == "adult") current.ageGroup else incoming.ageGroup,
            persona = incoming.persona.ifBlank { current.persona },
            voiceId = voiceId,
            voiceName = voiceName,
            lockedByUser = lockedByUser,
            lineCount = maxOf(current.lineCount, incoming.lineCount),
            lastSeenChapterIndex = maxOf(current.lastSeenChapterIndex, incoming.lastSeenChapterIndex),
            aliases = mergeAliases(current, incoming),
        )
    }

    private fun sanitizeMergedVoice(
        entry: CharacterCastEntry,
        catalog: List<BreezeVoiceProfile>,
        usedEntries: List<CharacterCastEntry>,
        validVoiceIds: Set<String>,
        defaultNarratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
    ): CharacterCastEntry {
        if (!isKnownVoice(entry.voiceId, validVoiceIds)) {
            if (entry.lockedByUser) {
                val unlocked = entry.copy(lockedByUser = false, voiceId = "", voiceName = "")
                return rePickMergedVoice(
                    entry = unlocked,
                    catalog = catalog,
                    usedEntries = usedEntries,
                    defaultNarratorId = defaultNarratorId,
                    defaultMaleId = defaultMaleId,
                    defaultFemaleId = defaultFemaleId,
                    defaultElderId = defaultElderId,
                )
            }
            return entry.copy(voiceId = "", voiceName = "")
        }
        val catalogName = catalog.firstOrNull { it.voiceId == entry.voiceId }?.name
        return if (!catalogName.isNullOrBlank()) entry.copy(voiceName = catalogName) else entry
    }

    private fun rePickMergedVoice(
        entry: CharacterCastEntry,
        catalog: List<BreezeVoiceProfile>,
        usedEntries: List<CharacterCastEntry>,
        defaultNarratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
    ): CharacterCastEntry {
        if (catalog.isEmpty()) {
            return entry.copy(voiceId = "", voiceName = "")
        }
        val voiceId = pickVoiceFromCatalog(
            catalog = catalog,
            usedEntries = usedEntries,
            gender = entry.gender,
            ageGroup = entry.ageGroup,
            narratorId = defaultNarratorId,
            defaultMaleId = defaultMaleId,
            defaultFemaleId = defaultFemaleId,
            defaultElderId = defaultElderId,
            persona = entry.persona,
        )
        return entry.copy(voiceId = voiceId, voiceName = nameForVoice(catalog, voiceId))
    }

    private fun nameForVoice(catalog: List<BreezeVoiceProfile>, voiceId: String): String {
        if (voiceId.isBlank()) return ""
        return catalog.firstOrNull { it.voiceId == voiceId }?.name ?: voiceId.take(12)
    }

    fun resolveVoiceForSegment(
        bookUrl: String,
        segment: DramaSpeechSegment,
        defaultNarratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
        persistNewCharacter: Boolean = true,
        chapterIndex: Int = -1,
    ): ResolvedVoice = synchronized(lock) {
        val catalog = getVoiceCatalog()
        val fallbackVoiceId = defaultNarratorId.ifBlank {
            catalog.firstOrNull()?.voiceId.orEmpty()
        }

        if (!segment.isDialogue || segment.speaker == NARRATOR_SPEAKER) {
            return ResolvedVoice(
                voiceId = fallbackVoiceId,
                voiceName = findVoiceName(fallbackVoiceId),
                speakerDisplay = NARRATOR_SPEAKER,
            )
        }

        val entries = loadBookCastLocked(bookUrl)
        val cleanName = sanitizeCharacterName(segment.speaker)

        if (cleanName != null && persistNewCharacter) {
            val existingIdx = entries.indexOfFirst { entry ->
                entry.name == cleanName || entry.aliases.contains(cleanName)
            }
            if (existingIdx >= 0) {
                val existing = entries[existingIdx]
                val validVoiceId = existing.voiceId.takeIf { id ->
                    id.isNotBlank() && (catalog.isEmpty() || catalog.any { it.voiceId == id })
                } ?: pickVoiceFromCatalog(
                    catalog = catalog,
                    usedEntries = entries,
                    gender = existing.gender.ifBlank { segment.genderHint },
                    ageGroup = existing.ageGroup.ifBlank { segment.ageHint },
                    narratorId = fallbackVoiceId,
                    defaultMaleId = defaultMaleId,
                    defaultFemaleId = defaultFemaleId,
                    defaultElderId = defaultElderId,
                )
                val updated = existing.copy(
                    voiceId = validVoiceId,
                    voiceName = findVoiceName(validVoiceId),
                    lineCount = existing.lineCount + 1,
                    lastSeenChapterIndex = if (chapterIndex >= 0) {
                        maxOf(existing.lastSeenChapterIndex, chapterIndex)
                    } else {
                        existing.lastSeenChapterIndex
                    },
                )
                entries[existingIdx] = updated
                if (updated.lineCount == 1 ||
                    updated.lineCount % 5 == 0 ||
                    existing.voiceId != validVoiceId ||
                    existing.lastSeenChapterIndex != updated.lastSeenChapterIndex
                ) {
                    saveBookCastLocked(bookUrl, entries)
                }
                return ResolvedVoice(
                    voiceId = updated.voiceId,
                    voiceName = updated.voiceName,
                    speakerDisplay = updated.name,
                )
            }

            val chosenId = pickVoiceFromCatalog(
                catalog = catalog,
                usedEntries = entries,
                gender = segment.genderHint,
                ageGroup = segment.ageHint,
                narratorId = fallbackVoiceId,
                defaultMaleId = defaultMaleId,
                defaultFemaleId = defaultFemaleId,
                defaultElderId = defaultElderId,
            )
            val created = CharacterCastEntry(
                name = cleanName,
                gender = segment.genderHint,
                ageGroup = segment.ageHint,
                voiceId = chosenId,
                voiceName = findVoiceName(chosenId),
                lineCount = 1,
                lastSeenChapterIndex = chapterIndex,
            )
            entries.add(created)
            saveBookCastLocked(bookUrl, entries)
            return ResolvedVoice(
                voiceId = chosenId,
                voiceName = created.voiceName,
                speakerDisplay = cleanName,
            )
        }

        if (cleanName != null && !persistNewCharacter) {
            val existing = entries.firstOrNull { it.name == cleanName || it.aliases.contains(cleanName) }
            if (existing != null && existing.voiceId.isNotBlank()) {
                return ResolvedVoice(
                    voiceId = existing.voiceId,
                    voiceName = findVoiceName(existing.voiceId),
                    speakerDisplay = existing.name,
                )
            }
        }

        val genericId = routeGenericVoice(
            catalog = catalog,
            gender = segment.genderHint,
            ageGroup = segment.ageHint,
            narratorId = fallbackVoiceId,
            defaultMaleId = defaultMaleId,
            defaultFemaleId = defaultFemaleId,
            defaultElderId = defaultElderId,
        )
        return ResolvedVoice(
            voiceId = genericId,
            voiceName = findVoiceName(genericId),
            speakerDisplay = segment.speaker.ifBlank { "人物对白" },
        )
    }

    fun assignCharacterVoice(
        bookUrl: String,
        characterName: String,
        voice: BreezeVoiceProfile,
        chapterIndex: Int = -1,
    ) = synchronized(lock) {
        val entries = loadBookCastLocked(bookUrl)
        val idx = entries.indexOfFirst { it.name == characterName || it.aliases.contains(characterName) }
        if (idx >= 0) {
            val old = entries[idx]
            entries[idx] = old.copy(
                voiceId = voice.voiceId,
                voiceName = voice.name,
                lockedByUser = true,
                lastSeenChapterIndex = if (chapterIndex >= 0) {
                    maxOf(old.lastSeenChapterIndex, chapterIndex)
                } else {
                    old.lastSeenChapterIndex
                },
            )
        } else {
            entries.add(
                CharacterCastEntry(
                    name = characterName,
                    gender = voice.gender,
                    ageGroup = voice.ageGroup,
                    voiceId = voice.voiceId,
                    voiceName = voice.name,
                    lockedByUser = true,
                    lineCount = 1,
                    lastSeenChapterIndex = chapterIndex,
                ),
            )
        }
        saveBookCastLocked(bookUrl, entries)
    }

    fun mergeAlias(
        bookUrl: String,
        primaryName: String,
        aliasName: String,
    ): Boolean = synchronized(lock) {
        if (primaryName == aliasName) return false
        val entries = loadBookCastLocked(bookUrl)
        val primaryIdx = entries.indexOfFirst { it.name == primaryName }
        val aliasIdx = entries.indexOfFirst { it.name == aliasName }
        if (primaryIdx < 0 || aliasIdx < 0) return false
        val primary = entries[primaryIdx]
        val alias = entries[aliasIdx]
        val mergedAliases = (primary.aliases + aliasName + alias.aliases)
            .filter { it != primaryName }
            .distinct()
        entries[primaryIdx] = primary.copy(
            aliases = mergedAliases,
            lineCount = primary.lineCount + alias.lineCount,
        )
        entries.removeAt(aliasIdx)
        saveBookCastLocked(bookUrl, entries)
        true
    }

    fun resetUnlockedVoices(
        bookUrl: String,
        narratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
    ) = synchronized(lock) {
        val entries = loadBookCastLocked(bookUrl)
        val catalog = getVoiceCatalog()
        val lockedEntries = entries.filter { it.lockedByUser }.toMutableList()
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry.lockedByUser) continue
            val newId = pickVoiceFromCatalog(
                catalog = catalog,
                usedEntries = lockedEntries,
                gender = entry.gender,
                ageGroup = entry.ageGroup,
                narratorId = narratorId,
                defaultMaleId = defaultMaleId,
                defaultFemaleId = defaultFemaleId,
                defaultElderId = defaultElderId,
            )
            val updated = entry.copy(voiceId = newId, voiceName = findVoiceName(newId))
            entries[i] = updated
            lockedEntries.add(updated)
        }
        saveBookCastLocked(bookUrl, entries)
    }

    fun buildCastingRosterForPrompt(narratorId: String, bookUrl: String = ""): String = synchronized(lock) {
        val catalog = getVoiceCatalog()
        if (catalog.isEmpty()) return ""
        val pool = catalog.filter { it.voiceId != narratorId }.ifEmpty { catalog }
        val sortedPool = pool.sortedWith(
            compareBy<BreezeVoiceProfile>(
                { if (it.voiceType != "default") 0 else 1 },
                { if (!BreezeApiClient.isRegionalDialect(it.name, it.description)) 0 else 1 },
            ),
        )
        val males = sortedPool.filter { it.gender == "M" }
        val maleSelected = (males.filter { it.ageGroup == "elder" }.take(2) +
            males.filter { it.ageGroup != "elder" }.take(8))
            .distinctBy { it.voiceId }
            .take(10)
        val females = sortedPool.filter { it.gender == "F" }
        val femaleSelected = (females.filter { it.ageGroup == "elder" }.take(2) +
            females.filter { it.ageGroup != "elder" }.take(8))
            .distinctBy { it.voiceId }
            .take(10)
        val neutralSelected = sortedPool.filter { it.gender == "U" }.take(2)

        val usedByVoice: Map<String, List<String>> = if (bookUrl.isNotBlank()) {
            loadBookCastLocked(bookUrl)
                .filter { it.voiceId.isNotBlank() }
                .groupBy { it.voiceId }
                .mapValues { (_, entries) -> entries.map { it.name }.distinct() }
        } else {
            emptyMap()
        }

        return (maleSelected + femaleSelected + neutralSelected).joinToString("\n") { v ->
            val genderLabel = when (v.gender) {
                "M" -> "男"
                "F" -> "女"
                else -> "中性"
            }
            val desc = v.description.replace('\n', ' ').take(48)
            val usedNames = usedByVoice[v.voiceId].orEmpty()
            val usedSuffix = if (usedNames.isNotEmpty()) {
                " [已用: ${usedNames.joinToString("、")}]"
            } else {
                ""
            }
            "- ${v.voiceId} | $genderLabel | ${v.name}：$desc$usedSuffix"
        }
    }

    fun upsertAiCharacters(
        bookUrl: String,
        hints: List<AiCharacterHint>,
        narratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
        chapterIndex: Int = -1,
    ) = synchronized(lock) {
        val entries = loadBookCastLocked(bookUrl)
        val catalog = getVoiceCatalog()
        var changed = false
        for (hint in hints) {
            val clean = sanitizeCharacterName(hint.name) ?: continue
            val idx = entries.indexOfFirst { it.name == clean || it.aliases.contains(clean) }
            val validPreferred = hint.preferredVoiceId.takeIf { id ->
                id.isNotBlank() && id != narratorId && catalog.any { v ->
                    v.voiceId == id && (hint.gender == "U" || v.gender == hint.gender)
                }
            }
            if (idx >= 0) {
                val existing = entries[idx]
                val nextGender = when {
                    !existing.lockedByUser &&
                        existing.lineCount <= 2 &&
                        hint.gender in setOf("M", "F") &&
                        hint.gender != existing.gender -> hint.gender
                    existing.gender == "U" && hint.gender != "U" -> hint.gender
                    else -> existing.gender
                }
                val nextAge = if (existing.ageGroup == "adult" && hint.ageGroup != "adult") hint.ageGroup else existing.ageGroup
                val nextPersona = existing.persona.ifBlank { hint.persona }
                val nextLastSeen = if (chapterIndex >= 0) {
                    maxOf(existing.lastSeenChapterIndex, chapterIndex)
                } else {
                    existing.lastSeenChapterIndex
                }
                val currentVoiceProfile = catalog.firstOrNull { it.voiceId == existing.voiceId }
                val currentGenderMismatch = nextGender != "U" &&
                    currentVoiceProfile != null &&
                    currentVoiceProfile.gender != nextGender
                val hasUsableVoice = existing.voiceId.isNotBlank() &&
                    existing.voiceId != narratorId &&
                    (catalog.isEmpty() || currentVoiceProfile != null) &&
                    !currentGenderMismatch
                val nextVoiceId = when {
                    existing.lockedByUser -> existing.voiceId
                    hasUsableVoice -> existing.voiceId
                    else -> validPreferred ?: pickVoiceFromCatalog(
                        catalog = catalog,
                        usedEntries = entries,
                        gender = nextGender,
                        ageGroup = nextAge,
                        narratorId = narratorId,
                        defaultMaleId = defaultMaleId,
                        defaultFemaleId = defaultFemaleId,
                        defaultElderId = defaultElderId,
                        persona = nextPersona,
                    )
                }
                if (nextGender != existing.gender ||
                    nextAge != existing.ageGroup ||
                    nextPersona != existing.persona ||
                    nextVoiceId != existing.voiceId ||
                    nextLastSeen != existing.lastSeenChapterIndex
                ) {
                    entries[idx] = existing.copy(
                        gender = nextGender,
                        ageGroup = nextAge,
                        persona = nextPersona,
                        voiceId = nextVoiceId,
                        voiceName = findVoiceName(nextVoiceId),
                        lastSeenChapterIndex = nextLastSeen,
                    )
                    changed = true
                }
            } else {
                val voiceId = validPreferred ?: pickVoiceFromCatalog(
                    catalog = catalog,
                    usedEntries = entries,
                    gender = hint.gender,
                    ageGroup = hint.ageGroup,
                    narratorId = narratorId,
                    defaultMaleId = defaultMaleId,
                    defaultFemaleId = defaultFemaleId,
                    defaultElderId = defaultElderId,
                    persona = hint.persona,
                )
                entries.add(
                    CharacterCastEntry(
                        name = clean,
                        gender = hint.gender,
                        ageGroup = hint.ageGroup,
                        persona = hint.persona,
                        voiceId = voiceId,
                        voiceName = findVoiceName(voiceId),
                        lastSeenChapterIndex = chapterIndex,
                    ),
                )
                changed = true
            }
        }
        if (changed) saveBookCastLocked(bookUrl, entries)
    }

    private fun routeGenericVoice(
        catalog: List<BreezeVoiceProfile>,
        gender: String,
        ageGroup: String,
        narratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
    ): String {
        if (ageGroup == "elder" && defaultElderId.isNotBlank()) return defaultElderId
        if (gender == "F" && defaultFemaleId.isNotBlank()) return defaultFemaleId
        if (gender == "M" && defaultMaleId.isNotBlank()) return defaultMaleId
        val nonNarrator = catalog.firstOrNull { it.voiceId != narratorId }?.voiceId
        return defaultMaleId.ifBlank { defaultFemaleId }.ifBlank { nonNarrator.orEmpty() }.ifBlank { narratorId }
    }

    private fun pickVoiceFromCatalog(
        catalog: List<BreezeVoiceProfile>,
        usedEntries: List<CharacterCastEntry>,
        gender: String,
        ageGroup: String,
        narratorId: String,
        defaultMaleId: String,
        defaultFemaleId: String,
        defaultElderId: String,
        persona: String = "",
    ): String {
        if (catalog.isEmpty()) {
            return routeGenericVoice(catalog, gender, ageGroup, narratorId, defaultMaleId, defaultFemaleId, defaultElderId)
        }
        val usageCounts = usedEntries.groupingBy { it.voiceId }.eachCount()
        val nonNarratorPool = catalog.filter { it.voiceId != narratorId }.ifEmpty { catalog }

        // Strict gender guard: M never falls back to U/F, F never falls back to U/M unless pool is empty.
        val genderPool = when (gender) {
            "M" -> nonNarratorPool.filter { it.gender == "M" }.ifEmpty { nonNarratorPool }
            "F" -> nonNarratorPool.filter { it.gender == "F" }.ifEmpty { nonNarratorPool }
            else -> nonNarratorPool.filter { it.gender == "U" }.ifEmpty { nonNarratorPool }
        }

        val personaTraits = listOf(
            listOf("清冷", "冷静", "疏离", "强势", "御姐", "冷峻", "高冷"),
            listOf("温柔", "亲切", "暖", "柔和", "关怀", "邻家"),
            listOf("活泼", "机灵", "俏皮", "甜", "少女", "迷糊", "奶气", "元气"),
            listOf("沉稳", "稳重", "低沉", "成熟", "儒雅", "厚实"),
            listOf("苍老", "老者", "长者", "大爷", "老叟", "老爷子"),
            listOf("系统", "机械", "电子", "理性", "客服", "助手"),
        )
        val allowDialect = persona.contains("方言") || persona.contains("口音")

        val best = genderPool.maxByOrNull { voice ->
            var score = 0
            if (voice.voiceType != "default") score += 20
            if (!allowDialect && !BreezeApiClient.isRegionalDialect(voice.name, voice.description)) {
                score += 40
            }
            if (ageGroup == "elder") {
                score += if (voice.ageGroup == "elder") 25 else -10
            } else if (ageGroup == "youth") {
                if (voice.ageGroup == "youth") score += 15
                if (voice.ageGroup == "elder") score -= 25
            } else {
                if (voice.ageGroup == "elder") score -= 20
                if (voice.description.contains("奶气") || voice.description.contains("猫娘")) score -= 18
            }
            val voiceText = "${voice.name} ${voice.description}"
            if (persona.isNotBlank()) {
                for (group in personaTraits) {
                    if (group.any { persona.contains(it) } && group.any { voiceText.contains(it) }) {
                        score += 18
                    }
                }
            }
            score -= (usageCounts[voice.voiceId] ?: 0) * 25
            score
        }
        return best?.voiceId ?: routeGenericVoice(
            catalog, gender, ageGroup, narratorId, defaultMaleId, defaultFemaleId, defaultElderId,
        )
    }

    companion object {
        const val NARRATOR_SPEAKER = "旁白"

        private const val CLOUD_PROFILE_ID = "cloud"

        private val INVALID_SPEAKERS = setOf(
            "旁白", "叙述", "叙述者", "作者", "未知", "匿名", "众人", "大家", "有人", "某人",
            "两人", "二人", "众人齐声", "他", "她", "它", "我", "你", "他们", "她们", "男人",
            "女人", "男子", "女子", "少年", "少女", "老者", "老人", "孩童", "青年", "大汉",
            "壮汉", "妇人", "路人", "声音", "男声", "女声", "心声", "人物对白", "对白",
        )

        private val SPEECH_VERB_SUFFIXES = listOf(
            "说道", "笑道", "怒道", "叹道", "喝道", "问道", "答道", "冷笑", "开口", "低语", "喃喃",
            "回道", "回答", "反问", "追问", "轻语", "冷哼", "沉吟",
        )

        private val NON_NAME_FRAGMENTS = listOf(
            "的", "用", "着", "了", "把", "被", "在", "从", "向", "对",
            "口音", "语气", "神色", "表情", "声音", "电视", "广播", "手机", "内心", "心里",
        )

        fun sanitizeCharacterName(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim()
                .trim('"', '“', '”', '「', '」', '『', '』', '：', ':', '，', ',', '。', ' ', '\t', '(', ')', '（', '）')
            if (cleaned.length !in 1..5) return null
            if (cleaned in INVALID_SPEAKERS) return null
            if (SPEECH_VERB_SUFFIXES.any { cleaned.endsWith(it) }) return null
            if (NON_NAME_FRAGMENTS.any { cleaned.contains(it) }) return null
            if (cleaned.all { it.isDigit() || !it.isLetter() }) return null
            return cleaned
        }

        val instance: BreezeCastStore by lazy {
            BreezeCastStore(
                storeDirProvider = { File(appCtx.filesDir, "breeze_cast") },
                profileProvider = { BreezeTtsConfig.backendMode.id },
            )
        }
    }
}
