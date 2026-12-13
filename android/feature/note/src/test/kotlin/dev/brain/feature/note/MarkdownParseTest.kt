package dev.brain.feature.note

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParseTest {
    @Test fun parsesCommonBlocks() {
        val md = """
            ---
            tags: [a]
            ---
            # Title
            Some **bold** text
            that wraps.

            - [ ] todo
            - [x] done
            1. first
            > quote
            ```kotlin
            val x = 1
            ```
            ---
        """.trimIndent()
        val b = parseMarkdown(md)
        assertEquals(Block.Heading(1, "Title"), b[0])
        assertEquals(Block.Para("Some **bold** text that wraps."), b[1])
        assertEquals(Block.Item(0, "todo", null, false), b[2])
        assertEquals(Block.Item(0, "done", null, true), b[3])
        assertEquals("1.", (b[4] as Block.Item).ordered)
        assertTrue(b[5] is Block.Quote)
        assertEquals(Block.Code("kotlin", "val x = 1"), b[6])
        assertEquals(Block.Rule, b[7])
    }
}
