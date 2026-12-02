package io.legado.app.inkpaper.tts

import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import io.legado.app.utils.GSON
import splitties.init.appCtx
import java.io.File
import java.security.MessageDigest

data class CharacterCastEntry(
    val name: String = "",
    val aliases: List<String> = emptyList(),
    val gender: String = "U",
    val ageGroup: String = "adult",
    val persona: String = "",
    val voiceId: String = "",
    val voiceName: String = "",
    val lockedByUser: Boolean = false,
    val lineCount: Int = 0,
    val lastSeenChapterIndex: Int = -1,
    val genderConfidence: String = "low",
    val genderVotes: Map<String, Int> = emptyMap(),
    val personaTags: List<String> = emptyList(),
    val castStabilized: Boolean = false,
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
                    (GSON.fromJson<List<CharacterCastEntry>>(element, type) ?: emptyList())
                        .filter { it.name.trim().isNotEmpty() && it.name.trim() !in DISALLOWED_CAST_NAMES }
                        .toMutableList()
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
            if (cleanName.isEmpty() || cleanName in DISALLOWED_CAST_NAMES) continue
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
        val mergedVotes = buildMap {
            for ((k, v) in current.genderVotes.orEmpty()) put(k, v)
            for ((k, v) in incoming.genderVotes.orEmpty()) put(k, maxOf(get(k) ?: 0, v))
        }
        val mergedTags = incoming.personaTags.orEmpty().ifEmpty { current.personaTags.orEmpty() }
        val confidenceRank = mapOf("low" to 0, "medium" to 1, "high" to 2)
        val curConf = current.genderConfidence.orEmpty().ifBlank { "low" }
        val incConf = incoming.genderConfidence.orEmpty().ifBlank { "low" }
        val mergedConfidence = if ((confidenceRank[incConf] ?: 0) >= (confidenceRank[curConf] ?: 0)) {
            incConf
        } else {
            curConf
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
            genderConfidence = mergedConfidence,
            genderVotes = mergedVotes,
            personaTags = mergedTags,
            castStabilized = current.castStabilized || incoming.castStabilized,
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
            characterName = entry.name,
            personaTags = entry.personaTags.orEmpty(),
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
                    id.isNotBlank() &&
                        (catalog.isEmpty() || catalog.any { v ->
                            v.voiceId == id &&
                                !isNarratorVoice(v, fallbackVoiceId) &&
                                (!isSystemAiVoice(v) || isSystemAiCharacter(existing.name, existing.persona, existing.personaTags.orEmpty()))
                        })
                } ?: pickVoiceFromCatalog(
                    catalog = catalog,
                    usedEntries = entries,
                    gender = existing.gender.ifBlank { segment.genderHint },
                    ageGroup = existing.ageGroup.ifBlank { segment.ageHint },
                    narratorId = fallbackVoiceId,
                    defaultMaleId = defaultMaleId,
                    defaultFemaleId = defaultFemaleId,
                    defaultElderId = defaultElderId,
                    persona = existing.persona,
                    characterName = existing.name,
                    personaTags = existing.personaTags.orEmpty(),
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
                characterName = cleanName,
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
        val chapterUsedVoices = lockedEntries.mapNotNull { it.voiceId.takeIf { id -> id.isNotBlank() } }.toMutableSet()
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
                persona = entry.persona,
                characterName = entry.name,
                personaTags = entry.personaTags.orEmpty(),
                chapterUsedVoices = chapterUsedVoices,
            )
            val updated = entry.copy(voiceId = newId, voiceName = findVoiceName(newId))
            entries[i] = updated
            lockedEntries.add(updated)
            if (newId.isNotBlank()) chapterUsedVoices.add(newId)
        }
        saveBookCastLocked(bookUrl, entries)
    }

    fun buildCastingRosterForPrompt(narratorId: String, bookUrl: String = ""): String = synchronized(lock) {
        val catalog = getVoiceCatalog()
        if (catalog.isEmpty()) return ""
        val hasModernChar = hasModernCharVoices(catalog)
        val pool = catalog.filter {
            !isNarratorVoice(it, narratorId) &&
                !(hasModernChar && isLegacyVocVoice(it.voiceId))
        }.ifEmpty {
            catalog.filter { !isNarratorVoice(it, narratorId) }.ifEmpty { catalog }
        }
        val sortedPool = pool.sortedWith(
            compareBy<BreezeVoiceProfile>(
                { if (it.voiceType != "default") 0 else 1 },
                { if (!BreezeApiClient.isRegionalDialect(it.name, it.description)) 0 else 1 },
            ),
        )
        val males = sortedPool.filter { it.gender == "M" }
        val maleSelected = (males.filter { it.ageGroup == "elder" } +
            males.filter { it.ageGroup != "elder" })
            .distinctBy { it.voiceId }
            .take(20)
        val females = sortedPool.filter { it.gender == "F" }
        val femaleSelected = (females.filter { it.ageGroup == "elder" } +
            females.filter { it.ageGroup != "elder" })
            .distinctBy { it.voiceId }
            .take(20)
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
        val hasModernChar = hasModernCharVoices(catalog)
        val chapterUsedVoices = entries
            .filter { it.lockedByUser && it.voiceId.isNotBlank() }
            .map { it.voiceId }
            .toMutableSet()
        var changed = false
        for (hint in hints) {
            val clean = sanitizeCharacterName(hint.name) ?: continue
            val idx = entries.indexOfFirst { it.name == clean || it.aliases.contains(clean) }
            val existingForHint = if (idx >= 0) entries[idx] else null
            val hintGender = hint.gender.takeIf { it == "M" || it == "F" }
            // Accumulate this chapter's weighted vote for both directions so the
            // correction no longer stops working after two lines.
            val nextGenderVotes = linkedMapOf(
                "M" to (existingForHint?.genderVotes?.get("M") ?: 0),
                "F" to (existingForHint?.genderVotes?.get("F") ?: 0),
            )
            if (hintGender != null) {
                nextGenderVotes[hintGender] = (nextGenderVotes[hintGender] ?: 0) + 2
            }
            val targetGender = when {
                existingForHint == null -> hint.gender
                existingForHint.lockedByUser ->
                    if (existingForHint.gender in setOf("M", "F")) existingForHint.gender else hint.gender
                hintGender == null ->
                    if (existingForHint.gender in setOf("M", "F")) existingForHint.gender else hint.gender
                existingForHint.gender !in setOf("M", "F") -> hintGender
                existingForHint.gender == hintGender -> hintGender
                // Keep the legacy quick correction for unproven low-line roles.
                existingForHint.lineCount <= 2 -> hintGender
                // Beyond two lines require a cumulative margin of two votes.
                (nextGenderVotes[hintGender] ?: 0) >=
                    ((nextGenderVotes[existingForHint.gender] ?: 0) + 2) -> hintGender
                else -> existingForHint.gender
            }
            val isSysChar = isSystemAiCharacter(
                clean,
                existingForHint?.persona?.ifBlank { hint.persona } ?: hint.persona,
                existingForHint?.personaTags.orEmpty(),
            )
            val eligibleUnseenExists = catalog.any { v ->
                !isNarratorVoice(v, narratorId) &&
                    (!isSystemAiVoice(v) || isSysChar) &&
                    !(hasModernChar && isLegacyVocVoice(v.voiceId)) &&
                    (targetGender == "U" || v.gender == targetGender) &&
                    v.voiceId !in chapterUsedVoices
            }
            val validPreferred = hint.preferredVoiceId.takeIf { id ->
                id.isNotBlank() && catalog.any { v ->
                    v.voiceId == id &&
                        !isNarratorVoice(v, narratorId) &&
                        (!isSystemAiVoice(v) || isSysChar) &&
                        !(hasModernChar && isLegacyVocVoice(id) && existingForHint?.voiceId != id) &&
                        (targetGender == "U" || v.gender == targetGender) &&
                        (id !in chapterUsedVoices || !eligibleUnseenExists)
                }
            }
            if (idx >= 0) {
                val existing = entries[idx]
                val nextGender = targetGender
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
                val currentBlockedVoice = currentVoiceProfile != null && (
                    isNarratorVoice(currentVoiceProfile, narratorId) ||
                        (isSystemAiVoice(currentVoiceProfile) && !isSystemAiCharacter(clean, nextPersona, existing.personaTags.orEmpty()))
                    )
                val currentSameChapterConflict = existing.voiceId in chapterUsedVoices && eligibleUnseenExists
                val hasUsableVoice = existing.voiceId.isNotBlank() &&
                    existing.voiceId != narratorId &&
                    (catalog.isEmpty() || currentVoiceProfile != null) &&
                    !currentGenderMismatch &&
                    !currentBlockedVoice &&
                    !currentSameChapterConflict
                val needsRecast = nextGender != existing.gender || !hasUsableVoice
                val nextVoiceId = when {
                    existing.lockedByUser -> existing.voiceId
                    needsRecast -> validPreferred ?: pickVoiceFromCatalog(
                        catalog = catalog,
                        usedEntries = entries,
                        gender = nextGender,
                        ageGroup = nextAge,
                        narratorId = narratorId,
                        defaultMaleId = defaultMaleId,
                        defaultFemaleId = defaultFemaleId,
                        defaultElderId = defaultElderId,
                        persona = nextPersona,
                        characterName = clean,
                        personaTags = existing.personaTags.orEmpty(),
                        chapterUsedVoices = chapterUsedVoices,
                        allowExistingLegacyVoiceId = existing.voiceId,
                    )
                    else -> existing.voiceId
                }
                if (nextVoiceId.isNotBlank()) chapterUsedVoices.add(nextVoiceId)
                val nextStabilized = if (nextGender != existing.gender) {
                    false
                } else {
                    existing.castStabilized
                }
                if (nextGender != existing.gender ||
                    nextAge != existing.ageGroup ||
                    nextPersona != existing.persona ||
                    nextVoiceId != existing.voiceId ||
                    nextLastSeen != existing.lastSeenChapterIndex ||
                    nextGenderVotes != existing.genderVotes ||
                    nextStabilized != existing.castStabilized
                ) {
                    entries[idx] = existing.copy(
                        gender = nextGender,
                        ageGroup = nextAge,
                        persona = nextPersona,
                        voiceId = nextVoiceId,
                        voiceName = findVoiceName(nextVoiceId),
                        lastSeenChapterIndex = nextLastSeen,
                        genderVotes = nextGenderVotes.toMap(),
                        castStabilized = nextStabilized,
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
                    characterName = clean,
                    chapterUsedVoices = chapterUsedVoices,
                )
                if (voiceId.isNotBlank()) chapterUsedVoices.add(voiceId)
                entries.add(
                    CharacterCastEntry(
                        name = clean,
                        gender = hint.gender,
                        ageGroup = hint.ageGroup,
                        persona = hint.persona,
                        voiceId = voiceId,
                        voiceName = findVoiceName(voiceId),
                        lastSeenChapterIndex = chapterIndex,
                        genderVotes = nextGenderVotes.toMap(),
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
        val hasModernChar = hasModernCharVoices(catalog)
        fun isAllowedFallback(voiceId: String): Boolean {
            if (voiceId.isBlank()) return false
            val profile = catalog.firstOrNull { it.voiceId == voiceId } ?: return voiceId != narratorId
            if (isNarratorVoice(profile, narratorId)) return false
            if (isSystemAiVoice(profile)) return false
            if (hasModernChar && isLegacyVocVoice(voiceId)) return false
            return true
        }
        if (ageGroup == "elder" && isAllowedFallback(defaultElderId)) return defaultElderId
        if (gender == "F" && isAllowedFallback(defaultFemaleId)) return defaultFemaleId
        if (gender == "M" && isAllowedFallback(defaultMaleId)) return defaultMaleId
        val nonNarrator = catalog.firstOrNull {
            !isNarratorVoice(it, narratorId) && !isSystemAiVoice(it) && !(hasModernChar && isLegacyVocVoice(it.voiceId))
        }?.voiceId
            ?: catalog.firstOrNull { !isNarratorVoice(it, narratorId) }?.voiceId
        return listOf(defaultMaleId, defaultFemaleId)
            .firstOrNull { isAllowedFallback(it) }
            ?: nonNarrator.orEmpty().ifBlank { narratorId }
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
        characterName: String = "",
        personaTags: List<String> = emptyList(),
        chapterUsedVoices: Set<String> = emptySet(),
        allowExistingLegacyVoiceId: String = "",
    ): String {
        if (catalog.isEmpty()) {
            return routeGenericVoice(catalog, gender, ageGroup, narratorId, defaultMaleId, defaultFemaleId, defaultElderId)
        }
        val usageCounts = usedEntries.groupingBy { it.voiceId }.eachCount()
        val isSysChar = isSystemAiCharacter(characterName, persona, personaTags)
        val hasModernChar = hasModernCharVoices(catalog)

        var pool = catalog.filter { !isNarratorVoice(it, narratorId) }.ifEmpty { catalog }
        if (!isSysChar) {
            val nonSystem = pool.filter { !isSystemAiVoice(it) }
            if (nonSystem.isNotEmpty()) pool = nonSystem
        }
        if (hasModernChar) {
            val modernPool = pool.filter {
                !isLegacyVocVoice(it.voiceId) || it.voiceId == allowExistingLegacyVoiceId
            }
            if (modernPool.isNotEmpty()) pool = modernPool
        }

        // Strict gender guard: M never falls back to U/F, F never falls back to U/M unless pool is empty.
        var genderPool = when (gender) {
            "M" -> pool.filter { it.gender == "M" }.ifEmpty { pool }
            "F" -> pool.filter { it.gender == "F" }.ifEmpty { pool }
            else -> {
                if (isSysChar) {
                    pool.filter { isSystemAiVoice(it) || it.gender == "U" }.ifEmpty { pool }
                } else {
                    pool.filter { it.gender == "U" && !isSystemAiVoice(it) }.ifEmpty { pool }
                }
            }
        }

        if (ageGroup == "elder") {
            val elderPool = genderPool.filter { it.ageGroup == "elder" }
            if (elderPool.isNotEmpty() && elderPool.any { it.voiceId !in chapterUsedVoices }) {
                genderPool = elderPool
            }
        }

        val personaTraits = listOf(
            listOf("清冷", "冷静", "疏离", "强势", "御姐", "冷峻", "高冷"),
            listOf("温柔", "亲切", "暖", "柔和", "关怀", "邻家"),
            listOf("活泼", "机灵", "俏皮", "甜", "少女", "迷糊", "奶气", "元气"),
            listOf("沉稳", "稳重", "低沉", "成熟", "儒雅", "厚实"),
            listOf("苍老", "老者", "长者", "大爷", "老叟", "老爷子"),
            listOf("系统", "机械", "电子", "理性", "客服", "助手"),
            listOf("粗犷", "浑厚", "豪爽", "大汉", "沙哑", "莽撞", "战将", "豪迈"),
            listOf("阴柔", "诡谲", "谋士", "城府", "算计", "邪魅", "阴沉", "反派", "狡黠"),
            listOf("妩媚", "慵懒", "妖女", "戏谑", "风情", "魅惑", "妖娆"),
            listOf("干练", "利落", "强势", "女强", "飒爽", "英气", "果断"),
            listOf("儒雅", "书生", "公子", "清润", "温润", "文雅"),
            listOf("桀骜", "轻狂", "纨绔", "傲慢", "挑衅", "张扬", "嚣张"),
        )
        // BreezeVoiceProfile has no tag field yet, so the persona tags carried by the
        // cast entry join the persona text and take part in the 12-group matching.
        val personaText = buildString {
            if (persona.isNotBlank()) append(persona)
            if (personaTags.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append(personaTags.joinToString(" "))
            }
        }.trim()
        val allowDialect = personaText.contains("方言") || personaText.contains("口音")

        val best = genderPool.maxWithOrNull(
            compareBy<BreezeVoiceProfile>(
                { voice ->
                    var score = 0
                    if (voice.voiceType != "default") score += 20
                    if (!allowDialect && !BreezeApiClient.isRegionalDialect(voice.name, voice.description)) {
                        score += 40
                    }
                    if (ageGroup == "elder") {
                        if (voice.ageGroup == "elder") {
                            score += 25
                        } else {
                            score -= 10
                            if (voice.voiceId in MATURE_ADULT_FALLBACK_IDS ||
                                listOf("沉稳", "成熟", "温润", "冷峻").any { "${voice.name} ${voice.description}".contains(it) }
                            ) {
                                score += 8
                            }
                        }
                    } else if (ageGroup == "youth") {
                        if (voice.ageGroup == "youth") score += 15
                        if (voice.ageGroup == "elder") score -= 25
                    } else {
                        if (voice.ageGroup == "elder") score -= 20
                        if (voice.description.contains("奶气") || voice.description.contains("猫娘")) score -= 18
                    }
                    val voiceText = "${voice.name} ${voice.description}"
                    if (personaText.isNotBlank()) {
                        for (group in personaTraits) {
                            if (group.any { personaText.contains(it) } && group.any { voiceText.contains(it) }) {
                                score += 18
                            }
                        }
                    }
                    if (voice.voiceId in chapterUsedVoices) {
                        score -= 1000
                    }
                    score -= (usageCounts[voice.voiceId] ?: 0) * 15
                    score
                },
                { voice -> -(usageCounts[voice.voiceId] ?: 0) },
            ),
        )
        return best?.voiceId ?: routeGenericVoice(
            catalog, gender, ageGroup, narratorId, defaultMaleId, defaultFemaleId, defaultElderId,
        )
    }

    companion object {
        const val NARRATOR_SPEAKER = "旁白"

        private const val CLOUD_PROFILE_ID = "cloud"

        private val DISALLOWED_CAST_NAMES = setOf(
            "旁白", "人物对白", "未知", "对白", "匿名", "叙述",
        )

        private val MATURE_ADULT_FALLBACK_IDS = setOf(
            "char_m_adult_uncle",
            "char_m_adult_cold",
            "char_f_adult_capable",
            "char_f_adult_gentle",
        )

        private val SYSTEM_AI_MARKERS = listOf(
            "系统", "机械", "电子", "ai", "提示音", "播报", "智脑", "人工智能", "天道提示", "面板",
        )

        private val STRICT_RULE_INVALID_EXACT = setOf("又", "边", "那", "难")

        private val STRICT_RULE_NON_NAME_FRAGMENTS = listOf(
            "诧异", "解释", "立即", "继续", "试探", "摇头", "转口", "深吸",
            "放缓", "语速", "随后", "这时候", "但是", "按理", "直接", "隔门",
            "你知", "第二次", "口气",
        )

        fun isNarratorVoice(voice: BreezeVoiceProfile, narratorId: String = ""): Boolean {
            if (narratorId.isNotBlank() && voice.voiceId == narratorId) return true
            val loweredId = voice.voiceId.lowercase()
            if (loweredId.startsWith("narr_") || loweredId.contains("narrator")) return true
            if (voice.name.contains("旁白")) return true
            return false
        }

        fun isSystemAiVoice(voice: BreezeVoiceProfile): Boolean {
            if (voice.voiceId == "char_u_system_ai") return true
            val text = "${voice.name} ${voice.description}".lowercase()
            return listOf("系统", "机械", "电子", "ai").any { text.contains(it) }
        }

        fun isSystemAiCharacter(
            name: String,
            persona: String = "",
            tags: List<String> = emptyList(),
        ): Boolean {
            val combined = "$name $persona ${tags.joinToString(" ")}".lowercase()
            return SYSTEM_AI_MARKERS.any { combined.contains(it) }
        }

        fun hasModernCharVoices(catalog: List<BreezeVoiceProfile>): Boolean {
            return catalog.any { it.voiceId.lowercase().startsWith("char_") }
        }

        fun isLegacyVocVoice(voiceId: String): Boolean {
            return voiceId.lowercase().startsWith("voc_")
        }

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

        fun sanitizeCharacterName(raw: String?, strictRule: Boolean = false): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim()
                .trim('"', '“', '”', '「', '」', '『', '』', '：', ':', '，', ',', '。', ' ', '\t', '(', ')', '（', '）')
            val maxLen = if (strictRule) 4 else 8
            if (cleaned.length !in 1..maxLen) return null
            if (cleaned in INVALID_SPEAKERS) return null
            if (SPEECH_VERB_SUFFIXES.any { cleaned.endsWith(it) }) return null
            if (NON_NAME_FRAGMENTS.any { cleaned.contains(it) }) return null
            if (strictRule) {
                if (cleaned in STRICT_RULE_INVALID_EXACT) return null
                if (STRICT_RULE_NON_NAME_FRAGMENTS.any { cleaned.contains(it) }) return null
            }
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
