// swift-tools-version: 5.9
import PackageDescription

let package = Package(name: "RumbleNative", platforms: [.macOS(.v14)], products: [
    .executable(name: "rumble", targets: ["RumbleCLI"]),
    .executable(name: "RumbleNative", targets: ["RumbleNative"]),
    .executable(name: "RumbleDiagnostics", targets: ["RumbleDiagnostics"])
], targets: [
    .target(name: "RumbleCore", path: "Core"),
    .executableTarget(name: "RumbleCLI", dependencies: ["RumbleCore"], path: "CLI"),
    .executableTarget(name: "RumbleNative", dependencies: ["RumbleCore"], path: "Sources"),
    .executableTarget(name: "RumbleDiagnostics", dependencies: ["RumbleCore"], path: "Diagnostics"),
    .testTarget(name: "RumbleCoreTests", dependencies: ["RumbleCore"], path: "Tests", resources: [.copy("Fixtures")])
])
