import AppKit

let aliasPath = CommandLine.arguments[1]
let folderIcon = CommandLine.arguments[2]
func applyIcon(_ imagePath: String, to path: String) throws {
    guard let image = NSImage(contentsOfFile: imagePath), NSWorkspace.shared.setIcon(image,forFile: path,options: []) else {
        throw NSError(domain: "InstallerIcons",code: 1,userInfo: [NSLocalizedDescriptionKey: "无法设置安装图标：\(path)"])
    }
}
let applications = URL(fileURLWithPath: "/Applications",isDirectory: true)
let alias = URL(fileURLWithPath: aliasPath)
let bookmark = try applications.bookmarkData(options: .suitableForBookmarkFile,includingResourceValuesForKeys: nil,relativeTo: nil)
try URL.writeBookmarkData(bookmark,to: alias)
try applyIcon(folderIcon,to: aliasPath)
// Resolve the local alias to make sure the destination remains Applications.
let resolved = try URL(resolvingAliasFileAt: alias,options: [.withoutUI,.withoutMounting])
guard resolved.standardizedFileURL.path == applications.path else {
    throw NSError(domain: "InstallerIcons",code: 2,userInfo: [NSLocalizedDescriptionKey: "安装入口目标不正确"])
}
print("安装图标已设置；Applications 替身指向 \(resolved.path)")
