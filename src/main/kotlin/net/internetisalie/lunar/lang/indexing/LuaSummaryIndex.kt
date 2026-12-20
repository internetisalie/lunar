package net.internetisalie.lunar.lang.indexing

import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FileBasedIndexExtension
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import com.intellij.util.io.DataExternalizer
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.KeyDescriptor
import net.internetisalie.lunar.lang.LuaFileType
import net.internetisalie.lunar.lang.psi.LuaFile
import net.internetisalie.lunar.lang.psi.types.link.LuaFileSummaryExternalizer
import net.internetisalie.lunar.lang.psi.types.link.LuaSummarizer
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaryEntry
import net.internetisalie.lunar.lang.psi.types.link.LuaSummaryKeys

/**
 * TYPE-25 summary index (design §2, §3.4): one `LuaFileSummary` per Lua file under key `#`, and an owner marker
 * under each name the file declares. Nothing reads it yet; the linker (TYPE-25-02) does.
 *
 * The version is bumped on any change to the summarizer's output, the keys or the format.
 */
class LuaSummaryIndex : FileBasedIndexExtension<String, LuaSummaryEntry>() {
    private val indexer: DataIndexer<String, LuaSummaryEntry, FileContent> = Indexer()

    override fun getName(): ID<String, LuaSummaryEntry> = NAME

    override fun getKeyDescriptor(): KeyDescriptor<String> = EnumeratorStringDescriptor.INSTANCE

    override fun getValueExternalizer(): DataExternalizer<LuaSummaryEntry> = LuaFileSummaryExternalizer

    override fun getIndexer(): DataIndexer<String, LuaSummaryEntry, FileContent> = indexer

    // 6 -> 7 (BUG-137/BUG-138): `@field package` is a scope, and a `---` block after a `--` line is read.
    // 7 -> 8 (BUG-152/BUG-162/BUG-163): class tables keep first writes and adopt a bare-tagged global's fields.
    // 8 -> 9 (BUG-150/BUG-151): `@field` tag offsets in locations, and each `@generic`'s bound.
    // 9 -> 10 (BUG-164): a `function name.member()` patch is also filed under `pf:<member>`.
    override fun getVersion(): Int = 10

    override fun dependsOnFileContent(): Boolean = true

    override fun indexDirectories(): Boolean = false

    /** Instantiated, never subclassed: the platform turns only the exact class into a file-type predicate. */
    override fun getInputFilter(): FileBasedIndex.InputFilter = DefaultFileTypeSpecificInputFilter(LuaFileType)

    private class Indexer : DataIndexer<String, LuaSummaryEntry, FileContent> {
        override fun map(inputData: FileContent): Map<String, LuaSummaryEntry> {
            val file = inputData.psiFile as? LuaFile ?: return emptyMap()
            val summary =
                try {
                    LuaSummarizer().summarize(file)
                } catch (overflow: StackOverflowError) {
                    LOG.warn("No summary for ${inputData.fileName}: the walk overflowed the stack", overflow)
                    return mapOf(LuaSummaryKeys.SUMMARY to LuaSummaryEntry.Owner)
                }
            val entry = LuaSummaryEntry.Summary(summary)
            return LuaSummaryKeys.of(summary).associateWith {
                if (it ==
                    LuaSummaryKeys.SUMMARY
                ) {
                    entry
                } else {
                    LuaSummaryEntry.Owner
                }
            }
        }
    }

    companion object {
        val NAME: ID<String, LuaSummaryEntry> = ID.create("lunar.type.summary")
        private val LOG = Logger.getInstance(LuaSummaryIndex::class.java)
    }
}
