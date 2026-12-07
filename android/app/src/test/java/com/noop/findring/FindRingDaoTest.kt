package com.noop.findring

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Real Room (in memory, via Robolectric): the keep-latest-plus-20 rule and "Clear location history". */
@RunWith(RobolectricTestRunner::class)
class FindRingDaoTest {
    private lateinit var db: FindRingDatabase

    @Before fun open() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(ctx, FindRingDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    private fun rec(t: Long) = FindRingRecord(timestampMs = t, latitude = 1.0, longitude = 2.0, accuracyM = 5f, fixTimeMs = t, eventType = "CONNECT")

    @Test fun keepsLatestPlusTwenty() = runBlocking {
        val dao = db.dao()
        for (t in 1L..30L) dao.insertAndTrim(rec(t))
        assertEquals(21, dao.count())
        val rows = dao.latest(100)
        assertEquals(30L, rows.first().timestampMs)
        assertEquals(10L, rows.last().timestampMs)
    }

    @Test fun clearEmptiesAndObserveLatestIsNull() = runBlocking {
        val dao = db.dao()
        dao.insertAndTrim(rec(1))
        dao.clear()
        assertEquals(0, dao.count())
        assertNull(dao.latest(1).firstOrNull())
    }
}
