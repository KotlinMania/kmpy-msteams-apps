import IoGithubKotlinmaniaKmpyMsteamsApi
import KotlinRuntimeSupport
import KotlinStdlib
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

    @Test("Phase 2 exported state, files, socketmode, utils, routing, and diagnostics work via Swift Export")
    func testPhase2Exports() throws {
        let encoded = MsteamsApps.files.encodeSharingUrl(url: "https://contoso.sharepoint.com/doc.pdf")
        #expect(encoded.hasPrefix("u!"))
        #expect(MsteamsApps.files.isSafeGraphRoot(root: "https://graph.microsoft.com"))
        #expect(!MsteamsApps.files.isSafeGraphRoot(root: "http://example.com"))
        #expect(
            MsteamsApps.files.buildDriveItemContentUrl(
                sharingUrl: "https://contoso.sharepoint.com/doc.pdf",
                baseUrlRoot: "https://graph.microsoft.com"
            ).contains("/driveItem/content")
        )

        let pngHeader: [Int8] = [
            Int8(bitPattern: 0x89), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        ]
        let pngBytes = ExportedKotlinPackages.kotlin.ByteArray(size: Int32(pngHeader.count)) { index in
            pngHeader[Int(index)]
        }
        #expect(MsteamsApps.files.sniffImageFormat(data: pngBytes) == "png")
        #expect(MsteamsApps.files.formatFromHint(hint: "JPG") == "jpeg")
        #expect(MsteamsApps.files.formatFromContentType(contentType: "image/webp") == "webp")
        #expect(
            MsteamsApps.files.inlineImageId(
                contentUrl: "https://smba.trafficmanager.net/v3/attachments/img-42/views/original"
            ) == "img-42"
        )
        let naming = MsteamsApps.files.inlineImageNaming(baseName: "photo", format: "jpeg")
        #expect(naming.name == "photo.jpg")
        #expect(naming.`extension` == "jpg")
        #expect(naming.contentType == "image/jpeg")
        let hints = MsteamsApps.files.parseInlineImageHints(
            html: "<img itemtype=\"http://schema.skype.com/AMSImage\" itemid=\"img-42\" itemscope=\"png\">"
        )
        #expect(hints["img-42"] == "png")

        let turnState = MsteamsApps.state.TurnState(data: nil)
        turnState.setItem(key: "count", value: Int32(1))
        turnState["name"] = "Ada"
        #expect(turnState.getItem(key: "count") as? Int32 == 1)
        #expect(turnState["name"] as? String == "Ada")
        #expect(turnState.isDirty)
        let container = MsteamsApps.state.TurnStateContainer(
            conversation: turnState,
            conversationId: "conv-1",
            user: nil,
            userId: nil,
            deleter: nil,
            saver: nil
        )
        #expect(container.conversationId == "conv-1")
        container.seal()
        #expect(turnState.isSealed)

        #expect(MsteamsApps.socketmode.SOCKET_MODE_PROTOCOL_VERSION == 1)
        #expect(MsteamsApps.socketmode.SocketModeStatus.READY.description == "READY")
        let hubMessage: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = [
            "type": Int32(1),
            "target": "Activity",
            "arguments": ["ok"]
        ]
        let hubWire = MsteamsApps.socketmode.encodeHubMessage(message: hubMessage)
        #expect(hubWire.hasSuffix(MsteamsApps.socketmode.RECORD_SEPARATOR))
        #expect(hubWire.contains("\"Activity\""))
        // swift-export-embeddable 2.4.20-km.1 bridges List<Any?> via NSArray<id> (KotlinMutableDictionary
        // elements cannot cast to _KotlinBridgeable) and Dictionary._KotlinBridgeable.__externalRCRef()
        // passes an unretained bridged NSDictionary; test scalar Any? and typed Map entrypoints here.
        #expect(MsteamsApps.socketmode.parseHubMessages(chunk: "null\(MsteamsApps.socketmode.RECORD_SEPARATOR)").count == 1)
        #expect(MsteamsApps.socketmode.parseInvocation(message: "ping") == nil)
        let completionResult: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = ["ok": true]
        let completionWire = MsteamsApps.socketmode.serializeCompletion(
            invocationId: "inv-1",
            result: completionResult
        )
        #expect(completionWire.contains("\"inv-1\""))

        let readyRaw: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = [
            "BotKey": "bk-1",
            "ConnectionId": "cid-1"
        ]
        let ready = MsteamsApps.socketmode.SocketReadyFrame.Companion.shared.modelValidate(data: readyRaw)
        #expect(ready.botKey == "bk-1")
        #expect(ready.connectionId == "cid-1")
        #expect(MsteamsApps.socketmode.parseReadyFrame(value: "bad").botKey == nil)

        let envelopePayload: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = ["type": "invoke"]
        let envelopeRaw: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = [
            "EnvelopeId": "env-1",
            "Type": "invoke",
            "Payload": envelopePayload
        ]
        let envelope = MsteamsApps.socketmode.SocketActivityEnvelope.Companion.shared.modelValidate(data: envelopeRaw)
        #expect(envelope.envelopeId == "env-1")
        #expect(envelope.type == "invoke")
        #expect(MsteamsApps.socketmode.isInvokeEnvelope(envelope: envelope))
        #expect(!MsteamsApps.socketmode.isActivity(value: "not-an-activity"))
        // NSDictionary/NSArray with non-null Any? values cannot cast Foundation elements directly to
        // `_KotlinBridgeable` in swift-export-embeddable 2.4.20-km.1; non-activity nil case is safe here.
        let emptyEnvelope = MsteamsApps.socketmode.SocketActivityEnvelope(
            protocolVersion: nil,
            envelopeId: "env-empty",
            type: "message",
            ackRequired: nil,
            botKey: nil,
            deadlineMs: nil,
            headers: nil,
            payload: nil,
            activity: nil,
            cv: nil
        )
        #expect(MsteamsApps.socketmode.readEnvelopeActivity(envelope: emptyEnvelope) == nil)
        let reply = MsteamsApps.socketmode.buildReplyFrame(
            envelope: envelope,
            botKey: "bot-1",
            status: Int32(200),
            body: nil,
            receivedAt: Int32(100)
        )
        #expect(reply.status == 200)
        #expect(reply.botKey == "bot-1")

        let retryOpts = MsteamsApps.utils.RetryOptions(
            maxAttempts: Int32(4),
            delay: 1.0,
            maxDelay: 10.0,
            jitterType: "none",
            previousDelay: nil,
            attemptNumber: Int32(1)
        )
        #expect(retryOpts.maxAttempts == 4)
        #expect(MsteamsApps.utils.applyJitter(delay: 2.0, jitterType: "none", previousDelay: nil) == 2.0)

        let sender = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.Account(
            id: "user-1",
            aadObjectId: nil,
            type: nil,
            properties: nil,
            isTargeted: nil,
            name: "User",
            email: nil,
            userRole: nil,
            role: nil,
            agenticUserId: nil,
            agenticAppId: nil,
            agenticAppBlueprintId: nil,
            callbackUri: nil,
            tenantId: nil
        )
        let bot = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.Account(
            id: "bot-1",
            aadObjectId: nil,
            type: nil,
            properties: nil,
            isTargeted: nil,
            name: "Bot",
            email: nil,
            userRole: nil,
            role: nil,
            agenticUserId: nil,
            agenticAppId: nil,
            agenticAppBlueprintId: nil,
            callbackUri: nil,
            tenantId: nil
        )
        let conv = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.ConversationAccount(
            id: "conv-1",
            tenantId: nil,
            conversationType: nil,
            name: nil,
            isGroup: nil
        )
        let tenant = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.channeldata.TenantInfo(
            id: "tenant-from-channel-data"
        )
        let channelData = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.channeldata.ChannelData(
            channel: nil,
            app: nil,
            chat: nil,
            replyChain: nil,
            eventType: nil,
            team: nil,
            notification: nil,
            tenant: tenant,
            meeting: nil,
            settings: nil,
            source: nil,
            feedbackLoopEnabled: nil,
            feedbackLoop: nil,
            streamId: nil,
            streamType: nil,
            streamSequence: nil
        )
        let activity = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.Activity(
            serviceUrl: nil,
            timestamp: nil,
            locale: nil,
            localTimestamp: nil,
            channelId: "msteams",
            from: sender,
            conversation: conv,
            replyToId: nil,
            entities: nil,
            channelData: channelData,
            type: "message",
            id: "act-1",
            recipient: bot
        )
        #expect(MsteamsApps.utils.extractTenantId(activity: activity) == "tenant-from-channel-data")
        #expect(MsteamsApps.routing.ACTIVITY_ROUTES["activity"]?.selector(activity) == true)
        #expect(MsteamsApps.routing.ACTIVITY_ROUTES["conversation_update"]?.name == "conversation_update")

        let oauthTelemetry = MsteamsApps.diagnostics.OAuthOperationTelemetry(result: "token_cached")
        #expect(oauthTelemetry.result == "token_cached")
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

    func testPhase2Exports() throws {
        let encoded = MsteamsApps.files.encodeSharingUrl(url: "https://contoso.sharepoint.com/doc.pdf")
        XCTAssertTrue(encoded.hasPrefix("u!"))
        XCTAssertTrue(MsteamsApps.files.isSafeGraphRoot(root: "https://graph.microsoft.com"))
        XCTAssertFalse(MsteamsApps.files.isSafeGraphRoot(root: "http://example.com"))
        XCTAssertTrue(
            MsteamsApps.files.buildDriveItemContentUrl(
                sharingUrl: "https://contoso.sharepoint.com/doc.pdf",
                baseUrlRoot: "https://graph.microsoft.com"
            ).contains("/driveItem/content")
        )

        let pngHeader: [Int8] = [
            Int8(bitPattern: 0x89), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        ]
        let pngBytes = ExportedKotlinPackages.kotlin.ByteArray(size: Int32(pngHeader.count)) { index in
            pngHeader[Int(index)]
        }
        XCTAssertEqual(MsteamsApps.files.sniffImageFormat(data: pngBytes), "png")
        XCTAssertEqual(MsteamsApps.files.formatFromHint(hint: "JPG"), "jpeg")
        XCTAssertEqual(MsteamsApps.files.formatFromContentType(contentType: "image/webp"), "webp")
        XCTAssertEqual(
            MsteamsApps.files.inlineImageId(
                contentUrl: "https://smba.trafficmanager.net/v3/attachments/img-42/views/original"
            ),
            "img-42"
        )
        let naming = MsteamsApps.files.inlineImageNaming(baseName: "photo", format: "jpeg")
        XCTAssertEqual(naming.name, "photo.jpg")
        XCTAssertEqual(naming.`extension`, "jpg")
        XCTAssertEqual(naming.contentType, "image/jpeg")
        let hints = MsteamsApps.files.parseInlineImageHints(
            html: "<img itemtype=\"http://schema.skype.com/AMSImage\" itemid=\"img-42\" itemscope=\"png\">"
        )
        XCTAssertEqual(hints["img-42"], "png")

        let turnState = MsteamsApps.state.TurnState(data: nil)
        turnState.setItem(key: "count", value: Int32(1))
        turnState["name"] = "Ada"
        XCTAssertEqual(turnState.getItem(key: "count") as? Int32, 1)
        XCTAssertEqual(turnState["name"] as? String, "Ada")
        XCTAssertTrue(turnState.isDirty)
        let container = MsteamsApps.state.TurnStateContainer(
            conversation: turnState,
            conversationId: "conv-1",
            user: nil,
            userId: nil,
            deleter: nil,
            saver: nil
        )
        XCTAssertEqual(container.conversationId, "conv-1")
        container.seal()
        XCTAssertTrue(turnState.isSealed)

        XCTAssertEqual(MsteamsApps.socketmode.SOCKET_MODE_PROTOCOL_VERSION, 1)
        XCTAssertEqual(MsteamsApps.socketmode.SocketModeStatus.READY.description, "READY")
        let hubMessage: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = [
            "type": Int32(1),
            "target": "Activity",
            "arguments": ["ok"]
        ]
        let hubWire = MsteamsApps.socketmode.encodeHubMessage(message: hubMessage)
        XCTAssertTrue(hubWire.hasSuffix(MsteamsApps.socketmode.RECORD_SEPARATOR))
        XCTAssertTrue(hubWire.contains("\"Activity\""))
        XCTAssertEqual(
            MsteamsApps.socketmode.parseHubMessages(chunk: "null\(MsteamsApps.socketmode.RECORD_SEPARATOR)").count,
            1
        )
        XCTAssertNil(MsteamsApps.socketmode.parseInvocation(message: "ping"))
        let completionResult: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = ["ok": true]
        let completionWire = MsteamsApps.socketmode.serializeCompletion(
            invocationId: "inv-1",
            result: completionResult
        )
        XCTAssertTrue(completionWire.contains("\"inv-1\""))

        let readyRaw: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = [
            "BotKey": "bk-1",
            "ConnectionId": "cid-1"
        ]
        let ready = MsteamsApps.socketmode.SocketReadyFrame.Companion.shared.modelValidate(data: readyRaw)
        XCTAssertEqual(ready.botKey, "bk-1")
        XCTAssertEqual(ready.connectionId, "cid-1")
        XCTAssertNil(MsteamsApps.socketmode.parseReadyFrame(value: "bad").botKey)

        let envelopePayload: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = ["type": "invoke"]
        let envelopeRaw: [String: (any KotlinRuntimeSupport._KotlinBridgeable)?] = [
            "EnvelopeId": "env-1",
            "Type": "invoke",
            "Payload": envelopePayload
        ]
        let envelope = MsteamsApps.socketmode.SocketActivityEnvelope.Companion.shared.modelValidate(data: envelopeRaw)
        XCTAssertEqual(envelope.envelopeId, "env-1")
        XCTAssertEqual(envelope.type, "invoke")
        XCTAssertTrue(MsteamsApps.socketmode.isInvokeEnvelope(envelope: envelope))
        XCTAssertFalse(MsteamsApps.socketmode.isActivity(value: "not-an-activity"))
        let emptyEnvelope = MsteamsApps.socketmode.SocketActivityEnvelope(
            protocolVersion: nil,
            envelopeId: "env-empty",
            type: "message",
            ackRequired: nil,
            botKey: nil,
            deadlineMs: nil,
            headers: nil,
            payload: nil,
            activity: nil,
            cv: nil
        )
        XCTAssertNil(MsteamsApps.socketmode.readEnvelopeActivity(envelope: emptyEnvelope))
        let reply = MsteamsApps.socketmode.buildReplyFrame(
            envelope: envelope,
            botKey: "bot-1",
            status: Int32(200),
            body: nil,
            receivedAt: Int32(100)
        )
        XCTAssertEqual(reply.status, 200)
        XCTAssertEqual(reply.botKey, "bot-1")

        let retryOpts = MsteamsApps.utils.RetryOptions(
            maxAttempts: Int32(4),
            delay: 1.0,
            maxDelay: 10.0,
            jitterType: "none",
            previousDelay: nil,
            attemptNumber: Int32(1)
        )
        XCTAssertEqual(retryOpts.maxAttempts, 4)
        XCTAssertEqual(MsteamsApps.utils.applyJitter(delay: 2.0, jitterType: "none", previousDelay: nil), 2.0)

        let sender = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.Account(
            id: "user-1",
            aadObjectId: nil,
            type: nil,
            properties: nil,
            isTargeted: nil,
            name: "User",
            email: nil,
            userRole: nil,
            role: nil,
            agenticUserId: nil,
            agenticAppId: nil,
            agenticAppBlueprintId: nil,
            callbackUri: nil,
            tenantId: nil
        )
        let bot = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.Account(
            id: "bot-1",
            aadObjectId: nil,
            type: nil,
            properties: nil,
            isTargeted: nil,
            name: "Bot",
            email: nil,
            userRole: nil,
            role: nil,
            agenticUserId: nil,
            agenticAppId: nil,
            agenticAppBlueprintId: nil,
            callbackUri: nil,
            tenantId: nil
        )
        let conv = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.ConversationAccount(
            id: "conv-1",
            tenantId: nil,
            conversationType: nil,
            name: nil,
            isGroup: nil
        )
        let tenant = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.channeldata.TenantInfo(
            id: "tenant-from-channel-data"
        )
        let channelData = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.channeldata.ChannelData(
            channel: nil,
            app: nil,
            chat: nil,
            replyChain: nil,
            eventType: nil,
            team: nil,
            notification: nil,
            tenant: tenant,
            meeting: nil,
            settings: nil,
            source: nil,
            feedbackLoopEnabled: nil,
            feedbackLoop: nil,
            streamId: nil,
            streamType: nil,
            streamSequence: nil
        )
        let activity = ExportedKotlinPackages.io.github.kotlinmania.msteams.api.models.Activity(
            serviceUrl: nil,
            timestamp: nil,
            locale: nil,
            localTimestamp: nil,
            channelId: "msteams",
            from: sender,
            conversation: conv,
            replyToId: nil,
            entities: nil,
            channelData: channelData,
            type: "message",
            id: "act-1",
            recipient: bot
        )
        XCTAssertEqual(MsteamsApps.utils.extractTenantId(activity: activity), "tenant-from-channel-data")
        XCTAssertEqual(MsteamsApps.routing.ACTIVITY_ROUTES["activity"]?.selector(activity), true)
        XCTAssertEqual(MsteamsApps.routing.ACTIVITY_ROUTES["conversation_update"]?.name, "conversation_update")

        let oauthTelemetry = MsteamsApps.diagnostics.OAuthOperationTelemetry(result: "token_cached")
        XCTAssertEqual(oauthTelemetry.result, "token_cached")
    }
}
#endif
