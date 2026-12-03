package com.example.sdk

import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

object ArchiveExtractor {

    suspend fun extractTermuxBootstrap(
        zipFile: File,
        prefixDir: File,
        onProgress: (Float, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!prefixDir.exists()) prefixDir.mkdirs()
        val symlinks = mutableListOf<Pair<String, String>>()
        val canonicalRoot = prefixDir.canonicalPath

        ZipFile.builder().setFile(zipFile).get().use { zf ->
            val entries = zf.entries.toList()
            val total = entries.size.coerceAtLeast(1)
            entries.forEachIndexed { index, entry ->
                val name = entry.name
                if (name == "SYMLINKS.txt") {
                    zf.getInputStream(entry).bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            val parts = line.split("\u2190")
                            if (parts.size == 2) {
                                symlinks.add(parts[0] to parts[1])
                            }
                        }
                    }
                } else {
                    val outFile = File(prefixDir, name)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Blocked zip path traversal: $name")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        zf.getInputStream(entry).use { input ->
                            FileOutputStream(outFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        applyExecutableIfNeeded(outFile, entry)
                    }
                }
                if (index % 25 == 0 || index == total - 1) {
                    onProgress((index + 1).toFloat() / total.toFloat(), "Extracting ${entry.name.substringAfterLast('/')}")
                }
            }
        }

        // Process SYMLINKS.txt
        onProgress(0.95f, "Creating ${symlinks.size} POSIX symlinks...")
        symlinks.forEach { (target, linkRelPath) ->
            val linkFile = File(prefixDir, linkRelPath)
            if (linkFile.canonicalPath.startsWith(canonicalRoot)) {
                linkFile.parentFile?.mkdirs()
                if (linkFile.exists()) linkFile.delete()
                try {
                    Os.symlink(target, linkFile.absolutePath)
                } catch (_: Exception) {
                    // Fallback if filesystem restricts symlinks
                }
            }
        }

        // Ensure bin/* and lib/*.so are executable
        ensureDirectoryExecutables(File(prefixDir, "bin"))
        ensureDirectoryExecutables(File(prefixDir, "libexec"))
        ensureDirectoryExecutables(File(prefixDir, "lib/apt/methods"))
        onProgress(1f, "Bootstrap extracted")
    }

    suspend fun extractZip(
        zipFile: File,
        targetDir: File,
        stripTopLevelDir: String? = null,
        onProgress: (Float, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!targetDir.exists()) targetDir.mkdirs()
        val canonicalRoot = targetDir.canonicalPath

        ZipFile.builder().setFile(zipFile).get().use { zf ->
            val entries = zf.entries.toList()
            val total = entries.size.coerceAtLeast(1)
            entries.forEachIndexed { index, entry ->
                val relativeName = if (stripTopLevelDir != null && entry.name.startsWith("$stripTopLevelDir/")) {
                    entry.name.removePrefix("$stripTopLevelDir/")
                } else {
                    entry.name
                }
                if (relativeName.isNotEmpty()) {
                    val outFile = File(targetDir, relativeName)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Blocked zip path traversal: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        if (entry.isUnixSymlink) {
                            val linkTarget = zf.getUnixSymlink(entry)
                            if (outFile.exists()) outFile.delete()
                            try {
                                Os.symlink(linkTarget, outFile.absolutePath)
                            } catch (_: Exception) {
                            }
                        } else {
                            zf.getInputStream(entry).use { input ->
                                FileOutputStream(outFile).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            applyExecutableIfNeeded(outFile, entry)
                        }
                    }
                }
                if (index % 20 == 0 || index == total - 1) {
                    onProgress((index + 1).toFloat() / total.toFloat(), "Extracting ${entry.name.substringAfterLast('/')}")
                }
            }
        }
        onProgress(1f, "Extraction complete")
    }

    suspend fun extractTarArchive(
        archiveFile: File,
        targetDir: File,
        isXz: Boolean,
        onProgress: (Float, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!targetDir.exists()) targetDir.mkdirs()
        val totalBytes = archiveFile.length().coerceAtLeast(1L)
        val pendingHardLinks = mutableListOf<Pair<File, File>>()
        var detectedWrapperPrefix: String? = null
        var wrapperChecked = false

        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 65536).use { bis ->
                val decompressed = if (isXz) {
                    XZCompressorInputStream(bis)
                } else {
                    GzipCompressorInputStream(bis)
                }
                decompressed.use { compIn ->
                    TarArchiveInputStream(compIn).use { tarIn ->
                        var entry: TarArchiveEntry?
                        var count = 0
                        while (tarIn.nextEntry.also { entry = it } != null) {
                            val current = entry ?: continue
                            var cleanName = normalizeTarPath(current.name)
                            if (cleanName.isEmpty()) continue

                            if (!wrapperChecked) {
                                val firstSeg = cleanName.substringBefore('/')
                                if (current.isDirectory &&
                                    !cleanName.contains('/') &&
                                    firstSeg !in STANDARD_LINUX_ROOT_DIRS
                                ) {
                                    detectedWrapperPrefix = "$firstSeg/"
                                    wrapperChecked = true
                                    continue
                                }
                                wrapperChecked = true
                            }
                            detectedWrapperPrefix?.let { prefix ->
                                if (cleanName == prefix.trimEnd('/')) {
                                    cleanName = ""
                                } else if (cleanName.startsWith(prefix)) {
                                    cleanName = cleanName.removePrefix(prefix)
                                }
                            }
                            if (cleanName.isEmpty()) continue

                            val segments = cleanName.split('/')
                            if (segments.any { it == ".." }) {
                                throw SecurityException("Blocked tar path traversal: ${current.name}")
                            }

                            val outFile = File(targetDir, cleanName)
                            when {
                                current.isDirectory -> {
                                    ensureDirResolvingSymlinks(outFile, targetDir)
                                    val safeMode = current.mode and 0b111_111_111
                                    if (safeMode > 0) {
                                        try {
                                            Os.chmod(outFile.absolutePath, safeMode)
                                        } catch (_: Throwable) {
                                        }
                                    }
                                }
                                current.isSymbolicLink -> {
                                    ensureDirResolvingSymlinks(outFile.parentFile, targetDir)
                                    removeExistingPath(outFile)
                                    try {
                                        Os.symlink(current.linkName, outFile.absolutePath)
                                    } catch (_: Throwable) {
                                    }
                                }
                                current.isLink -> {
                                    var cleanTarget = normalizeTarPath(current.linkName)
                                    detectedWrapperPrefix?.let { prefix ->
                                        if (cleanTarget.startsWith(prefix)) {
                                            cleanTarget = cleanTarget.removePrefix(prefix)
                                        }
                                    }
                                    if (cleanTarget.isNotEmpty() && !cleanTarget.split('/').any { it == ".." }) {
                                        pendingHardLinks.add(File(targetDir, cleanTarget) to outFile)
                                    }
                                }
                                current.isFile -> {
                                    ensureDirResolvingSymlinks(outFile.parentFile, targetDir)
                                    removeExistingPath(outFile)
                                    FileOutputStream(outFile).use { output ->
                                        tarIn.copyTo(output)
                                    }
                                    try {
                                        val safeMode = current.mode and 0b111_111_111
                                        if (safeMode > 0) {
                                            Os.chmod(outFile.absolutePath, safeMode)
                                        } else if (outFile.parentFile?.name in setOf("bin", "sbin", "libexec")) {
                                            Os.chmod(outFile.absolutePath, 0b111_101_101) // 0755
                                        }
                                    } catch (_: Throwable) {
                                        if (outFile.parentFile?.name in setOf("bin", "sbin", "libexec")) {
                                            outFile.setExecutable(true, false)
                                        }
                                    }
                                }
                                // Skip block/char device nodes & FIFOs cleanly (proot binds /dev, /proc, /sys)
                            }
                            count++
                            if (count % 60 == 0) {
                                val fraction = (tarIn.bytesRead.toFloat() / (totalBytes * 3.2f)).coerceIn(0f, 0.96f)
                                onProgress(fraction, "Unpacking ${cleanName.substringAfterLast('/')}")
                            }
                        }
                    }
                }
            }
        }

        // Materialize tar hard links cleanly (fallback to file copy if link fails)
        pendingHardLinks.forEach { (linkTarget, linkDest) ->
            try {
                if (linkTarget.exists()) {
                    ensureDirResolvingSymlinks(linkDest.parentFile, targetDir)
                    removeExistingPath(linkDest)
                    try {
                        Os.link(linkTarget.canonicalPath, linkDest.absolutePath)
                    } catch (_: Throwable) {
                        if (linkTarget.isFile) {
                            linkTarget.copyTo(linkDest, overwrite = true)
                            if (linkTarget.canExecute()) linkDest.setExecutable(true, false)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        onProgress(1f, "Archive unpacked")
    }

    private fun normalizeTarPath(rawName: String): String {
        var p = rawName.replace('\\', '/')
        while (p.startsWith("./")) {
            p = p.removePrefix("./")
        }
        p = p.trimStart('/').trimEnd('/')
        return if (p == ".") "" else p
    }

    private fun removeExistingPath(path: File) {
        try {
            val st = Os.lstat(path.absolutePath)
            if (android.system.OsConstants.S_ISDIR(st.st_mode)) {
                path.deleteRecursively()
            } else {
                Os.remove(path.absolutePath)
            }
        } catch (_: Throwable) {
            if (path.exists()) path.deleteRecursively()
        }
    }

    private fun ensureDirResolvingSymlinks(dir: File?, rootDir: File) {
        if (dir == null) return
        val rootPath = rootDir.absolutePath
        if (dir.absolutePath == rootPath) {
            if (!rootDir.exists()) rootDir.mkdirs()
            return
        }
        val rel = dir.absolutePath.removePrefix(rootPath).trimStart('/')
        if (rel.isEmpty()) return
        var current = rootDir
        for (segment in rel.split('/')) {
            if (segment.isEmpty()) continue
            val next = File(current, segment)
            val lstat = try {
                Os.lstat(next.absolutePath)
            } catch (_: Throwable) {
                null
            }
            if (lstat != null) {
                if (android.system.OsConstants.S_ISLNK(lstat.st_mode)) {
                    val target = try {
                        Os.readlink(next.absolutePath)
                    } catch (_: Throwable) {
                        null
                    }
                    if (!target.isNullOrEmpty()) {
                        val resolved = if (target.startsWith("/")) {
                            File(rootDir, target.trimStart('/'))
                        } else {
                            File(current, target).canonicalFile
                        }
                        if (!resolved.exists()) resolved.mkdirs()
                        current = resolved
                        continue
                    }
                } else if (!android.system.OsConstants.S_ISDIR(lstat.st_mode)) {
                    Os.remove(next.absolutePath)
                    next.mkdirs()
                }
            } else {
                next.mkdirs()
            }
            current = next
        }
    }

    private val STANDARD_LINUX_ROOT_DIRS = setOf(
        "bin", "boot", "dev", "etc", "home", "lib", "lib64",
        "media", "mnt", "opt", "proc", "root", "run", "sbin",
        "srv", "sys", "tmp", "usr", "var"
    )

    suspend fun extractTermuxDeb(
        debFile: File,
        prefixDir: File,
        homeDir: File,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        if (!prefixDir.exists()) prefixDir.mkdirs()
        if (!homeDir.exists()) homeDir.mkdirs()
        val canonicalPrefix = prefixDir.canonicalPath
        val canonicalHome = homeDir.canonicalPath

        val termuxUsrPrefixes = listOf(
            "data/data/com.termux/files/usr/",
            "data/data/com.termux/files/usr"
        )
        val termuxHomePrefixes = listOf(
            "data/data/com.termux/files/home/",
            "data/data/com.termux/files/home"
        )

        var foundDataArchive = false
        FileInputStream(debFile).use { fis ->
            BufferedInputStream(fis, 65536).use { bis ->
                ArArchiveInputStream(bis).use { arIn ->
                    var arEntry = arIn.nextEntry
                    while (arEntry != null) {
                        val entryName = arEntry.name.trim()
                        if (entryName.startsWith("data.tar")) {
                            foundDataArchive = true
                            val tarStream: InputStream = when {
                                entryName.endsWith(".xz") -> XZCompressorInputStream(arIn)
                                entryName.endsWith(".gz") -> GzipCompressorInputStream(arIn)
                                entryName.endsWith(".bz2") -> BZip2CompressorInputStream(arIn)
                                entryName == "data.tar" -> arIn
                                else -> throw IOException("Unsupported .deb payload format: $entryName in ${debFile.name}")
                            }

                            val pendingHardLinks = mutableListOf<Pair<File, File>>()
                            TarArchiveInputStream(tarStream).use { tarIn ->
                                var current: TarArchiveEntry?
                                var count = 0
                                while (tarIn.nextEntry.also { current = it } != null) {
                                    val entry = current ?: continue
                                    val normalized = entry.name.trimStart('.', '/')
                                    val (targetBase, canonicalBase, relPath) = resolveDebTarget(
                                        normalized,
                                        prefixDir,
                                        canonicalPrefix,
                                        homeDir,
                                        canonicalHome,
                                        termuxUsrPrefixes,
                                        termuxHomePrefixes
                                    ) ?: continue

                                    val outFile = File(targetBase, relPath)
                                    if (!outFile.canonicalPath.startsWith(canonicalBase)) {
                                        throw SecurityException("Blocked deb path traversal: ${entry.name}")
                                    }

                                    when {
                                        entry.isDirectory -> outFile.mkdirs()
                                        entry.isSymbolicLink -> {
                                            outFile.parentFile?.mkdirs()
                                            if (outFile.exists()) outFile.delete()
                                            val rewrittenLink = entry.linkName
                                                .replace("/data/data/com.termux/files/usr", prefixDir.absolutePath)
                                                .replace("/data/data/com.termux/files/home", homeDir.absolutePath)
                                            try {
                                                Os.symlink(rewrittenLink, outFile.absolutePath)
                                            } catch (_: Throwable) {
                                            }
                                        }
                                        entry.isLink -> {
                                            val linkNorm = entry.linkName.trimStart('.', '/')
                                            val targetInfo = resolveDebTarget(
                                                linkNorm,
                                                prefixDir,
                                                canonicalPrefix,
                                                homeDir,
                                                canonicalHome,
                                                termuxUsrPrefixes,
                                                termuxHomePrefixes
                                            )
                                            if (targetInfo != null) {
                                                val linkTargetFile = File(targetInfo.first, targetInfo.third)
                                                pendingHardLinks.add(linkTargetFile to outFile)
                                            }
                                        }
                                        entry.isFile -> {
                                            outFile.parentFile?.mkdirs()
                                            if (outFile.exists()) outFile.delete()
                                            FileOutputStream(outFile).use { output ->
                                                tarIn.copyTo(output)
                                            }
                                            applyDebFilePermissions(outFile, entry.mode)
                                        }
                                    }
                                    count++
                                    if (count % 50 == 0) {
                                        onProgress(0.5f, "Unpacking ${outFile.name}")
                                    }
                                }
                            }

                            pendingHardLinks.forEach { (targetFile, linkFile) ->
                                if (targetFile.exists()) {
                                    linkFile.parentFile?.mkdirs()
                                    if (linkFile.exists()) linkFile.delete()
                                    try {
                                        Os.link(targetFile.absolutePath, linkFile.absolutePath)
                                    } catch (_: Throwable) {
                                        try {
                                            targetFile.copyTo(linkFile, overwrite = true)
                                            applyDebFilePermissions(linkFile, 0b111_101_101)
                                        } catch (_: Throwable) {
                                        }
                                    }
                                }
                            }
                            break
                        }
                        arEntry = arIn.nextEntry
                    }
                }
            }
        }
        if (!foundDataArchive) {
            throw IOException("No data.tar archive found inside ${debFile.name}")
        }
        onProgress(1f, "Installed ${debFile.name}")
    }

    private fun resolveDebTarget(
        normalizedPath: String,
        prefixDir: File,
        canonicalPrefix: String,
        homeDir: File,
        canonicalHome: String,
        usrPrefixes: List<String>,
        homePrefixes: List<String>
    ): Triple<File, String, String>? {
        for (p in usrPrefixes) {
            if (normalizedPath.startsWith(p)) {
                val rel = normalizedPath.removePrefix(p).trimStart('/')
                return if (rel.isEmpty()) null else Triple(prefixDir, canonicalPrefix, rel)
            }
        }
        for (p in homePrefixes) {
            if (normalizedPath.startsWith(p)) {
                val rel = normalizedPath.removePrefix(p).trimStart('/')
                return if (rel.isEmpty()) null else Triple(homeDir, canonicalHome, rel)
            }
        }
        return null
    }

    private fun applyDebFilePermissions(outFile: File, tarMode: Int) {
        val isExecPath = outFile.path.contains("/bin/") ||
            outFile.path.contains("/libexec/") ||
            outFile.path.contains("/lib/jvm/") && outFile.parentFile?.name == "bin" ||
            outFile.name.endsWith(".so") ||
            outFile.name.contains(".so.")
        val effectiveMode = when {
            tarMode > 0 -> tarMode and 0xFFF
            isExecPath -> 0b111_101_101
            else -> 0b110_100_100
        }
        try {
            Os.chmod(outFile.absolutePath, effectiveMode)
        } catch (_: Throwable) {
            if ((effectiveMode and 0b001_000_000) != 0 || isExecPath) {
                outFile.setExecutable(true, false)
            }
        }
    }

    private fun applyExecutableIfNeeded(outFile: File, entry: ZipArchiveEntry) {
        val unixMode = entry.unixMode
        val isExecByMode = (unixMode and 0b001_000_000) != 0
        val inExecDir = outFile.path.contains("/bin/") ||
            outFile.path.contains("/libexec/") ||
            outFile.path.contains("/lib/apt/methods/") ||
            outFile.name.endsWith(".so")
        if (isExecByMode || inExecDir) {
            try {
                Os.chmod(outFile.absolutePath, if (unixMode > 0) unixMode and 0xFFF else 0b111_101_101)
            } catch (_: Exception) {
                outFile.setExecutable(true, false)
            }
        }
    }

    private fun ensureDirectoryExecutables(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.walkTopDown().forEach { file ->
            if (file.isFile) {
                try {
                    Os.chmod(file.absolutePath, 0b111_101_101)
                } catch (_: Exception) {
                    file.setExecutable(true, false)
                }
            }
        }
    }
}
