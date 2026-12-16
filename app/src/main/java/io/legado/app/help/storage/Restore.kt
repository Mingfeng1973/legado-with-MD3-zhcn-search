package io.legado.app.help.storage

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Environment
import com.google.gson.stream.JsonReader
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.BookSeries
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.DictRule
import io.legado.app.data.entities.HighlightRule
import io.legado.app.data.entities.HighlightTagRule
import io.legado.app.data.entities.HomepageCustomSet
import io.legado.app.data.entities.HomepageModule
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.RuleSub
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.data.entities.Server
import io.legado.app.data.entities.TagGroupRule
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordIdentity
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.readaloud.speech.HttpTtsCatalogParser
import io.legado.app.help.book.upType
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.SettingsWriter
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.help.config.parseReadStyleConfig
import io.legado.app.help.config.validateReadStyleConfigListForRestore
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.ui.book.read.ConfigUpdateAction
import io.legado.app.ui.book.read.ReadConfigUpdateBus
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isUri
import io.legado.app.utils.openInputStream
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.UUID

/**
 * 恢复
 */
object Restore : KoinComponent {

    private const val TAG = "Restore"
    // 阅读器当前只使用本地记录分区。旧版备份可能保留设备 Android ID，
    // 恢复时须归一化，否则同一本书会因 deviceId 不同而显示为两条记录。
    private const val LOCAL_READ_RECORD_DEVICE_ID = ""

    suspend fun restore(
        context: Context,
        uri: Uri,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        BackupRestoreLock.withLock {
            LogUtils.d(TAG, "开始恢复备份 uri:$uri")
            val unzipResult = kotlin.runCatching {
                FileUtils.delete(Backup.backupPath)
                if (uri.isContentScheme()) {
                    DocumentFile.fromSingleUri(context, uri)!!.openInputStream()!!.use {
                        ZipUtils.unZipToPath(it, Backup.backupPath)
                    }
                } else {
                    ZipUtils.unZipToPath(File(uri.path!!), Backup.backupPath)
                }
            }.onFailure {
                AppLog.put("复制解压文件出错\n${it.localizedMessage}", it)
            }
            if (unzipResult.isSuccess) {
                kotlin.runCatching {
                    restoreUnzipped(Backup.backupPath, onProgress)
                    LocalConfig.lastBackup = System.currentTimeMillis()
                }.onFailure {
                    appCtx.toastOnUi("恢复备份出错\n${it.localizedMessage}")
                    AppLog.put("恢复备份出错\n${it.localizedMessage}", it)
                }
            }
        }
    }

    suspend fun restoreLocked(
        path: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        BackupRestoreLock.withLock {
            restoreUnzipped(path, onProgress)
        }
    }

    internal suspend fun restoreUnzipped(
        path: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        restore(path, onProgress)
    }

