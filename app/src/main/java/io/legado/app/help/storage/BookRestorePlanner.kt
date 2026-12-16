package io.legado.app.help.storage

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.domain.model.BookMatchKey
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isType
import java.io.File
import java.net.URI

internal data class BookRestorePlan(
    val booksToUpdate: List<Book>,
    val booksToInsert: List<Book>,
    val booksToDelete: List<Book>,
    /** 备份里的旧 bookUrl 到当前书架上 bookUrl 的迁移映射（用于章节缓存与封面文件迁移）。 */
    val bookUrlRemap: Map<String, String> = emptyMap(),
) {
    val booksToUpsert: List<Book>
        get() = booksToUpdate + booksToInsert
}

internal enum class LocalBookLocationStatus {
    Available,
    Missing,
    /** 存储离线、权限失效等原因导致无法确认，不能据此删除书籍。 */
    Unknown,
}

/**
 * 规划书架恢复操作，避免旧备份中的本地文件旧路径生成重复书籍。
 */
internal fun planBookRestore(
    restoredBooks: List<Book>,
    existingBooks: List<Book>,
    ignoreLocalBook: Boolean,
    locationStatus: (String) -> LocalBookLocationStatus,
    normalizeLocation: (String) -> String = ::normalizeLocalBookLocation,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BookRestorePlan {
    val existingBookUrls = existingBooks.mapTo(hashSetOf()) { it.bookUrl }
    val activeBooks = existingBooks.associateByTo(linkedMapOf()) { it.bookUrl }
    val booksToUpsert = linkedMapOf<String, Book>()
    val booksToDelete = linkedMapOf<String, Book>()
    val bookUrlRemap = linkedMapOf<String, String>()
    val locationStatusCache = hashMapOf<String, LocalBookLocationStatus>()
    // 路径归一化要访问文件系统（canonicalPath），书多时逐本重复算会退化成 O(n²)。
    // 每个 URL 只归一化一次，后续全部走内存索引。
    val normalizedUrlCache = hashMapOf<String, String>()
    fun cachedNormalize(url: String): String =
        normalizedUrlCache.getOrPut(url) { normalizeLocation(url) }

    // 本地书按归一化路径归类；增删时同步维护，替代对 activeBooks 的全量 filter。
    val localByLocation = hashMapOf<String, MutableList<Book>>()
    fun indexLocal(book: Book) {
        if (!book.isLocal) return
        localByLocation.getOrPut(cachedNormalize(book.bookUrl)) { arrayListOf() }.add(book)
    }
    fun unindexLocal(book: Book) {
        if (!book.isLocal) return
        val location = cachedNormalize(book.bookUrl)
        val list = localByLocation[location] ?: return
        list.remove(book)
        if (list.isEmpty()) localByLocation.remove(location)
    }
    // 迁移副本索引：(文件名, 书名, 作者) 完全相同的本地书，替代全量 filter 查副本。
    val relocatedByKey = hashMapOf<RelocationKey, MutableList<Book>>()
    fun relocatedKeyOf(book: Book): RelocationKey? {
        if (!book.isLocal || book.originName.isBlank() || book.name.isBlank()) return null
        return RelocationKey(book.originName, book.name, book.author)
    }
    fun indexRelocated(book: Book) {
        val key = relocatedKeyOf(book) ?: return
        relocatedByKey.getOrPut(key) { arrayListOf() }.add(book)
    }
    fun unindexRelocated(book: Book) {
        val key = relocatedKeyOf(book) ?: return
        val list = relocatedByKey[key] ?: return
        list.remove(book)
        if (list.isEmpty()) relocatedByKey.remove(key)
    }
    fun addActive(book: Book) {
        activeBooks[book.bookUrl] = book
        indexLocal(book)
        indexRelocated(book)
    }
    fun removeActive(book: Book) {
        activeBooks.remove(book.bookUrl)
        unindexLocal(book)
        unindexRelocated(book)
    }
    existingBooks.forEach(::addActive)

    fun cachedLocationStatus(bookUrl: String): LocalBookLocationStatus =
        locationStatusCache.getOrPut(bookUrl) { locationStatus(bookUrl) }

    val restoredToPlan = filterConflictingOnlineBooks(restoredBooks, existingBooks)
    var processed = 0
    val totalToPlan = restoredToPlan.size
    restoredToPlan.forEach { restoredBook ->
        processed += 1
        onProgress(processed, totalToPlan)
        if (ignoreLocalBook && restoredBook.isLocal) return@forEach

        val resolution = if (restoredBook.isLocal) {
            resolveLocalBookTarget(
                restoredBook = restoredBook,
                exactBook = activeBooks[restoredBook.bookUrl],
                localBooksAt = { location ->
                    localByLocation[location] ?: emptyList()
                },
                relocatedCandidatesOf = { book ->
                    relocatedKeyOf(book)?.let { relocatedByKey[it] } ?: emptyList()
                },
                locationStatus = ::cachedLocationStatus,
                normalizeLocation = ::cachedNormalize,
            )
        } else {
            LocalBookResolution(restoredBook.bookUrl, emptySet())
        }

        resolution.duplicateBookUrls.forEach duplicateLoop@{ duplicateBookUrl ->
            val duplicateBook = activeBooks[duplicateBookUrl] ?: return@duplicateLoop
            booksToUpsert.remove(duplicateBookUrl)
            if (duplicateBookUrl in existingBookUrls) {
                booksToDelete[duplicateBookUrl] = duplicateBook
            }
            removeActive(duplicateBook)
        }

        val restoredForSave = restoredBook.copy(bookUrl = resolution.targetBookUrl)
        if (restoredBook.bookUrl != restoredForSave.bookUrl) {
            bookUrlRemap[restoredBook.bookUrl] = restoredForSave.bookUrl
        }
        booksToDelete.remove(restoredForSave.bookUrl)
        booksToUpsert[restoredForSave.bookUrl] = restoredForSave
        // 覆盖同 URL 的旧记录：先从索引里摘掉旧对象再加入新对象，避免索引里留下旧引用
        activeBooks[restoredForSave.bookUrl]?.let(::removeActive)
        addActive(restoredForSave)
    }

    val (booksToUpdate, booksToInsert) = booksToUpsert.values.partition {
        it.bookUrl in existingBookUrls
    }
    return BookRestorePlan(
        booksToUpdate = booksToUpdate,
        booksToInsert = booksToInsert,
        booksToDelete = booksToDelete.values.toList(),
        bookUrlRemap = bookUrlRemap,
    )
}

private data class RelocationKey(
    val originName: String,
    val name: String,
    val author: String,
)

/**
 * 快照无法区分换源和另一设备独立入架。同作品已有在架副本时，只恢复已在架的 URL。
 * 本机只有临时副本时，可以恢复备份里唯一的在架副本，并保留其他 URL 的临时进度。
 */
private fun filterConflictingOnlineBooks(
    restoredBooks: List<Book>,
    existingBooks: List<Book>,
): List<Book> {
    val existingOnlineByUrl = existingBooks.filterNot { it.isLocal }.associateBy { it.bookUrl }
    val existingGroups = existingOnlineByUrl.values
        .mapNotNull { book -> onlineWorkKeyOf(book)?.let { it to book } }
        .groupBy({ it.first }, { it.second })
    val shelvedBackupUrls = restoredBooks
        .filterNot { it.isType(BookType.notShelf) }
        .mapNotNull { book -> onlineWorkKeyOf(book)?.let { it to book.bookUrl } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, urls) -> urls.toSet() }

    return restoredBooks.filter { restoredBook ->
        if (restoredBook.isLocal) return@filter true
        val isTemporary = restoredBook.isType(BookType.notShelf)
        val existingIsTemporary = existingOnlineByUrl[restoredBook.bookUrl]?.isType(BookType.notShelf)
        // URL 一致时沿用恢复，备份临时行不把本机在架书移出书架。
        if (existingIsTemporary == false) return@filter !isTemporary

        val key = onlineWorkKeyOf(restoredBook) ?: return@filter true
        val existingGroup = existingGroups[key] ?: return@filter true
        val backupUrls = shelvedBackupUrls[key].orEmpty()
        if (isTemporary) {
            return@filter existingIsTemporary == true && backupUrls.isEmpty()
        }
        backupUrls.singleOrNull() == restoredBook.bookUrl &&
            existingGroup.all { it.isType(BookType.notShelf) }
    }
}

