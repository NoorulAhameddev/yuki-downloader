package com.yuki.downloader.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EngineCoordinatorTest {

    @Test
    fun updateRejectedWhileOperationIsActive() = runBlocking {
        val coordinator = EngineCoordinator()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val op = async {
            coordinator.withOperation {
                started.complete(Unit)
                release.await()
                "done"
            }
        }

        started.await()
        assertEquals(1, coordinator.activeOperations.value)
        assertTrue(coordinator.isBusy.value)
        assertFalse(coordinator.canUpdateNow())

        try {
            coordinator.withExclusiveUpdate { "update" }
            fail("Expected IllegalStateException when updating during active operation")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("active"))
        }

        release.complete(Unit)
        assertEquals("done", op.await())
        assertEquals(0, coordinator.activeOperations.value)
        assertFalse(coordinator.isBusy.value)
        assertTrue(coordinator.canUpdateNow())
    }

    @Test
    fun operationRejectedWhileUpdateIsActive() = runBlocking {
        val coordinator = EngineCoordinator()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val upd = async {
            coordinator.withExclusiveUpdate {
                started.complete(Unit)
                release.await()
                "updated"
            }
        }

        started.await()
        assertTrue(coordinator.isUpdating.value)
        assertTrue(coordinator.isBusy.value)
        assertFalse(coordinator.canUpdateNow())

        try {
            coordinator.withOperation { "download" }
            fail("Expected IllegalStateException when starting operation during active update")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("updating"))
        }

        release.complete(Unit)
        assertEquals("updated", upd.await())
        assertFalse(coordinator.isUpdating.value)
        assertFalse(coordinator.isBusy.value)
        assertTrue(coordinator.canUpdateNow())
    }

    @Test
    fun stateResetsAfterFailure() = runBlocking {
        val coordinator = EngineCoordinator()
        try {
            coordinator.withOperation { throw RuntimeException("boom") }
            fail("Expected RuntimeException")
        } catch (_: RuntimeException) {
            // expected
        }
        assertEquals(0, coordinator.activeOperations.value)
        assertFalse(coordinator.isBusy.value)
        assertTrue(coordinator.canUpdateNow())

        try {
            coordinator.withExclusiveUpdate { throw RuntimeException("update boom") }
            fail("Expected RuntimeException")
        } catch (_: RuntimeException) {
            // expected
        }
        assertFalse(coordinator.isUpdating.value)
        assertFalse(coordinator.isBusy.value)
        assertTrue(coordinator.canUpdateNow())
    }
}
