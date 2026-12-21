package com.hermes.watch.protocol

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectOperationsTest {
    @Test
    fun fakeReturnsUnavailablePerOperationAndNeverFallsBackToAnotherProject() = runTest {
        val operations = FakeProjectOperations(GatewayFeatures(capabilities = setOf("projects.list", "projects.project_sessions", "session.mutate.rename")))
        assertEquals(GatewayOpResult.Ok(listOf(GatewayProject("project-demo", "Demo", "/workspace/demo"))), operations.listProjects())
        assertEquals(GatewayOpResult.Ok(listOf(ProjectSession("session-demo", "Demo session", 1_800_000_000_000, "Fixture preview"))), operations.projectSessions("project-demo"))
        assertEquals(GatewayOpResult.Unavailable, operations.createScopedSession("project-demo", "/workspace/demo", true))
        assertEquals(GatewayOpResult.Denied, operations.projectSessions("another-project"))
        assertEquals(GatewayOpResult.Conflict(1L), operations.rename("session-demo", "Title", 0L, "request-demo"))
        assertEquals(GatewayOpResult.Unavailable, operations.setArchived("session-demo", true, 1L, "request-demo"))
    }

    @Test
    fun scopedCreationRequiresExplicitCwdAndMutationsKeepReceiptOnlyInReceiptField() = runTest {
        val operations = FakeProjectOperations(
            GatewayFeatures(capabilities = setOf("session.create.scoped", "session.mutate.rename")),
        )
        assertEquals(GatewayOpResult.Malformed, operations.createScopedSession("project-demo", "/workspace/demo", false))
        assertEquals(GatewayOpResult.Ok("session-created-demo"), operations.createScopedSession("project-demo", "/workspace/demo", true))
        val renamed = operations.rename("session-demo", "Renamed", 1L, "request-demo")
        assertEquals(GatewayOpResult.Ok(Unit, SessionMutationReceipt("session-demo", 2L, title = "Renamed")), renamed)
    }

    @Test
    fun fakeRejectsBlankOrWhitespaceProjectIdsAndTitles() = runTest {
        val operations = FakeProjectOperations(
            GatewayFeatures(capabilities = setOf("projects.project_sessions", "session.create.scoped", "session.mutate.rename")),
        )
        assertEquals(GatewayOpResult.Malformed, operations.projectSessions(""))
        assertEquals(GatewayOpResult.Malformed, operations.projectSessions(" \t"))
        assertEquals(GatewayOpResult.Malformed, operations.createScopedSession("", "/workspace/demo", true))
        assertEquals(GatewayOpResult.Malformed, operations.createScopedSession(" \t", "/workspace/demo", true))
        assertEquals(GatewayOpResult.Malformed, operations.rename("session-demo", "", 1L, "request-demo"))
        assertEquals(GatewayOpResult.Malformed, operations.rename("session-demo", " \t", 1L, "request-demo"))
        assertEquals(GatewayOpResult.Ok("session-created-demo"), operations.createScopedSession("project-demo", "/workspace/demo", true))
        assertEquals(
            GatewayOpResult.Ok(Unit, SessionMutationReceipt("session-demo", 2L, title = "Renamed")),
            operations.rename("session-demo", "Renamed", 1L, "request-demo"),
        )
    }
}
