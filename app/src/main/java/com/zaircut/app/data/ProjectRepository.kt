package com.zaircut.app.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.Project
import com.zaircut.core.model.ProjectCodec
import com.zaircut.core.model.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ProjectSummary(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val durationUs: Long,
    val aspect: String,
    val thumb: File?,
    val hasRecovery: Boolean,
    val sizeBytes: Long,
)

/**
 * Projects live in app storage: projects/<id>/project.json (+ .bak), autosave.json, thumb.jpg and
 * media/ for files that belong to the project (recordings, frames, packaged media). Originals in the
 * gallery are never modified. Writes are atomic (temp file + rename).
 *
 * Recovery: every edit is autosaved to autosave.json; leaving the editor normally promotes it to
 * project.json. If the app dies, autosave.json survives and the editor offers to recover it.
 */
class ProjectRepository(private val context: Context) {

    val root: File = File(context.filesDir, "projects").apply { mkdirs() }

    fun dir(id: String) = File(root, id)
    fun mediaDir(id: String) = File(dir(id), "media").apply { mkdirs() }

    suspend fun list(): List<ProjectSummary> = withContext(Dispatchers.IO) {
        root.listFiles()?.filter { it.isDirectory }?.mapNotNull { d ->
            val file = File(d, PROJECT).takeIf { it.exists() } ?: File(d, AUTOSAVE).takeIf { it.exists() } ?: return@mapNotNull null
            try {
                val p = ProjectCodec.decode(file.readText())
                ProjectSummary(p.id, p.name, p.createdAt, p.updatedAt, p.durationUs, "${p.canvas.aspectW}:${p.canvas.aspectH}",
                    File(d, THUMB).takeIf { it.exists() }, File(d, AUTOSAVE).exists(), d.walkTopDown().filter { it.isFile }.sumOf { it.length() })
            } catch (e: Exception) {
                null
            }
        }?.sortedByDescending { it.updatedAt } ?: emptyList()
    }

    suspend fun create(name: String, aspectW: Int, aspectH: Int): Project = withContext(Dispatchers.IO) {
        val p = Project.create(name, System.currentTimeMillis(), aspectW, aspectH)
        writeAtomic(File(dir(p.id).apply { mkdirs() }, PROJECT), ProjectCodec.encode(p))
        p
    }

    data class Loaded(val saved: Project?, val autosave: Project?)

    suspend fun load(id: String): Loaded = withContext(Dispatchers.IO) {
        val d = dir(id)
        val saved = readOrNull(File(d, PROJECT)) ?: readOrNull(File(d, PROJECT + BAK))
        val auto = readOrNull(File(d, AUTOSAVE))
        Loaded(saved, auto?.takeIf { it != saved })
    }

    private fun readOrNull(f: File): Project? = try {
        if (f.exists()) ProjectCodec.decode(f.readText()) else null
    } catch (e: Exception) {
        null
    }

    suspend fun save(p: Project) = withContext(Dispatchers.IO) {
        val d = dir(p.id).apply { mkdirs() }
        val main = File(d, PROJECT)
        if (main.exists()) main.copyTo(File(d, PROJECT + BAK), overwrite = true)
        writeAtomic(main, ProjectCodec.encode(p.copy(updatedAt = System.currentTimeMillis())))
        File(d, AUTOSAVE).delete()
    }

    suspend fun autosave(p: Project) = withContext(Dispatchers.IO) {
        writeAtomic(File(dir(p.id).apply { mkdirs() }, AUTOSAVE), ProjectCodec.encode(p.copy(updatedAt = System.currentTimeMillis()), pretty = false))
    }

    suspend fun discardAutosave(id: String) = withContext(Dispatchers.IO) { File(dir(id), AUTOSAVE).delete() }

    suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        val l = load(id)
        (l.autosave ?: l.saved)?.let { save(it.copy(name = name)) }
    }

    suspend fun duplicate(id: String, suffix: String): Project? = withContext(Dispatchers.IO) {
        val l = load(id)
        val src = l.autosave ?: l.saved ?: return@withContext null
        val newId = newId()
        val from = dir(id)
        val to = dir(newId)
        from.copyRecursively(to, overwrite = true)
        File(to, AUTOSAVE).delete()
        val oldPrefix = Uri.fromFile(from).toString()
        val newPrefix = Uri.fromFile(to).toString()
        val now = System.currentTimeMillis()
        val copy = src.copy(id = newId, name = src.name + suffix, createdAt = now, updatedAt = now,
            assets = src.assets.map { a -> if (a.uri.startsWith(oldPrefix)) a.copy(uri = newPrefix + a.uri.removePrefix(oldPrefix)) else a })
        writeAtomic(File(to, PROJECT), ProjectCodec.encode(copy))
        copy
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) { dir(id).deleteRecursively() }

    suspend fun saveThumb(id: String, bmp: Bitmap) = withContext(Dispatchers.IO) {
        FileOutputStream(File(dir(id).apply { mkdirs() }, THUMB)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    /** Copies a picked file into the project so it survives moves/deletions of the original. */
    suspend fun copyIntoProject(projectId: String, source: Uri, displayName: String): Uri = withContext(Dispatchers.IO) {
        val safe = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80)
        val f = File(mediaDir(projectId), "${System.currentTimeMillis()}_$safe")
        context.contentResolver.openInputStream(source)?.use { input -> FileOutputStream(f).use { input.copyTo(it) } }
            ?: error("No se puede leer $source")
        Uri.fromFile(f)
    }

    fun newMediaFile(projectId: String, prefix: String, ext: String): File = File(mediaDir(projectId), "${prefix}_${System.currentTimeMillis()}.$ext")

    // ------------------------------------------------------------------ packages (.zaircut)

    /** Zip with project.json + every media file. Asset URIs are rewritten to "pkg:media/...". */
    suspend fun exportPackage(p: Project, target: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(target)?.use { os ->
            ZipOutputStream(os).use { zip ->
                val rewritten = ArrayList<MediaAsset>()
                p.assets.forEachIndexed { i, a ->
                    val ext = a.displayName.substringAfterLast('.', "bin").take(5)
                    val entry = "media/${i}_${a.id}.$ext"
                    val ok = try {
                        context.contentResolver.openInputStream(Uri.parse(a.uri))?.use { input ->
                            zip.putNextEntry(ZipEntry(entry))
                            input.copyTo(zip)
                            zip.closeEntry()
                            true
                        } ?: false
                    } catch (e: Exception) {
                        false
                    }
                    rewritten += if (ok) a.copy(uri = "pkg:$entry", copiedIntoProject = true) else a
                }
                zip.putNextEntry(ZipEntry(PROJECT))
                zip.write(ProjectCodec.encode(p.copy(assets = rewritten)).toByteArray())
                zip.closeEntry()
            }
        } ?: error("No se puede escribir el paquete")
    }

    suspend fun importPackage(source: Uri): Project = withContext(Dispatchers.IO) {
        val id = newId()
        val d = dir(id).apply { mkdirs() }
        var json: String? = null
        context.contentResolver.openInputStream(source)?.use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    if (name.contains("..")) continue // zip-slip protection
                    if (name == PROJECT) {
                        json = zip.readBytes().toString(Charsets.UTF_8)
                    } else if (name.startsWith("media/") && !e.isDirectory) {
                        val f = File(d, name)
                        f.parentFile?.mkdirs()
                        FileOutputStream(f).use { zip.copyTo(it) }
                    }
                }
            }
        }
        val p = ProjectCodec.decode(json ?: error("El paquete no contiene project.json"))
        val now = System.currentTimeMillis()
        val fixed = p.copy(id = id, updatedAt = now, assets = p.assets.map { a ->
            if (a.uri.startsWith("pkg:")) a.copy(uri = Uri.fromFile(File(d, a.uri.removePrefix("pkg:"))).toString()) else a
        })
        writeAtomic(File(d, PROJECT), ProjectCodec.encode(fixed))
        fixed
    }

    /** Writes a package into a folder chosen with the system picker (Drive, OneDrive, SD card...). */
    suspend fun backupTo(treeUri: Uri, p: Project): Uri = withContext(Dispatchers.IO) {
        val tree = DocumentFile.fromTreeUri(context, treeUri) ?: error("Carpeta no válida")
        val name = p.name.replace(Regex("[^A-Za-z0-9 _-]"), "_") + "_" + System.currentTimeMillis() + ".zaircut"
        val doc = tree.createFile("application/zip", name) ?: error("No se pudo crear el archivo de respaldo")
        exportPackage(p, doc.uri)
        doc.uri
    }

    suspend fun listBackups(treeUri: Uri): List<DocumentFile> = withContext(Dispatchers.IO) {
        DocumentFile.fromTreeUri(context, treeUri)?.listFiles()?.filter { it.name?.endsWith(".zaircut") == true }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun projectsBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use {
            it.write(text.toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    companion object {
        const val PROJECT = "project.json"
        const val AUTOSAVE = "autosave.json"
        const val BAK = ".bak"
        const val THUMB = "thumb.jpg"
    }
}
