package com.labos.labconnect.agent

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions

/**
 * Files only the agent's own user can read (guide §11.2): mode 700 for a folder and 600 for a file
 * on Linux and macOS, and an access list that names only the owner on Windows.
 */
internal object OwnerOnly {
    /** [directory], made if need be, open to its owner only. */
    fun directory(directory: Path): Path {
        Files.createDirectories(directory)
        restrict(directory, isDirectory = true)
        return directory
    }

    /** Writes [bytes] to [file] in one step, so a reader never sees half of it, open to its owner only. */
    fun write(
        file: Path,
        bytes: ByteArray,
    ) {
        val folder = directory(file.toAbsolutePath().parent)
        val temporary = Files.createTempFile(folder, ".${file.fileName}", ".tmp")
        try {
            restrict(temporary, isDirectory = false)
            Files.write(temporary, bytes)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** Makes [file], if need be, open to its owner only, for appending to. */
    fun create(file: Path): Path {
        directory(file.toAbsolutePath().parent)
        if (!Files.exists(file)) Files.createFile(file)
        restrict(file, isDirectory = false)
        return file
    }

    private fun restrict(
        path: Path,
        isDirectory: Boolean,
    ) {
        val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
        if (posix != null) {
            posix.setPermissions(PosixFilePermissions.fromString(if (isDirectory) "rwx------" else "rw-------"))
            return
        }
        val acl =
            checkNotNull(Files.getFileAttributeView(path, AclFileAttributeView::class.java)) {
                "The file system can't keep $path to its owner"
            }
        acl.acl =
            listOf(
                AclEntry
                    .newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(acl.owner)
                    .setPermissions(AclEntryPermission.entries.toSet())
                    .build(),
            )
    }
}