    private suspend fun restore(
        path: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        // 进度按恢复阶段推进（每处理完一个备份文件/配置段算一步）
        var doneSteps = 0
        val totalSteps = 24
        fun report() {
            doneSteps += 1
            if (doneSteps <= totalSteps) onProgress(doneSteps, totalSteps)
        }
        onProgress(0, totalSteps)
        val aes = BackupAES()
        // 封面先恢复到位：下一步恢复书架时会按 bookUrl 重新计算 coverUrl，
        // 只要文件先落到 covers/ 下，所有本地书书架即刻显示封面，无需逐本打开解析。
        restoreLocalCovers(path)
        var bookUrlRemap: Map<String, String> = emptyMap()
        var restoredLocalBookUrls: Set<String> = emptySet()
        val hasChapterBackup = File(path, Backup.chaptersFileName).isFile
        fileToListT<Book>(path, "bookshelf.json")?.let {
            it.forEach { book ->
                book.upType()
            }
            val restorePlan = planBookRestore(
                restoredBooks = it,
                existingBooks = appDb.bookDao.all,
                ignoreLocalBook = BackupConfig.ignoreLocalBook,
                locationStatus = ::localBookLocationStatus,
            )
            bookUrlRemap = restorePlan.bookUrlRemap
            restoredLocalBookUrls = restorePlan.booksToUpsert
                .filter { book -> book.isLocal }
                .mapTo(hashSetOf()) { book -> book.bookUrl }
            if (hasChapterBackup) {
                // 目录缓存恢复后，把校验戳对齐到本机文件时间，避免 isLocalModified()
                // 把换机后文件时间变化误判为“文件更新过”而重新解析整本。
                restorePlan.booksToUpsert
                    .filter { book -> book.isLocal }
                    .forEach { book ->
                        LocalBook.getLastModified(book).getOrNull()?.let { modified ->
                            if (modified > book.latestChapterTime) {
                                book.latestChapterTime = modified
                            }
                        }
                    }
            }
            // bookUrl 迁移后封面文件名（按 bookUrl MD5）也变了：把备份里的旧封面
            // 复制一份到新 bookUrl 对应的路径。
            restoreRelocatedCovers(path, bookUrlRemap)
            restorePlan.booksToUpsert
                .filter { book -> book.isLocal }
                .forEach { book -> book.coverUrl = LocalBook.getCoverPath(book) }
            appDb.runInTransaction {
                if (restorePlan.booksToDelete.isNotEmpty()) {
                    appDb.bookDao.delete(*restorePlan.booksToDelete.toTypedArray())
                }
                if (restorePlan.booksToUpdate.isNotEmpty()) {
                    appDb.bookDao.update(*restorePlan.booksToUpdate.toTypedArray())
                }
                if (restorePlan.booksToInsert.isNotEmpty()) {
                    appDb.bookDao.insert(*restorePlan.booksToInsert.toTypedArray())
                }
            }
        }
        restoreLocalBookChapters(path, bookUrlRemap, restoredLocalBookUrls)
        report()
        // 书签与划线/想法笔记（book_marks）视为一体，统一受既有 bookmark 忽略项控制
        if (BackupConfig.dbIsNotIgnored("bookmark")) {
            fileToListT<Bookmark>(path, "bookmark.json")?.let {
                try {
                    appDb.bookmarkDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
            fileToListT<BookMarking>(path, "bookMarking.json")?.let {
                try {
                    appDb.bookMarkingDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("bookGroup")) {
            fileToListT<BookGroup>(path, "bookGroup.json")?.let {
                appDb.bookGroupDao.replaceAll(remapCoverPaths(it) { group ->
                    group.copy(cover = remapCoverPath(group.cover))
                })
            }
        }
        report()
        // 系列独立封面：旧备份里没有这个文件，取不到时保持现有封面不动
        if (BackupConfig.dbIsNotIgnored("bookSeries")) {
            fileToListT<BookSeries>(path, "bookSeries.json")?.let { seriesList ->
                // Gson 反序列化不走构造器，缺字段时 name 可能是 null，主键为空的行直接跳过
                remapCoverPaths(
                    seriesList.filter { !it.name.isNullOrBlank() }
                ) { series -> series.copy(cover = remapCoverPath(series.cover)) }
                    .forEach { appDb.bookSeriesDao.upsert(it) }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("bookSource")) {
            fileToListT<BookSource>(path, "bookSource.json")?.let {
                try {
                    appDb.bookSourceDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            } ?: run {
                val bookSourceFile = File(path, "bookSource.json")
                if (bookSourceFile.exists()) {
                    val json = bookSourceFile.readText()
                    ImportOldData.importOldSource(json)
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("rssSource")) {
            fileToListT<RssSource>(path, "rssSources.json")?.let {
                try {
                    appDb.rssSourceDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("rssStar")) {
            fileToListT<RssStar>(path, "rssStar.json")?.let {
                try {
                    appDb.rssStarDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("replaceRule")) {
            fileToListT<ReplaceRule>(path, "replaceRule.json")?.let {
                try {
                    appDb.replaceRuleDao.insert(*it.toTypedArray())
                    // 恢复不走 ReplaceRuleRepository，需显式失效净化规则缓存。
                    ContentProcessor.upReplaceRules()
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("searchHistory")) {
            fileToListT<SearchKeyword>(path, "searchHistory.json")?.let {
                try {
                    appDb.searchKeywordDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("sourceSub")) {
            fileToListT<RuleSub>(path, "sourceSub.json")?.let {
                try {
                    appDb.ruleSubDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("txtTocRule")) {
            fileToListT<TxtTocRule>(path, "txtTocRule.json")?.let {
                try {
                    appDb.txtTocRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("httpTTS")) {
            fileToListT<HttpTTS>(path, "httpTTS.json")?.let {
                restoreHttpTtsCatalogs(path, "httpTTS.json", it)
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("dictRule")) {
            fileToListT<DictRule>(path, "dictRule.json")?.let {
                try {
                    appDb.dictRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("keyboardAssists")) {
            fileToListT<KeyboardAssist>(path, "keyboardAssists.json")?.let {
                try {
                    appDb.keyboardAssistsDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("homepageModules")) {
            fileToListT<HomepageModule>(path, "homepageModules.json")?.let {
                appDb.homepageModuleDao.replaceAll(it)
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("homepageCustomSets")) {
            fileToListT<HomepageCustomSet>(path, "homepageCustomSets.json")?.let {
                appDb.homepageCustomSetDao.replaceAll(it)
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("highlightRule")) {
            fileToListT<HighlightRule>(path, "highlightRule.json")?.let {
                appDb.highlightRuleDao.replaceAll(it)
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("highlightTagRule")) {
            fileToListT<HighlightTagRule>(path, "highlightTagRule.json")?.let {
                appDb.highlightTagRuleDao.replaceAll(it)
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("tagGroupRule")) {
            fileToListT<TagGroupRule>(path, "tagGroupRule.json")?.let {
                appDb.tagGroupRuleDao.replaceAll(it)
            }
        }
        report()
        if (BackupConfig.dbIsNotIgnored("readRecord")) {
            // 逐条 restoreReadRecord* 的原实现每条都要 SELECT 一次；会话表没有图书索引，
            // 每条 SELECT 都会全表扫描，大书架恢复会被这一步拖成 N×全表。
            // 改为先把现有记录一次性读进内存，内存里合并后再批量写入。
            val backupRecords = fileToListT<ReadRecord>(path, "readRecord.json")
            val backupDetails = fileToListT<ReadRecordDetail>(path, "readRecordDetail.json")
            val backupSessions = fileToListT<ReadRecordSession>(path, "readRecordSession.json")
            appDb.withTransaction {
                val recordCache = appDb.readRecordDao.all.associateBy {
                    Triple(it.deviceId, it.bookName, it.bookAuthor)
                }
                val recordWrites = linkedMapOf<Triple<String, String, String>, ReadRecord>()
                backupRecords?.forEach { readRecord ->
                    val local = readRecord.copy(
                        deviceId = LOCAL_READ_RECORD_DEVICE_ID,
                        bookName = ReadRecordIdentity.bookName(readRecord.bookName),
                        bookAuthor = ReadRecordIdentity.author(readRecord.bookAuthor)
                    )
                    val key = Triple(local.deviceId, local.bookName, local.bookAuthor)
                    val existing = recordWrites[key] ?: recordCache[key]
                    recordWrites[key] = existing?.copy(
                        readTime = maxOf(existing.readTime, local.readTime),
                        lastRead = maxOf(existing.lastRead, local.lastRead)
                    ) ?: local
                }
                recordWrites.values.forEach { appDb.readRecordDao.insert(it) }

                val detailCache = appDb.readRecordDao.allDetail.associateBy {
                    listOf(it.deviceId, it.bookName, it.bookAuthor, it.date)
                }
                val detailWrites = linkedMapOf<List<String>, ReadRecordDetail>()
                backupDetails?.forEach { detail ->
                    val local = detail.copy(
                        deviceId = LOCAL_READ_RECORD_DEVICE_ID,
                        bookName = ReadRecordIdentity.bookName(detail.bookName),
                        bookAuthor = ReadRecordIdentity.author(detail.bookAuthor)
                    )
                    val key = listOf(local.deviceId, local.bookName, local.bookAuthor, local.date)
                    val existing = detailWrites[key] ?: detailCache[key]
                    detailWrites[key] = existing?.copy(
                        readTime = maxOf(existing.readTime, local.readTime),
                        readWords = maxOf(existing.readWords, local.readWords),
                        firstReadTime = minPositive(existing.firstReadTime, local.firstReadTime),
                        lastReadTime = maxOf(existing.lastReadTime, local.lastReadTime)
                    ) ?: local
                }
                detailWrites.values.forEach { appDb.readRecordDao.insertDetail(it) }

                val sessionIds = appDb.readRecordDao.allSession.mapTo(hashSetOf()) {
                    listOf(
                        it.deviceId, it.bookName, it.bookAuthor, it.bookUrl,
                        it.startTime.toString(), it.endTime.toString(), it.words.toString()
                    )
                }
                backupSessions?.forEach { session ->
                    val local = session.copy(
                        deviceId = LOCAL_READ_RECORD_DEVICE_ID,
                        bookName = ReadRecordIdentity.bookName(session.bookName),
                        bookAuthor = ReadRecordIdentity.author(session.bookAuthor)
                    )
                    val key = listOf(
                        local.deviceId, local.bookName, local.bookAuthor, local.bookUrl,
                        local.startTime.toString(), local.endTime.toString(), local.words.toString()
                    )
                    if (sessionIds.add(key)) {
                        appDb.readRecordDao.insertSession(local)
                    }
                }
            }
            reconcileReadRecordAliases()
            // 会话导入按身份去重（幂等），汇总/明细取较大值后按会话重算，
            // 避免同一备份重复导入导致阅读时长翻倍。
            get<ReadRecordRepository>().reconcileRestoredReadRecordTotals()
        }
        report()
        if (BackupConfig.dbIsNotIgnored("server")) {
            File(path, "servers.json").takeIf {
                it.exists()
            }?.runCatching {
                var json = readText()
                if (!json.isJsonArray()) {
                    json = aes.decryptStr(json)
                }
                GSON.fromJsonArray<Server>(json).getOrNull()?.let {
                    try {
                        appDb.serverDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }?.onFailure {
                AppLog.put("恢复服务器配置出错\n${it.localizedMessage}", it)
            }
        }
        report()
        File(path, DirectLinkUpload.ruleFileName).takeIf {
            it.exists()
        }?.runCatching {
            val json = readText()
            ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, json)
        }?.onFailure {
            AppLog.put("恢复直链上传出错\n${it.localizedMessage}", it)
        }
        report()
        //恢复主题配置
        if (!BackupConfig.ignoreThemeConfig) {
            File(path, ThemeConfigStore.configFileName).takeIf {
                it.exists()
            }?.runCatching {
                FileUtils.copyFileAtomic(this, ThemeConfigStore.configFilePath)
                ThemeConfigStore.upConfig()
            }?.onFailure {
                AppLog.put("恢复主题出错\n${it.localizedMessage}", it)
            }
        }
        report()
        File(path, BookCover.configFileName).takeIf {
            it.exists() && !BackupConfig.ignoreCoverConfig
        }?.runCatching {
            val json = readText()
            BookCover.saveCoverRule(json)
        }?.onFailure {
            AppLog.put("恢复封面规则出错\n${it.localizedMessage}", it)
        }
        if (!BackupConfig.ignoreReadConfig) {
            //恢复阅读界面配置：先校验备份文件内容可解析且非空，避免损坏文件覆盖本地已有配置
            File(path, ReadBookConfig.configFileName).takeIf {
                it.exists()
            }?.runCatching {
                validateReadStyleConfigListForRestore(GSON, readText()).getOrThrow()
                FileUtils.copyFileAtomic(this, ReadBookConfig.configFilePath)
            }?.onFailure {
                AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
            }
            File(path, ReadBookConfig.shareConfigFileName).takeIf {
                it.exists()
            }?.runCatching {
                parseReadStyleConfig(GSON, readText()).getOrThrow()
                FileUtils.copyFileAtomic(this, ReadBookConfig.shareConfigFilePath)
            }?.onFailure {
                AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
            }
        }
        // 恢复段评气泡包：新版备份是整棵 bubblePackages/ 目录，走目录事务整体替换；
        // 旧版备份（bubblePackages.zip）仍按逐包原子安装合并，老备份不能失效。
        val bubbleDir = File(path, Backup.bubblePackagesDirName)
        if (bubbleDir.isDirectory) {
            runCatching { restoreBubblePackageTree(bubbleDir) }.onFailure {
                AppLog.put("恢复段评气泡出错\n${it.localizedMessage}", it)
            }
        } else {
            File(path, Backup.legacyBubblePackagesFileName).takeIf { it.exists() }?.runCatching {
                restoreBubblePackages(this)
            }?.onFailure {
                AppLog.put("恢复段评气泡出错\n${it.localizedMessage}", it)
            }
        }

        // 恢复配置文件 (手动解析 XML，替代反射逻辑)
        report()
        val configFile = File(path, "config.xml")
        if (configFile.exists()) {
            try {
                val map = readXmlToMap(configFile)
                if (map.isNotEmpty()) {
                    applyConfigMap(map, aes)
                }
            } catch (e: Exception) {
                AppLog.put("恢复配置 XML 出错\n${e.localizedMessage}", e)
            }
        }
        if (!BackupConfig.ignoreReadConfig) {
            // 两个阅读配置文件与 config.xml（含 readStyleSelect / shareLayout）都落地后再整体重读，
            // 既避免 shareConfig 兜底取到旧列表，也保证发布的样式状态与恢复后的选中样式、共享开关一致。
            get<ReadStyleGateway>().refresh()
            // refresh 只重建 Compose 侧 state；阅读器开着时渲染层的两份快照（RenderStyle/
            // TipStyle）与已排版内容不会跟着刷新，得走配置总线让 controller 重建并重排。
            // 阅读器没开时无人消费，重开后由 Compose 阅读路由的分页重建入口兜底。
            ReadConfigUpdateBus.post(
                setOf(
                    ConfigUpdateAction.UpdateBackground,
                    ConfigUpdateAction.UpdateStyle,
                    ConfigUpdateAction.ReloadContent,
                    ConfigUpdateAction.RebuildWholeBookPageIndex,
                )
            )
        }

        appCtx.toastOnUi(R.string.restore_success)
        withContext(Main) {
            delay(100)
            get<AppLocaleGateway>().apply { setLanguage(currentLanguage) }
            if (!BuildConfig.DEBUG) {
                LauncherIconHelp.changeIcon(appCtx.getPrefString(PreferKey.launcherIcon))
            }
            ThemeConfigStore.applyDayNight(appCtx)
        }
    }

    /**
     * 目录式恢复（新版备份）：把备份里的包拷进 `rootDir` 同分区的暂存树，再由
     * [BubblePackageManager.replacePackageTree] 整棵替换。事务失败会回滚旧树；
     * 任何一包清单不合格都整体拒绝，不会留下半套包。
     */
    private suspend fun restoreBubblePackageTree(sourceDir: File) = withContext(IO) {
        val parentDir = BubblePackageManager.rootDir.parentFile
            ?: error("bubble package root has no parent")
        parentDir.mkdirs()
        val staging = File(parentDir, ".bubblePackages.restore-${UUID.randomUUID()}")
            .apply { mkdirs() }
        try {
            sourceDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith('.') }
                ?.forEach { dir ->
                    check(dir.copyRecursively(File(staging, dir.name), overwrite = true)) {
                        "failed to stage ${dir.name}"
                    }
                }
            if (staging.listFiles().isNullOrEmpty()) {
                AppLog.put("恢复段评气泡：备份里没有可恢复的包")
                return@withContext
            }
            BubblePackageManager.replacePackageTree(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * 恢复备份里的 covers/ 到当前应用的 externalFiles/covers。
     * 逐文件替换，覆盖同名封面；旧备份没有该目录时保持现有封面不动。
     */
    private suspend fun restoreLocalCovers(path: String) = withContext(IO) {
        val source = File(path, Backup.coversDirName)
        if (!source.isDirectory) return@withContext
        runCatching {
            val target = File(appCtx.externalFiles, Backup.coversDirName).apply { mkdirs() }
            source.listFiles()?.filter { it.isFile }?.forEach { file ->
                runCatching {
                    file.copyTo(File(target, file.name), overwrite = true)
                }.onFailure { error ->
                    AppLog.put("恢复封面失败：${file.name}\n${error.localizedMessage}", error)
                }
            }
        }.onFailure { error ->
            AppLog.put("恢复封面目录失败\n${error.localizedMessage}", error)
        }
    }

    private suspend fun restoreRelocatedCovers(path: String, remap: Map<String, String>) = withContext(IO) {
        if (remap.isEmpty()) return@withContext
        runCatching {
            val target = File(appCtx.externalFiles, Backup.coversDirName).apply { mkdirs() }
            remap.forEach { (oldUrl, newUrl) ->
                if (oldUrl == newUrl) return@forEach
                val source = File(
                    File(path, Backup.coversDirName),
                    "${MD5Utils.md5Encode16(oldUrl)}.jpg"
                )
                if (source.isFile) {
                    runCatching {
                        source.copyTo(
                            File(target, "${MD5Utils.md5Encode16(newUrl)}.jpg"),
                            overwrite = true
                        )
                    }
                }
            }
        }.onFailure { error ->
            AppLog.put("迁移封面出错\n${error.localizedMessage}", error)
        }
    }

    /**
     * 恢复本地书章节目录缓存（chapters.json，流式读取控制内存）。
     * 只接收本次恢复到的本地书，并按 [remap] 把旧 bookUrl 改写到目标 bookUrl。
     */
    private suspend fun restoreLocalBookChapters(
        path: String,
        remap: Map<String, String>,
        localBookUrls: Set<String>,
    ) = withContext(IO) {
        val file = File(path, Backup.chaptersFileName)
        if (!file.isFile || localBookUrls.isEmpty()) return@withContext
        runCatching {
            val cleared = hashSetOf<String>()
            val batch = ArrayList<BookChapter>(512)
            fun flush() {
                if (batch.isEmpty()) return
                appDb.bookChapterDao.insert(*batch.toTypedArray())
                batch.clear()
            }
            val input = file.inputStream().buffered()
            try {
                val reader = JsonReader(InputStreamReader(input, Charsets.UTF_8))
                reader.beginArray()
                while (reader.hasNext()) {
                    val chapter: BookChapter? = GSON.fromJson<BookChapter>(reader, BookChapter::class.java)
                    if (chapter == null) continue
                    val targetUrl = remap[chapter.bookUrl] ?: chapter.bookUrl
                    if (targetUrl !in localBookUrls) continue
                    if (cleared.add(targetUrl)) {
                        flush()
                        appDb.bookChapterDao.delByBook(targetUrl)
                    }
                    chapter.bookUrl = targetUrl
                    batch.add(chapter)
                    if (batch.size >= 512) flush()
                }
                flush()
                reader.endArray()
                reader.close()
            } finally {
                input.close()
            }
        }.onFailure { error ->
            AppLog.put("恢复本地书目录缓存出错\n${error.localizedMessage}", error)
        }
    }

    /**
     * 分组/系列封面字段保存的是绝对路径（externalFiles/covers/…）。
     * 换机或清数据后路径前缀变化，统一改指当前应用的 covers 目录。
     */
    private fun remapCoverPath(cover: String?): String? {
        if (cover.isNullOrBlank()) return cover
        val currentDir = File(appCtx.externalFiles, Backup.coversDirName)
        val oldDir = File(cover).parentFile?.takeIf { it.name == Backup.coversDirName }
        // 已指向当前目录时原样返回
        if (oldDir != null && oldDir.absolutePath == currentDir.absolutePath) return cover
        val normalized = cover.replace('\\', '/')
        val coverSegment = "/${Backup.coversDirName}/"
        val fileName = normalized.substringAfterLast(coverSegment, missingDelimiterValue = "")
            .takeIf { it.isNotBlank() && !it.contains('/') }
            ?: return cover
        return File(currentDir, fileName).absolutePath
    }

    private inline fun <T> remapCoverPaths(list: List<T>, transform: (T) -> T): List<T> =
        list.map(transform)

    /**
     * 旧版备份（`bubblePackages.zip`）的恢复：解压到 rootDir 下的隐藏暂存目录（同分区才能走原子
     * move），再逐个包校验清单后原子安装；坏包只记日志，不影响其余备份项。
     */
    private suspend fun restoreBubblePackages(zipFile: File) = withContext(IO) {
        val rootDir = BubblePackageManager.rootDir.apply { mkdirs() }
        val stagingRoot = File(rootDir, ".restore-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            ZipUtils.unZipToPath(zipFile, stagingRoot)
            val container = File(stagingRoot, "bubblePackages").takeIf { it.isDirectory }
                ?: stagingRoot
            container.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith('.') }
                ?.forEach { staged ->
                    runCatching { BubblePackageManager.installStagedPackage(staged) }
                        .onFailure {
                            AppLog.put("恢复气泡包失败：${staged.name}\n${it.localizedMessage}", it)
                        }
                }
            BubblePackageManager.invalidateCurrentEntry()
        } finally {
            stagingRoot.deleteRecursively()
        }
    }

    private fun localBookLocationStatus(bookUrl: String): LocalBookLocationStatus {
        val uri = bookUrl.takeIf { it.isUri() }?.toUri()
        if (uri?.isContentScheme() == true) {
            // Provider 离线、临时权限问题与文件确实删除无法可靠区分，失败时保守保留记录。
            return kotlin.runCatching {
                if (appCtx.contentResolver.openInputStream(uri)?.use { true } == true) {
                    LocalBookLocationStatus.Available
                } else {
                    LocalBookLocationStatus.Unknown
                }
            }.getOrDefault(LocalBookLocationStatus.Unknown)
        }

        val file = File(uri?.path ?: bookUrl)
        if (file.isFile) return LocalBookLocationStatus.Available
        return when (runCatching { Environment.getExternalStorageState(file) }.getOrNull()) {
            Environment.MEDIA_MOUNTED,
            Environment.MEDIA_MOUNTED_READ_ONLY -> LocalBookLocationStatus.Missing

            Environment.MEDIA_UNKNOWN -> LocalBookLocationStatus.Unknown
            null -> LocalBookLocationStatus.Unknown
            else -> LocalBookLocationStatus.Unknown
        }
    }

    /** 导入完成后，将能唯一匹配书架作者的旧空作者记录迁移到规范作者。 */
    private suspend fun reconcileReadRecordAliases() {
        val repository = get<ReadRecordRepository>()
        val records = appDb.readRecordDao.all.filter { it.bookAuthor.isBlank() }
        if (records.isEmpty()) return
        val names = records.mapTo(hashSetOf()) { it.bookName }.toTypedArray()
        val booksByName = appDb.bookDao.findByName(*names).groupBy { it.name }
        records.forEach { source ->
                val authors = booksByName[source.bookName].orEmpty()
                    .asSequence()
                    .map { it.author.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .toList()
                val author = authors.singleOrNull() ?: return@forEach
                repository.mergeIndependentReadRecordsInto(
                    targetRecord = ReadRecord(
                        deviceId = source.deviceId,
                        bookName = source.bookName,
                        bookAuthor = ReadRecordIdentity.author(author),
                    ),
                    sourceRecords = listOf(source),
                )
            }
    }

    private fun minPositive(left: Long, right: Long): Long {
        return when {
            left <= 0L -> right
            right <= 0L -> left
            else -> minOf(left, right)
        }
    }

    private suspend fun applyConfigMap(map: Map<String, Any?>, aes: BackupAES) {
        val finalMap = normalizeConfigMap(
            map = map,
            keyIsNotIgnore = { BackupConfig.keyIsNotIgnore(it) },
            decryptWebDavPassword = { runCatching { aes.decryptStr(it) }.getOrNull() },
            hasLocalWebDavPassword = !appCtx.getPrefString(PreferKey.webDavPassword)
                .isNullOrBlank(),
        )
        // 经快照层批量恢复：立即对读侧生效（onRestoreFinish 的读取不再依赖回灌时机），单次原子 edit 落盘
        AppConfigStore.putAll(finalMap)
        // 恢复完成提示前等待落盘，dataStore.edit 返回即持久化完成
        SettingsWriter.awaitPendingWrites()
    }

    private fun readXmlToMap(file: File): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        try {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            FileInputStream(file).use { fis ->
                parser.setInput(fis, "UTF-8")
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        val tagName = parser.name
                        val name = parser.getAttributeValue(null, "name")
                        if (name != null) {
                            when (tagName) {
                                "string" -> map[name] = parser.nextText()
                                "int" -> map[name] = parser.getAttributeValue(null, "value").toInt()
                                "long" -> map[name] = parser.getAttributeValue(null, "value").toLong()
                                "float" -> map[name] = parser.getAttributeValue(null, "value").toFloat()
                                "boolean" -> map[name] = parser.getAttributeValue(null, "value").toBoolean()
                            }
                        }
                    }
                    eventType = parser.next()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return map
    }

    /**
     * 恢复源自带的发言人 / 情绪目录。
     *
     * `speakersJson` / `emotionsJson` 不写回源行，目录的权威副本在 `read_aloud_voices`，
     * 所以只能拿原始文本再解析一次——光看反序列化出来的实体拿不到这两个字段。
     */
    private suspend fun restoreHttpTtsCatalogs(
        path: String,
        fileName: String,
        sources: List<HttpTTS>,
    ) {
        val file = File(path, fileName)
        if (!file.exists()) return
        val drafts = HttpTtsCatalogParser.parseList(file.readText())
        require(drafts.size == sources.size) { "httpTTS 目录条数与源条数不一致" }
        val voicesFile = File(path, "httpTtsVoices.json")
        val voices = if (voicesFile.exists()) {
            // 不能把损坏的新备份当成旧备份忽略，否则会静默丢失排除状态。
            GSON.fromJsonArray<ReadAloudVoiceEntity>(voicesFile.readText()).getOrThrow()
        } else null
        get<HttpTtsRepository>().restore(sources.zip(drafts), voices)
    }

    private inline fun <reified T> fileToListT(path: String, fileName: String): List<T>? {
        try {
            val file = File(path, fileName)
            if (file.exists()) {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
                FileInputStream(file).use {
                    return GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                        LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                    }
                }
            } else {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            }
        } catch (e: Exception) {
            AppLog.put("$fileName\n读取解析出错\n${e.localizedMessage}", e)
            appCtx.toastOnUi("$fileName\n读取文件出错\n${e.localizedMessage}")
        }
        return null
    }

}
