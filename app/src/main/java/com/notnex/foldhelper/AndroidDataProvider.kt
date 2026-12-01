package com.notnex.foldhelper

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException

/**
 * Android/data и Android/obb для системных «Файлов» и любого SAF-менеджера: служба Shizuku (uid shell) этим папкам доступна.
 * Идентификатор документа — путь от /storage/emulated/0/Android: «data/com.foo/files/a.txt», корни — «data» и «obb».
 * Вызовы приходят на потоках binder, поэтому блокирующий [Shell.files] здесь уместен.
 */
class AndroidDataProvider : DocumentsProvider() {

    private val authority: String get() = authority(context!!)

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        for ((rootId, titleRes) in ROOTS) {
            cursor.newRow()
                .add(Root.COLUMN_ROOT_ID, rootId)
                .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                .add(Root.COLUMN_TITLE, context!!.getString(titleRes))
                .add(Root.COLUMN_DOCUMENT_ID, rootId)
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val path = pathOf(documentId)
        if (documentId in ROOTS) {
            // Корень показывается и без Shizuku: ошибка будет видна уже внутри папки
            addRow(cursor, documentId, Entry(true, 0, 0, context!!.getString(ROOTS.getValue(documentId))))
            return cursor
        }
        val entry = shellOrThrow { parse(it.stat(path)) } ?: throw FileNotFoundException(documentId)
        addRow(cursor, documentId, entry)
        return cursor
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<String>?, sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val path = pathOf(parentDocumentId)
        try {
            val children = shell { service ->
                val all = ArrayList<String>()
                while (true) {
                    val page = service.listDir(path, all.size, LIST_PAGE) ?: break
                    all += page
                    if (page.size < LIST_PAGE) break
                }
                all
            }.mapNotNull { parse(it) }
                .sortedWith(compareBy<Entry>({ !it.directory }, { it.name.lowercase() }))
            for (child in children) addRow(cursor, "$parentDocumentId/${child.name}", child)
        } catch (e: ShellUnavailable) {
            cursor.extras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, e.message) }
        }
        cursor.setNotificationUri(context!!.contentResolver, DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId))
        return cursor
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val path = pathOf(documentId)
        return shellOrThrow { it.openFile(path, mode) } ?: throw FileNotFoundException(documentId)
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val directory = mimeType == Document.MIME_TYPE_DIR
        val name = displayName.replace('/', '_').trim().ifEmpty { throw FileNotFoundException(displayName) }
        val parentPath = pathOf(parentDocumentId)
        val created = shellOrThrow { service ->
            var candidate = name
            var index = 1
            while (service.stat("$parentPath/$candidate") != null) candidate = numbered(name, index++, directory)
            if (service.createFile("$parentPath/$candidate", directory)) candidate else null
        } ?: throw FileNotFoundException(context!!.getString(R.string.files_op_failed))
        notifyChildren(parentDocumentId)
        return "$parentDocumentId/$created"
    }

    override fun deleteDocument(documentId: String) {
        val path = pathOf(documentId)
        if (documentId in ROOTS) throw FileNotFoundException(documentId)
        if (!shellOrThrow { it.deletePath(path) }) throw FileNotFoundException(context!!.getString(R.string.files_op_failed))
        notifyChildren(parentOf(documentId))
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val path = pathOf(documentId)
        if (documentId in ROOTS) throw FileNotFoundException(documentId)
        val name = displayName.replace('/', '_').trim().ifEmpty { throw FileNotFoundException(displayName) }
        val parent = parentOf(documentId)
        val newId = "$parent/$name"
        val renamed = shellOrThrow { it.renamePath(path, pathOf(newId)) }
        if (!renamed) throw FileNotFoundException(context!!.getString(R.string.files_op_failed))
        notifyChildren(parent)
        return newId
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        pathOf(parentDocumentId)
        pathOf(documentId)
        return documentId.startsWith("$parentDocumentId/")
    }

    override fun getDocumentType(documentId: String): String {
        if (documentId in ROOTS) return Document.MIME_TYPE_DIR
        val path = pathOf(documentId)
        val entry = shellOrThrow { parse(it.stat(path)) } ?: throw FileNotFoundException(documentId)
        return mimeOf(entry)
    }

    /** Запись из службы: "d|размер|mtime|имя"; имя последним, поэтому в нём может быть «|». */
    private class Entry(val directory: Boolean, val size: Long, val modified: Long, val name: String)

    private fun parse(line: String?): Entry? {
        val parts = line?.split('|', limit = 4) ?: return null
        if (parts.size < 4) return null
        return Entry(parts[0] == "d", parts[1].toLongOrNull() ?: 0, parts[2].toLongOrNull() ?: 0, parts[3])
    }

    private fun addRow(cursor: MatrixCursor, documentId: String, entry: Entry) {
        val flags = if (entry.directory) {
            if (documentId in ROOTS) Document.FLAG_DIR_SUPPORTS_CREATE
            else Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        } else {
            Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        }
        cursor.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, documentId)
            .add(Document.COLUMN_MIME_TYPE, mimeOf(entry))
            .add(Document.COLUMN_DISPLAY_NAME, entry.name)
            .add(Document.COLUMN_LAST_MODIFIED, entry.modified.takeIf { it > 0 })
            .add(Document.COLUMN_FLAGS, flags)
            .add(Document.COLUMN_SIZE, if (entry.directory) null else entry.size)
    }

    private fun mimeOf(entry: Entry): String {
        if (entry.directory) return Document.MIME_TYPE_DIR
        val extension = entry.name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    /** «name (1).ext» для файла, «name (1)» для папки. */
    private fun numbered(name: String, index: Int, directory: Boolean): String {
        val dot = name.lastIndexOf('.')
        return if (directory || dot <= 0) "$name ($index)" else "${name.substring(0, dot)} ($index)${name.substring(dot)}"
    }

    private fun parentOf(documentId: String) = documentId.substringBeforeLast('/')

    private fun notifyChildren(parentDocumentId: String) {
        context!!.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId), null)
    }

    /** Абсолютный путь по идентификатору; чужие корни и сегменты «..» отклоняются. */
    private fun pathOf(documentId: String): String {
        val segments = documentId.split('/')
        if (segments[0] !in ROOTS || segments.any { it == ".." || it == "." || it.isEmpty() }) throw FileNotFoundException(documentId)
        return "$BASE/$documentId"
    }

    private fun <T> shell(block: (IShellService) -> T): T = Shell.files(context!!, block)

    /** Для операций, где ошибка Shizuku должна дойти до пользователя как FileNotFoundException с понятным текстом. */
    private fun <T> shellOrThrow(block: (IShellService) -> T): T = try {
        shell(block)
    } catch (e: ShellUnavailable) {
        throw FileNotFoundException(e.message)
    }

    companion object {
        private const val BASE = "/storage/emulated/0/Android"

        /** Записей за одну транзакцию binder: около 100 байт каждая, с запасом до лимита в 1 МБ. */
        private const val LIST_PAGE = 500

        /** rootId (он же идентификатор корневого документа) → название. */
        private val ROOTS = linkedMapOf("data" to R.string.root_android_data, "obb" to R.string.root_android_obb)

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE, Root.COLUMN_DOCUMENT_ID,
        )
        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
        )

        fun authority(context: android.content.Context): String = context.packageName + ".androiddata"

        /** Корень для системных «Файлов». */
        fun rootUri(context: android.content.Context, rootId: String): Uri = DocumentsContract.buildRootUri(authority(context), rootId)

        fun documentUri(context: android.content.Context, documentId: String): Uri =
            DocumentsContract.buildDocumentUri(authority(context), documentId)
    }
}