private data class OnlineWorkKey(
    val nameKey: String,
    val authorKey: String,
    val categoryBits: Int,
)

private fun onlineWorkKeyOf(book: Book): OnlineWorkKey? {
    if (book.isLocal) return null
    val nameKey = BookMatchKey.of(book.name)
    val authorKey = BookMatchKey.of(book.author)
    if (nameKey.isBlank() || authorKey.isBlank()) return null
    return OnlineWorkKey(
        nameKey = nameKey,
        authorKey = authorKey,
        categoryBits = book.type and (BookType.allBookType or BookType.video),
    )
}

private data class LocalBookResolution(
    val targetBookUrl: String,
    val duplicateBookUrls: Set<String>,
)

private fun resolveLocalBookTarget(
    restoredBook: Book,
    exactBook: Book?,
    localBooksAt: (normalizedLocation: String) -> List<Book>,
    relocatedCandidatesOf: (Book) -> List<Book>,
    locationStatus: (String) -> LocalBookLocationStatus,
    normalizeLocation: (String) -> String,
): LocalBookResolution {
    val restoredLocation = normalizeLocation(restoredBook.bookUrl)
    val sameLocationBooks = localBooksAt(restoredLocation)
    val hasSameLocationAlias = sameLocationBooks.any { it.bookUrl != restoredBook.bookUrl }
    if (sameLocationBooks.isNotEmpty() &&
        (locationStatus(restoredBook.bookUrl) == LocalBookLocationStatus.Available ||
                hasSameLocationAlias)
    ) {
        val targetBook = exactBook
            ?: sameLocationBooks.firstOrNull {
                locationStatus(it.bookUrl) == LocalBookLocationStatus.Available
            }
            ?: sameLocationBooks.first()
        return LocalBookResolution(
            targetBookUrl = targetBook.bookUrl,
            duplicateBookUrls = sameLocationBooks
                .asSequence()
                .map { it.bookUrl }
                .filterNot { it == targetBook.bookUrl }
                .toSet(),
        )
    }

    val compatibleBooks = relocatedCandidatesOf(restoredBook)
    val candidateBookUrls = buildSet {
        add(restoredBook.bookUrl)
        compatibleBooks.forEach { add(it.bookUrl) }
    }
    val candidateStatuses = candidateBookUrls.associateWith(locationStatus)
    val availableLocations = candidateStatuses
        .filterValues { it == LocalBookLocationStatus.Available }
        .keys
    val hasUnknownLocation = candidateStatuses.values.any {
        it == LocalBookLocationStatus.Unknown
    }
    if (!hasUnknownLocation && availableLocations.size == 1) {
        val targetBookUrl = availableLocations.single()
        return LocalBookResolution(
            targetBookUrl = targetBookUrl,
            duplicateBookUrls = compatibleBooks
                .asSequence()
                .map { it.bookUrl }
                .filterNot { it == targetBookUrl }
                .filter {
                    candidateStatuses[it] == LocalBookLocationStatus.Missing
                }
                .toSet(),
        )
    }

    return LocalBookResolution(
        targetBookUrl = exactBook?.bookUrl ?: restoredBook.bookUrl,
        duplicateBookUrls = emptySet(),
    )
}

internal fun normalizeLocalBookLocation(bookUrl: String): String {
    val value = bookUrl.trim()
    if (value.isEmpty()) return value
    if (value.startsWith("content://", ignoreCase = true)) return value
    val path = if (value.startsWith("file://", ignoreCase = true)) {
        runCatching { File(URI(value)).path }
            .getOrElse { value.substringAfter("file://") }
    } else {
        value
    }
    return runCatching { File(path).canonicalPath }
        .getOrElse { File(path).absolutePath }
}
