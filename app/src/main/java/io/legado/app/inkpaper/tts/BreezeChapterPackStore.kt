package io.legado.app.inkpaper.tts

import io.legado.app.utils.GSON
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * One TTS segment exactly as serialised into `manifest.json` by Breeze Studio.
 *
 * All fields have defaults so Gson can tolerate older / partial manifests.
 */
data class ChapterPackSegment(
    val segmentId: String = "",
    val paragraphIndex: Int = 0,
    val segmentIndex: Int = 0,
    val isLastInParagraph: Boolean = false,
    val charOffsetInParagraph: Int = 0,
    val charLength: Int = 0,
    val text: String = "",
    val ttsText: String = "",
    val isDialogue: Boolean = false,
    val speaker: String = "",
    val voiceId: String = "",
    val voiceName: String = "",
    val emotion: String = "",
    val vocalTag: String = "",
    val seed: Int = 42,
    val audioFile: String = "",
    val durationMs: Int = 0,
    val pauseAfterMs: Int = 120,
    val qualityFlag: String = "ok",
    val qualityNote: String = "",
)

/**
 * Chapter pack manifest, Schema Version 1 (see Breeze Studio `manifest.json`).
 */
data class ChapterAudioManifest(
    val schemaVersion: Int = 1,
    val packVersion: Long = 0L,
    val bookUrl: String = "",
    val bookHash: String = "",
    val chapterUrl: String = "",
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val contentDigest: String = "",
    val includesTitle: Boolean = true,
    val offsetEncoding: String = "utf16",
    val audioCodec: String = "opus",
    val sampleRate: Int = 48000,
    val ttsProvider: String = "",
    val segments: List<ChapterPackSegment> = emptyList(),
    val warnCount: Int = 0,
)

data class ChapterAudioPack(
    val dir: File,
    val manifest: ChapterAudioManifest,
) {
    fun segmentFile(seg: ChapterPackSegment): File = File(dir, seg.audioFile)
}

data class BookPackStats(
    val bookHash: String,
    val chapterCount: Int,
    val totalBytes: Long,
)

/**
 * Offline chapter-pack store.
 *
 * Deliberately rooted in `noBackupFilesDir/breeze_packs`, completely separate from both
 * AutoBackup and the disposable [BreezeAudioCache] LRU directory, so cache trimming and
 * "clear cache" can never destroy a downloaded pack.
 */
