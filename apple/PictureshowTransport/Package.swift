// swift-tools-version: 5.9
import PackageDescription
let package = Package(name: "PictureshowTransport", platforms: [.iOS(.v17), .tvOS(.v17), .macOS(.v14)], products: [.library(name: "PictureshowTransport", targets: ["PictureshowTransport"])], dependencies: [.package(path: "../PictureshowCore")], targets: [.target(name: "PictureshowTransport", dependencies: ["PictureshowCore"]), .testTarget(name: "PictureshowTransportTests", dependencies: ["PictureshowTransport"])])
