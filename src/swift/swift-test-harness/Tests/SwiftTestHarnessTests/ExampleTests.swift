import MsteamsApps
#if canImport(Testing)
import Testing

@Suite("MsteamsApps Swift Export Tests")
struct MsteamsAppsExportTests {
    @Test("Phase 1 exported apps types and helpers work via Swift Export")
    func testPhase1Exports() throws {
        #expect(normalizeConnectionName(connectionName: "  graph  ") == "graph")
        #expect(connectionLookupKey(connectionName: nil) == nil)
        #expect(
            MsteamsApps.utils.toThreadedConversationId(
                conversationId: "19:abc@thread.tacv2;messageid=111",
                messageId: "222"
            ) == "19:abc@thread.tacv2;messageid=222"
        )

        let ctx = MsteamsApps.contexts.ClientContext(
            appSessionId: "session-1",
            tenantId: "tenant-1",
            userId: "user-1",
            userName: "Alice",
            pageId: "page-1",
            authToken: "token-1",
            appId: nil,
            teamId: nil,
            messageId: nil,
            channelId: nil,
            chatId: nil,
            meetingId: nil,
            subPageId: nil,
            resolvedConversationId: "19:conv@thread.tacv2"
        )
        #expect(ctx.conversationId == "19:conv@thread.tacv2")

        let opts = MsteamsApps.state.StateOptions(storage: nil, keyPrefix: "ts")
        #expect(opts.keyPrefix == "ts")
        #expect(opts.storage == nil)

        let startEvent = MsteamsApps.plugins.PluginStartEvent(port: 3978)
        #expect(startEvent.port == 3978)

        let expired = MsteamsApps.files.FileUrlExpiredError(reason: "first_fetch", message: nil)
        #expect(expired.reason == "first_fetch")

        let telemetry = MsteamsApps.diagnostics.TeamsBotApplicationTelemetry.Companion.shared
        #expect(telemetry.tracerName == "Microsoft.Teams.Apps")
        #expect(telemetry.meterName == "Microsoft.Teams.Apps")
        #expect(telemetry.instrumentationVersion == "2.2.1")
    }
}
#elseif canImport(XCTest)
import XCTest

final class MsteamsAppsExportTests: XCTestCase {
    func testPhase1Exports() throws {
        XCTAssertEqual(normalizeConnectionName(connectionName: "  graph  "), "graph")
        XCTAssertNil(connectionLookupKey(connectionName: nil))
        XCTAssertEqual(
            MsteamsApps.utils.toThreadedConversationId(
                conversationId: "19:abc@thread.tacv2;messageid=111",
                messageId: "222"
            ),
            "19:abc@thread.tacv2;messageid=222"
        )

        let ctx = MsteamsApps.contexts.ClientContext(
            appSessionId: "session-1",
            tenantId: "tenant-1",
            userId: "user-1",
            userName: "Alice",
            pageId: "page-1",
            authToken: "token-1",
            appId: nil,
            teamId: nil,
            messageId: nil,
            channelId: nil,
            chatId: nil,
            meetingId: nil,
            subPageId: nil,
            resolvedConversationId: "19:conv@thread.tacv2"
        )
        XCTAssertEqual(ctx.conversationId, "19:conv@thread.tacv2")

        let opts = MsteamsApps.state.StateOptions(storage: nil, keyPrefix: "ts")
        XCTAssertEqual(opts.keyPrefix, "ts")
        XCTAssertNil(opts.storage)

        let startEvent = MsteamsApps.plugins.PluginStartEvent(port: 3978)
        XCTAssertEqual(startEvent.port, 3978)

        let expired = MsteamsApps.files.FileUrlExpiredError(reason: "first_fetch", message: nil)
        XCTAssertEqual(expired.reason, "first_fetch")

        let telemetry = MsteamsApps.diagnostics.TeamsBotApplicationTelemetry.Companion.shared
        XCTAssertEqual(telemetry.tracerName, "Microsoft.Teams.Apps")
        XCTAssertEqual(telemetry.meterName, "Microsoft.Teams.Apps")
        XCTAssertEqual(telemetry.instrumentationVersion, "2.2.1")
    }
}
#endif
