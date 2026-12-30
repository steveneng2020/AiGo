package com.aicode.feature.agent.presentation.sessionmgmt.selfdev

import com.aicode.feature.agent.domain.model.ChatSession
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevArchivedSortTest {

    private fun session(
        id: String,
        title: String,
        archivedAt: Long,
        archivedOrder: Int = 0,
        pinned: Boolean = false
    ) = ChatSession(
        id = id,
        title = title,
        createdAt = 1,
        updatedAt = 1,
        workspacePath = "~/workspace",
        archivedAt = archivedAt,
        archivedOrder = archivedOrder,
        isPinned = pinned
    )

    @Test
    fun archivedTimeDescendingIsDefaultLikeBefore() {
        val list = listOf(
            session("a", "B", 100),
            session("b", "A", 300),
            session("c", "C", 200)
        )
        val sorted = applyArchivedSort(list, ArchivedSortMode.ARCHIVED_TIME, ascending = false)
        assertEquals(listOf("b", "c", "a"), sorted.map { it.id })
    }

    @Test
    fun archivedTimeAscendingOldestFirst() {
        val list = listOf(
            session("a", "B", 100),
            session("b", "A", 300),
            session("c", "C", 200)
        )
        val sorted = applyArchivedSort(list, ArchivedSortMode.ARCHIVED_TIME, ascending = true)
        assertEquals(listOf("a", "c", "b"), sorted.map { it.id })
    }

    @Test
    fun nameAscendingAndDescending() {
        val list = listOf(
            session("a", "beta", 100),
            session("b", "Alpha", 300),
            session("c", "gamma", 200)
        )
        assertEquals(
            listOf("b", "a", "c"),
            applyArchivedSort(list, ArchivedSortMode.NAME, ascending = true).map { it.id }
        )
        assertEquals(
            listOf("c", "a", "b"),
            applyArchivedSort(list, ArchivedSortMode.NAME, ascending = false).map { it.id }
        )
    }

    @Test
    fun nameSortUsesChineseCollation() {
        val list = listOf(
            session("z", "张三", 100),
            session("l", "李四", 200),
            session("w", "王五", 300)
        )
        assertEquals(
            listOf("l", "w", "z"),
            applyArchivedSort(list, ArchivedSortMode.NAME, ascending = true).map { it.id }
        )
        assertEquals(
            listOf("z", "w", "l"),
            applyArchivedSort(list, ArchivedSortMode.NAME, ascending = false).map { it.id }
        )
    }

    @Test
    fun manualModeUsesArchivedOrderAndIgnoresDirection() {
        val list = listOf(
            session("a", "A", 100, archivedOrder = 2),
            session("b", "B", 300, archivedOrder = 0),
            session("c", "C", 200, archivedOrder = 1)
        )
        val expected = listOf("b", "c", "a")
        assertEquals(expected, applyArchivedSort(list, ArchivedSortMode.MANUAL, ascending = true).map { it.id })
        assertEquals(expected, applyArchivedSort(list, ArchivedSortMode.MANUAL, ascending = false).map { it.id })
    }

    @Test
    fun pinnedAlwaysFirstInEveryMode() {
        val list = listOf(
            session("a", "A", 100, archivedOrder = 0),
            session("b", "Z", 300, archivedOrder = 1, pinned = true),
            session("c", "C", 200, archivedOrder = 2)
        )
        assertEquals(
            "b",
            applyArchivedSort(list, ArchivedSortMode.ARCHIVED_TIME, ascending = false).first().id
        )
        assertEquals(
            "b",
            applyArchivedSort(list, ArchivedSortMode.NAME, ascending = true).first().id
        )
        assertEquals(
            "b",
            applyArchivedSort(list, ArchivedSortMode.MANUAL, ascending = true).first().id
        )
    }
}
