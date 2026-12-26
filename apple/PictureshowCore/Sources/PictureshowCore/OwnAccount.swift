// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// AUTH-30: what a viewer may change about their own account on the server.
public struct OwnAccount: Equatable, Sendable {
    public var mayChange = false
    /// Without a password there is none to ask for first.
    public var hasPassword = true
    public var hasPicture = false

    public init() {}
    init(_ user: [String: Any]) {
        mayChange = (user["Policy"] as? [String: Any])?["EnableUserPreferenceAccess"] as? Bool ?? false
        hasPassword = user["HasPassword"] as? Bool ?? true
        hasPicture = (user["PrimaryImageTag"] as? String)?.isEmpty == false
    }
}

public enum PasswordProblem: Error, Equatable { case wrong }

extension JellyfinClient {
    public func ownAccount(_ account: Account) async throws -> OwnAccount {
        guard let user = try JSONSerialization.jsonObject(with: await request(account: account, path: "Users/Me", includeUserID: false)) as? [String: Any]
        else { throw ClientError.invalidResponse }
        return OwnAccount(user)
    }

    /// The server ends every other sign-in of this viewer afterwards; this one stays.
    public func changePassword(_ account: Account, current: String, new: String) async throws {
        do { _ = try await request(account: account, path: "Users/Password", method: "POST", body: ["CurrentPw": current, "NewPw": new]) }
        catch ClientError.server(403) { throw PasswordProblem.wrong }
    }

    /// Nil takes the picture away.
    public func setPicture(_ account: Account, jpeg: Data?) async throws {
        guard let jpeg else { _ = try await request(account: account, path: "UserImage", method: "DELETE"); return }
        // The server wants the picture as text.
        _ = try await request(account: account, path: "UserImage", method: "POST", data: jpeg.base64EncodedData(), type: "image/jpeg")
    }
}
