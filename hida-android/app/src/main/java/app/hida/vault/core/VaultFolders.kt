package app.hida.vault.core

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * A folder inside one section of the vault. Folders exist only in the vault's encrypted index:
 * on disk every file stays directly in `files/secure_media/` under its random name.
 */
data class VaultFolder(
    val id: String,
    val name: String,
    /** One of the SECTION_ constants. */
    val section: String,
    /** When it was created, in milliseconds since 1970. */
    val created: Long,
) {
    companion object {
        const val SECTION_GALLERY = "gallery"
        const val SECTION_AUDIO = "audio"
        const val SECTION_DOCUMENTS = "documents"
        const val NAME_MAX_LENGTH = 120
    }
}

/**
 * The folders and which file is in which, as plain data with its text encoding. One record per
 * line, fields separated by tabs:
 *
 *     HIDA-FOLDERS 1
 *     F <id> <section> <created ms> <name>
 *     M <file name on disk> <folder id>
 *
 * Tab, line feed, carriage return and backslash inside a field are written `\t`, `\n`, `\r`
 * and `\\`. Lines of a kind this version does not know are skipped. A file without an `M` line
 * is in no folder.
 */
internal class FolderIndex(
    val folders: LinkedHashMap<String, VaultFolder> = LinkedHashMap(),
    /** File name on disk to folder id. */
    val members: HashMap<String, String> = HashMap(),
) {
    fun encode(): ByteArray {
        val out = StringBuilder(64 + folders.size * 64 + members.size * 80)
        out.append(HEADER).append('\n')
        for (f in folders.values) {
            out.append("F\t").append(escape(f.id)).append('\t').append(escape(f.section)).append('\t')
                .append(f.created).append('\t').append(escape(f.name)).append('\n')
        }
        for ((file, folder) in members) {
            if (folder in folders) out.append("M\t").append(escape(file)).append('\t').append(escape(folder)).append('\n')
        }
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val HEADER = "HIDA-FOLDERS 1"

        /** Reads what [encode] wrote. Anything unreadable gives an empty index: all files at the root. */
        fun decode(bytes: ByteArray): FolderIndex {
            val index = FolderIndex()
            val lines = String(bytes, Charsets.UTF_8).split('\n')
            if (lines.firstOrNull()?.startsWith("HIDA-FOLDERS ") != true) return index
            for (line in lines.drop(1)) {
                val fields = line.split('\t')
                when (fields[0]) {
                    "F" -> if (fields.size >= 5) {
                        val id = unescape(fields[1])
                        val created = fields[3].toLongOrNull() ?: 0L
                        if (id.isNotEmpty()) index.folders[id] = VaultFolder(id, unescape(fields[4]), unescape(fields[2]), created)
                    }
                    "M" -> if (fields.size >= 3) index.members[unescape(fields[1])] = unescape(fields[2])
                }
            }
            index.members.values.retainAll(index.folders.keys)
            return index
        }

        fun escape(value: String): String {
            if (value.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return value
            val out = StringBuilder(value.length + 8)
            for (c in value) {
                when (c) {
                    '\\' -> out.append("\\\\")
                    '\t' -> out.append("\\t")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    else -> out.append(c)
                }
            }
            return out.toString()
        }

        fun unescape(value: String): String {
            if ('\\' !in value) return value
            val out = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        't' -> out.append('\t')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        else -> out.append(value[i + 1])
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }

        /** A folder or file name as typed, made safe to store and show: one line, no path marks, not too long. */
        fun cleanName(raw: String): String =
            raw.replace('/', ' ').replace('\\', ' ').filter { it >= ' ' && it != '\u007F' }.trim().take(VaultFolder.NAME_MAX_LENGTH).trim()
    }
}

/**
 * Keeps [FolderIndex] in `files/secure_media/.folders`, encrypted exactly like a vault file
 * (chunked ChaCha20-Poly1305 under the file key). A vault without the file has no folders: that
 * is every vault made before 2.2.4, and nothing has to be migrated. The file is replaced as a
 * whole through a temporary file and a rename, so a crash leaves the old index or the new one.
 */
internal class VaultFolderStore(private val directory: File, private val crypto: CryptoManager) {
    private val file = File(directory, FILE_NAME)
    private var cached: FolderIndex? = null
    private var stamp = 0L

    @Synchronized
    private fun load(): FolderIndex {
        check(crypto.isVaultUnlocked()) { "Vault is locked" }
        val now = if (file.isFile) file.lastModified() xor (file.length() shl 20) else -1L
        cached?.let { if (stamp == now) return it }
        val index = if (!file.isFile || file.length() > MAX_BYTES) FolderIndex() else try {
            VaultFileReader(file, crypto).use { reader ->
                val bytes = ByteArray(reader.size.toInt())
                var done = 0
                while (done < bytes.size) {
                    val n = reader.read(done.toLong(), bytes, done, bytes.size - done)
                    if (n <= 0) break
                    done += n
                }
                try {
                    FolderIndex.decode(bytes.copyOf(done))
                } finally {
                    bytes.fill(0)
                }
            }
        } catch (_: Exception) {
            // Unreadable (damaged, or written under another key): the files are all still there,
            // at the root. The next change writes a fresh index.
            FolderIndex()
        }
        cached = index
        stamp = now
        return index
    }

    @Synchronized
    private fun save(index: FolderIndex) {
        // Entries of files that are gone are dropped on the way.
        index.members.keys.retainAll { File(directory, it).isFile }
        val bytes = index.encode()
        val temp = File(directory, "$TEMP_PREFIX${UUID.randomUUID()}")
        try {
            FileOutputStream(temp).use { out ->
                VaultFileFormat.encrypt(crypto, ByteArrayInputStream(bytes), out)
                out.fd.sync()
            }
            if (!temp.renameTo(file)) throw java.io.IOException("Could not replace the folder index")
        } finally {
            bytes.fill(0)
            temp.delete()
        }
        cached = index
        stamp = file.lastModified() xor (file.length() shl 20)
    }

    @Synchronized
    fun folders(): List<VaultFolder> = load().folders.values.toList()

    /** File name on disk to folder id, for every file that is in a folder. */
    @Synchronized
    fun membership(): Map<String, String> = HashMap(load().members)

    @Synchronized
    fun create(name: String, section: String): VaultFolder {
        val clean = FolderIndex.cleanName(name)
        require(clean.isNotEmpty()) { "A folder needs a name" }
        require(section == VaultFolder.SECTION_GALLERY || section == VaultFolder.SECTION_AUDIO || section == VaultFolder.SECTION_DOCUMENTS) {
            "Unknown section"
        }
        val index = load()
        val folder = VaultFolder(UUID.randomUUID().toString(), clean, section, System.currentTimeMillis())
        index.folders[folder.id] = folder
        save(index)
        return folder
    }

    @Synchronized
    fun rename(id: String, name: String) {
        val clean = FolderIndex.cleanName(name)
        require(clean.isNotEmpty()) { "A folder needs a name" }
        val index = load()
        val folder = index.folders[id] ?: throw IllegalArgumentException("No such folder")
        index.folders[id] = folder.copy(name = clean)
        save(index)
    }

    /** Removes the folder; its files stay in the vault, at the root of their section. */
    @Synchronized
    fun delete(id: String) {
        val index = load()
        if (index.folders.remove(id) == null) return
        index.members.values.removeAll { it == id }
        save(index)
    }

    /** Puts [fileNames] into [folderId], or takes them out of any folder when it is null. */
    @Synchronized
    fun move(fileNames: Collection<String>, folderId: String?) {
        val index = load()
        require(folderId == null || folderId in index.folders) { "No such folder" }
        for (name in fileNames) {
            if (folderId == null) index.members.remove(name) else index.members[name] = folderId
        }
        save(index)
    }

    /** Forgets files that were deleted. Does nothing while locked: [save] prunes them later. */
    @Synchronized
    fun forget(fileNames: Collection<String>) {
        if (!crypto.isVaultUnlocked()) return
        val index = runCatching { load() }.getOrNull() ?: return
        if (index.members.keys.removeAll(fileNames.toSet())) runCatching { save(index) }
    }

    /** Drops the decrypted copy held in memory. Called when the vault locks. */
    @Synchronized
    fun forgetCache() {
        cached = null
        stamp = 0L
    }

    companion object {
        /** Starts with a dot, like `.nomedia`: such names are never listed as files of the vault. */
        const val FILE_NAME = ".folders"
        /** Temporary files of an index or name being replaced; swept at start-up. */
        const val TEMP_PREFIX = ".tmp-"
        private const val MAX_BYTES = 32L * 1024 * 1024
    }
}
