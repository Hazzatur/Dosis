package com.hazzatur.dosis.shared.report

/**
 * Pagination for the report PDF, kept pure so it can be tested on the JVM (the Android writer only measures
 * blocks with StaticLayout and draws them where this plan says).
 *
 * Rules:
 *  - blocks are placed top to bottom; a block that doesn't fit starts a new page;
 *  - [Block.keepWithNext] (headings, a table's header) moves to the next page together with the block after it;
 *  - a table row that starts a new page gets its table's header repeated above it;
 *  - a block taller than a whole page is placed alone at the top (the writer clips it).
 */
object PagePlan {
    data class Block(
        val height: Float,
        val keepWithNext: Boolean = false,
        /** Rows of one table share an id; its header block has [isTableHeader]. */
        val tableId: Int? = null,
        val isTableHeader: Boolean = false,
    )

    /** [index] into the blocks; [repeatedHeader] = a copy of a table header drawn again on this page. */
    data class Placed(val index: Int, val y: Float, val repeatedHeader: Boolean = false)

    fun plan(blocks: List<Block>, pageHeight: Float): List<List<Placed>> {
        require(pageHeight > 0f)
        val pages = mutableListOf<MutableList<Placed>>()
        var page = mutableListOf<Placed>()
        var y = 0f
        val headerOf = HashMap<Int, Int>()
        blocks.forEachIndexed { i, b -> if (b.isTableHeader && b.tableId != null) headerOf.getOrPut(b.tableId) { i } }

        fun newPage() {
            pages += page
            page = mutableListOf()
            y = 0f
        }

        var i = 0
        while (i < blocks.size) {
            val b = blocks[i]
            // Height needed here: this block plus the chain of blocks that must stay with it.
            var need = b.height
            var j = i
            while (blocks[j].keepWithNext && j + 1 < blocks.size) {
                j++
                need += blocks[j].height
            }
            if (page.isNotEmpty() && y + need > pageHeight) {
                // Doesn't fit with its followers; a chain taller than a page only needs its first block to fit.
                if (need <= pageHeight || y + b.height > pageHeight) newPage()
            }
            val header = b.tableId?.let { headerOf[it] }
            if (page.isEmpty() && header != null && !b.isTableHeader && header < i) {
                page += Placed(header, y, repeatedHeader = true)
                y += blocks[header].height
            }
            page += Placed(i, y)
            y += b.height
            i++
        }
        if (page.isNotEmpty() || pages.isEmpty()) pages += page
        return pages
    }
}
