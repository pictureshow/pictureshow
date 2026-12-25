// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// HOME-09: why Home or Libraries can't be read, while it can't: the server is slow, out of reach, or this device has no network.
@MainActor final class PageReach: ObservableObject {
    /// Nil until the first look is in.
    @Published private(set) var reach: ServerReach?
    private var returned = false

    /// Whether the server answers.
    func look(_ app: AppModel, _ account: Account, _ client: JellyfinClient) async -> Bool {
        let now = await client.look(account.server, network: app.downloads.networkUp)
        guard !Task.isCancelled else { return false }
        // Back after being away: the page is about to be read again. It is slow only if that read can't be had either.
        let back = now == .answers && reach?.lost == true && !returned
        returned = back
        if !back, reach != now { reach = now }
        return !now.lost
    }

    func forget() { reach = nil; returned = false }

    func notice(_ app: AppModel, hasContent: Bool) -> HomeNotice {
        HomeNotice(unreachable: true, error: ClientError.network.localizedDescription, hasContent: hasContent, hasDownloads: app.downloads.hasReady(app.account),
                   serverName: app.account?.server.name, reach: reach, device: "this " + DeviceIdentity.name)
    }
}