class BreezeChapterPackStore(
    private val rootDirProvider: () -> File,
) {

    private val bookHashRegex = Regex("^[0-9a-f]{16,64}$")
    private val contentDigestRegex = Regex("^[0-9a-f]{8,64}$")
    private val publishLock = Any()

    private fun rootDir(): File {
        val dir = rootDirProvider()
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Cannot create breeze pack directory: ${dir.absolutePath}")
        }
        return dir
    }

    fun packDir(bookHash: String, contentDigest: String): File {
        return File(File(rootDirProvider(), bookHash), contentDigest)
    }

    fun loadPack(bookHash: String, contentDigest: String): ChapterAudioPack? {
        if (!bookHashRegex.matches(bookHash) || !contentDigestRegex.matches(contentDigest)) {
            return null
        }
        return runCatching {
            val dir = File(File(rootDirProvider(), bookHash), contentDigest)
            if (!dir.isDirectory) return@runCatching null
            val manifestFile = File(dir, MANIFEST_FILE_NAME)
            if (!manifestFile.isFile || manifestFile.length() <= 0L) return@runCatching null
            val manifest = GSON.fromJson(
                manifestFile.readText(Charsets.UTF_8),
                ChapterAudioManifest::class.java,
            ) ?: return@runCatching null
            if (manifest.segments.isEmpty()) return@runCatching null
            if (manifest.bookHash.isNotBlank() && manifest.bookHash != bookHash) {
                return@runCatching null
            }
            if (manifest.contentDigest.isNotBlank() && manifest.contentDigest != contentDigest) {
                return@runCatching null
            }
            for (seg in manifest.segments) {
                if (!isSafeRelativeFileName(seg.audioFile)) return@runCatching null
                val segmentFile = File(dir, seg.audioFile)
                if (!segmentFile.isFile || segmentFile.length() <= 0L) return@runCatching null
            }
            ChapterAudioPack(dir = dir, manifest = manifest)
        }.getOrNull()
    }

    fun hasValidPack(bookHash: String, contentDigest: String): Boolean {
        return loadPack(bookHash, contentDigest) != null
    }

    fun getLocalPackVersion(bookHash: String, contentDigest: String): Long {
        return loadPack(bookHash, contentDigest)?.manifest?.packVersion ?: 0L
    }

    /**
     * Extract a Studio ZIP into a sibling temp directory, validate it, then atomically
     * publish it as the chapter pack directory.
     */
    fun savePackFromZip(
        bookHash: String,
        contentDigest: String,
        zipStream: InputStream,
    ): ChapterAudioPack {
        requireValidBookHash(bookHash)
        requireValidContentDigest(contentDigest)
        val bookDir = File(rootDir(), bookHash)
        if (!bookDir.isDirectory && !bookDir.mkdirs() && !bookDir.isDirectory) {
            throw IOException("Cannot create book pack directory: ${bookDir.absolutePath}")
        }
        val tmpDir = File(bookDir, ".tmp_${UUID.randomUUID()}")
        if (!tmpDir.mkdirs() && !tmpDir.isDirectory) {
            throw IOException("Cannot create temporary pack directory: ${tmpDir.absolutePath}")
        }
        try {
            extractZipSafely(zipStream, tmpDir)
            val manifestFile = File(tmpDir, MANIFEST_FILE_NAME)
            if (!manifestFile.isFile || manifestFile.length() <= 0L) {
                throw IOException("Pack archive is missing manifest.json")
            }
            val parsed = GSON.fromJson(
                manifestFile.readText(Charsets.UTF_8),
                ChapterAudioManifest::class.java,
            ) ?: throw IOException("Pack manifest is not valid JSON")
            val manifest = parsed.copy(
                bookHash = parsed.bookHash.ifBlank { bookHash },
                contentDigest = parsed.contentDigest.ifBlank { contentDigest },
            )
            if (manifest.bookHash != bookHash) {
                throw IOException("Pack manifest bookHash does not match request")
            }
            if (manifest.contentDigest != contentDigest) {
                throw IOException("Pack manifest contentDigest does not match request")
            }
            if (manifest.segments.isEmpty()) {
                throw IOException("Pack manifest contains no segments")
            }
            for (seg in manifest.segments) {
                if (!isSafeRelativeFileName(seg.audioFile)) {
                    throw IOException("Unsafe segment audioFile: ${seg.audioFile}")
                }
                val segmentFile = File(tmpDir, seg.audioFile)
                if (!segmentFile.isFile || segmentFile.length() <= 0L) {
                    throw IOException("Pack segment is missing or empty: ${seg.audioFile}")
                }
            }
            val targetDir = File(bookDir, contentDigest)
            publishDirectory(tmpDir, targetDir)
            return ChapterAudioPack(dir = targetDir, manifest = manifest)
        } catch (t: Throwable) {
            deleteRecursively(tmpDir)
            throw t
        }
    }

    /**
     * Atomically replace one segment's audio plus the pack manifest.
     *
     * The new `.opus` bytes are staged in a hidden temp file and renamed over the
     * target segment file, then the updated `manifest.json` is staged and renamed
     * the same way, so readers never observe a partially written pack.
     */
    fun replaceSegmentAudioAndManifest(
        bookHash: String,
        contentDigest: String,
        updatedSegment: ChapterPackSegment,
        newPackVersion: Long,
        opusBytes: ByteArray,
    ): ChapterAudioPack {
        requireValidBookHash(bookHash)
        requireValidContentDigest(contentDigest)
        if (updatedSegment.segmentId.isBlank()) {
            throw IOException("Invalid segmentId: ${updatedSegment.segmentId}")
        }
        if (!isSafeRelativeFileName(updatedSegment.audioFile)) {
            throw IOException("Unsafe segment audioFile: ${updatedSegment.audioFile}")
        }
        if (opusBytes.isEmpty()) {
            throw IOException("Segment audio is empty: ${updatedSegment.segmentId}")
        }
        synchronized(publishLock) {
            val dir = File(File(rootDirProvider(), bookHash), contentDigest)
            val manifestFile = File(dir, MANIFEST_FILE_NAME)
            if (!manifestFile.isFile || manifestFile.length() <= 0L) {
                throw IOException("Pack manifest is missing: ${manifestFile.absolutePath}")
            }
            val manifest = runCatching {
                GSON.fromJson(
                    manifestFile.readText(Charsets.UTF_8),
                    ChapterAudioManifest::class.java,
                )
            }.getOrNull() ?: throw IOException("Pack manifest is not valid JSON")
            if (manifest.bookHash.isNotBlank() && manifest.bookHash != bookHash) {
                throw IOException("Pack manifest bookHash does not match request")
            }
            if (manifest.contentDigest.isNotBlank() && manifest.contentDigest != contentDigest) {
                throw IOException("Pack manifest contentDigest does not match request")
            }
            val segments = manifest.segments.toMutableList()
            val index = segments.indexOfFirst { it.segmentId == updatedSegment.segmentId }
            if (index < 0) {
                throw IOException("Segment not found: ${updatedSegment.segmentId}")
            }
            segments[index] = updatedSegment

            val temporaryAudio = File(dir, ".seg_${UUID.randomUUID()}.tmp")
            try {
                temporaryAudio.writeBytes(opusBytes)
                publishFileAtomically(temporaryAudio, File(dir, updatedSegment.audioFile))
            } finally {
                if (temporaryAudio.exists()) temporaryAudio.delete()
            }

            val newManifest = manifest.copy(
                packVersion = maxOf(newPackVersion, manifest.packVersion + 1),
                warnCount = segments.count { it.qualityFlag != "ok" && it.qualityFlag.isNotBlank() },
                segments = segments,
            )
            val temporaryManifest = File(dir, ".manifest_${UUID.randomUUID()}.tmp")
            try {
                temporaryManifest.writeText(GSON.toJson(newManifest), Charsets.UTF_8)
                publishFileAtomically(temporaryManifest, manifestFile)
            } finally {
                if (temporaryManifest.exists()) temporaryManifest.delete()
            }
            return ChapterAudioPack(dir = dir, manifest = newManifest)
        }
    }

    fun getSilenceOpusFile(durationMs: Int): File? {
        if (durationMs <= 0) return null
        val file = silenceFile(durationMs)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun saveSilenceOpus(durationMs: Int, bytes: ByteArray): File {
        require(durationMs > 0) { "durationMs must be positive" }
        val file = silenceFile(durationMs)
        val parent = file.parentFile ?: throw IOException("Silence file has no parent")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Cannot create silence directory: ${parent.absolutePath}")
        }
        synchronized(publishLock) {
            val temporary = File.createTempFile("pause_", ".part", parent)
            try {
                temporary.writeBytes(bytes)
                if (!temporary.renameTo(file)) {
                    file.delete()
                    if (!temporary.renameTo(file)) {
                        throw IOException("Cannot publish silence file: ${file.absolutePath}")
                    }
                }
            } finally {
                if (temporary.exists()) temporary.delete()
            }
        }
        return file
    }

    fun listBookPacks(bookHash: String): List<ChapterAudioManifest> {
        if (!bookHashRegex.matches(bookHash)) return emptyList()
        val bookDir = File(rootDirProvider(), bookHash)
        if (!bookDir.isDirectory) return emptyList()
        return bookDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.mapNotNull { dir -> loadPack(bookHash, dir.name)?.manifest }
            ?.sortedBy { it.chapterIndex }
            .orEmpty()
    }

    fun bookStats(bookHash: String): BookPackStats {
        if (!bookHashRegex.matches(bookHash)) return BookPackStats(bookHash, 0, 0L)
        val bookDir = File(rootDirProvider(), bookHash)
        if (!bookDir.isDirectory) return BookPackStats(bookHash, 0, 0L)
        var chapterCount = 0
        var totalBytes = 0L
        bookDir.listFiles()?.forEach { dir ->
            if (!dir.isDirectory || dir.name.startsWith(".")) return@forEach
            val pack = loadPack(bookHash, dir.name) ?: return@forEach
            chapterCount++
            totalBytes += directorySize(pack.dir)
        }
        return BookPackStats(bookHash, chapterCount, totalBytes)
    }

    /** Stats for every book that currently owns at least one usable pack, largest first. */
    fun listAllBookStats(): List<BookPackStats> {
        val root = rootDirProvider()
        if (!root.isDirectory) return emptyList()
        return root.listFiles()
            ?.asSequence()
            ?.filter { it.isDirectory && bookHashRegex.matches(it.name) }
            ?.map { bookStats(it.name) }
            ?.filter { it.chapterCount > 0 }
            ?.sortedByDescending { it.totalBytes }
            ?.toList()
            .orEmpty()
    }

    fun totalPackBytes(): Long = listAllBookStats().sumOf { it.totalBytes }

    fun deleteBookPacks(bookHash: String): Int {
        if (!bookHashRegex.matches(bookHash)) return 0
        val bookDir = File(rootDirProvider(), bookHash)
        if (!bookDir.isDirectory) return 0
        var deleted = 0
        bookDir.listFiles()?.forEach { entry ->
            if (entry.isDirectory && !entry.name.startsWith(".")) {
                if (entry.deleteRecursively()) deleted++
            }
        }
        bookDir.listFiles()?.forEach { entry ->
            if (entry.isDirectory && entry.name.startsWith(".")) {
                entry.deleteRecursively()
            }
        }
        if (bookDir.listFiles().isNullOrEmpty()) {
            bookDir.delete()
        }
        return deleted
    }

    private fun silenceFile(durationMs: Int): File {
        return File(File(rootDir(), SILENCE_DIR_NAME), "pause_${durationMs}.opus")
    }

    private fun extractZipSafely(zipStream: InputStream, tmpDir: File) {
        val canonicalRoot = tmpDir.canonicalPath + File.separator
        ZipInputStream(zipStream).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val rawName = entry.name.orEmpty()
                if (rawName.isBlank()) {
                    zip.closeEntry()
                    continue
                }
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                val normalizedName = rawName.replace('\\', '/')
                val target = File(tmpDir, normalizedName)
                val canonicalTarget = target.canonicalPath
                if (!canonicalTarget.startsWith(canonicalRoot)) {
                    throw IOException("Blocked zip entry outside pack directory: $rawName")
                }
                val parent = target.parentFile
                    ?: throw IOException("Blocked zip entry without parent: $rawName")
                if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                    throw IOException("Cannot create pack sub-directory: ${parent.absolutePath}")
                }
                target.outputStream().use { output ->
                    zip.copyTo(output)
                }
                zip.closeEntry()
            }
        }
    }

    private fun publishDirectory(tmpDir: File, targetDir: File) {
        synchronized(publishLock) {
            val oldDir = if (targetDir.exists()) {
                File(targetDir.parentFile, ".old_${UUID.randomUUID()}")
            } else {
                null
            }
            if (oldDir != null && !targetDir.renameTo(oldDir)) {
                throw IOException("Cannot move aside existing pack: ${targetDir.absolutePath}")
            }
            if (!tmpDir.renameTo(targetDir)) {
                if (oldDir != null && oldDir.exists() && !oldDir.renameTo(targetDir)) {
                    throw IOException("Cannot publish pack and failed to restore old pack")
                }
                throw IOException("Cannot publish pack: ${targetDir.absolutePath}")
            }
            oldDir?.deleteRecursively()
        }
    }

    private fun publishFileAtomically(temporary: File, target: File) {
        if (!temporary.renameTo(target)) {
            target.delete()
            if (!temporary.renameTo(target)) {
                throw IOException("Cannot publish pack file: ${target.absolutePath}")
            }
        }
    }

    private fun requireValidBookHash(bookHash: String) {
        if (!bookHashRegex.matches(bookHash)) {
            throw IOException("Invalid bookHash: $bookHash")
        }
    }

    private fun requireValidContentDigest(contentDigest: String) {
        if (!contentDigestRegex.matches(contentDigest)) {
            throw IOException("Invalid contentDigest: $contentDigest")
        }
    }

    private fun isSafeRelativeFileName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
        return true
    }

    private fun directorySize(dir: File): Long {
        var total = 0L
        dir.listFiles()?.forEach { file ->
            total += if (file.isDirectory) directorySize(file) else file.length()
        }
        return total
    }

    private fun deleteRecursively(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) {
            file.listFiles()?.forEach { child -> deleteRecursively(child) }
        }
        file.delete()
    }

    companion object {
        const val MANIFEST_FILE_NAME = "manifest.json"
        const val SILENCE_DIR_NAME = "_silence"
        private const val ROOT_DIR_NAME = "breeze_packs"

        val instance: BreezeChapterPackStore by lazy {
            BreezeChapterPackStore { File(appCtx.noBackupFilesDir, ROOT_DIR_NAME) }
        }
    }
}
