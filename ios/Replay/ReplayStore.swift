import SwiftUI
import CoreText
import UIKit

enum ReplayTheme {
    static let bg = Color(white: 0.083)
    static let panel = Color(white: 0.128)
    static let field = Color(white: 0.065)
    static let line = Color(white: 0.27)
    static let muted = Color(white: 0.73)
}
enum ReplayHeadingTier {
    case screen, navigation, card, section

    var points: CGFloat {
        switch self {
        case .screen: return 24
        case .navigation: return 19
        case .card: return 17
        case .section: return 13
        }
    }

    var relativeTo: Font.TextStyle {
        switch self {
        case .screen: return .title2
        case .navigation, .card: return .headline
        case .section: return .caption
        }
    }
}

extension String {
    var replayTrim: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
struct ReplayError: LocalizedError {
    let message: String
    init(_ message: String) { self.message=message }
    var errorDescription: String? { message }
}

@MainActor final class ReplayStore: ObservableObject {
    @Published var data = LocalState()
    @Published var error: String?
    @Published private(set) var unreadable = false
    private var sending: Set<String> = []
    private let pixelName: String
    private let proseName: String
    private var registeredFontFiles: [String:String] = [:]
    private static let maximumFontBytes = 20 * 1024 * 1024

    init() {
        pixelName=Self.fontName("replay_signal","ttf") ?? "Menlo-Bold"
        proseName=Self.fontName("tt2020","otf") ?? "Menlo-Regular"
        do { if let saved=try AppDisk.read() { data=saved } }
        catch {
            unreadable=true
            self.error="Локальные данные не удалось прочитать. Запись отключена, чтобы ничего не потерять."
        }
        if !unreadable {
            var selectedFilename: String?
            if case .file(let name,let filename) = data.readerTypeface,
               let folder = try? Self.fontFolder() {
                selectedFilename = filename
                _ = registerReaderFont(at: folder.appendingPathComponent(filename), filename: filename, expectedName: name)
            }
            Self.removeUnusedFontCopies(keeping:selectedFilename)
        }
    }
    private static func fontName(_ file:String,_ ext:String) -> String? {
        guard let url=Bundle.main.url(forResource:file,withExtension:ext),
              let descriptors=CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              let descriptor=descriptors.first else { return nil }
        return CTFontDescriptorCopyAttribute(descriptor,kCTFontNameAttribute) as? String
    }
    func pixel(_ tier: ReplayHeadingTier) -> Font {
        .custom(pixelName, size:tier.points, relativeTo:tier.relativeTo)
    }
    func prose(_ size: Double, relativeTo: Font.TextStyle = .body) -> Font {
        readerFont(size, typeface: data.readerTypeface, scale: scale, relativeTo: relativeTo)
    }
    func readerFont(_ size: Double, typeface: ReaderTypeface, scale: Double, relativeTo: Font.TextStyle = .body) -> Font {
        let pointSize = size * scale
        let style: UIFont.TextStyle = relativeTo == .caption ? .caption1 : .body
        switch typeface {
        case .book:
            return .custom(proseName, size: pointSize, relativeTo: relativeTo)
        case .installed, .file:
            if let name = readerFontDisplayName(typeface) {
                return .custom(name, size: pointSize, relativeTo: relativeTo)
            }
            fallthrough
        case .system:
            return .system(size: UIFontMetrics(forTextStyle: style).scaledValue(for: pointSize))
        }
    }

    func readerFontDisplayName(_ typeface: ReaderTypeface) -> String? {
        let name: String
        switch typeface {
        case .installed(let selected): name = selected
        case .file(let selected, let filename):
            guard registeredFontFiles[selected] == filename else { return nil }
            name = selected
        default: return nil
        }
        return UIFont(name: name, size: 17) == nil ? nil : name
    }

    private static func fontFolder() throws -> URL {
        guard let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
        else { throw ReplayDataError.missingStorage }
        return appSupport.appendingPathComponent("Replay",isDirectory:true).appendingPathComponent("Fonts",isDirectory:true)
    }

    private static func fontDescriptorName(_ url: URL) -> String? {
        guard let descriptors = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              descriptors.count == 1, let descriptor = descriptors.first else { return nil }
        return CTFontDescriptorCopyAttribute(descriptor,kCTFontNameAttribute) as? String
    }

    private func registerReaderFont(at url: URL, filename: String, expectedName: String) -> Bool {
        guard Self.fontDescriptorName(url) == expectedName,
              CTFontManagerRegisterFontsForURL(url as CFURL,.process,nil) else { return false }
        registeredFontFiles[expectedName] = filename
        return true
    }

    func importReaderFont(_ source: URL) throws -> ReaderTypeface {
        let ext = source.pathExtension.lowercased()
        guard !unreadable else { throw ReplayError("Локальное хранилище недоступно.") }
        guard ext == "ttf" || ext == "otf" else { throw ReplayError("Выбери файл шрифта .ttf или .otf.") }
        let accessing = source.startAccessingSecurityScopedResource()
        defer { if accessing { source.stopAccessingSecurityScopedResource() } }
        let size = try source.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size <= Self.maximumFontBytes else { throw ReplayError("Файл шрифта превышает 20 МБ.") }
        let contents = try Data(contentsOf: source)
        guard contents.count <= Self.maximumFontBytes else { throw ReplayError("Файл шрифта превышает 20 МБ.") }
        let header = Array(contents.prefix(4))
        guard (ext == "ttf" && (header == [0,1,0,0] || header == Array("true".utf8)))
                || (ext == "otf" && (header == Array("OTTO".utf8) || header == [0,1,0,0])) else {
            throw ReplayError("Replay не распознал файл как шрифт .ttf или .otf.")
        }

        var folder = try Self.fontFolder()
        try FileManager.default.createDirectory(at: folder,withIntermediateDirectories:true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
        let filename = UUID().uuidString + "." + ext
        let destination = folder.appendingPathComponent(filename)
        try contents.write(to: destination,options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication])
        var keepFile = false
        defer { if !keepFile { try? FileManager.default.removeItem(at: destination) } }
        guard let name = Self.fontDescriptorName(destination),
              let selected = ReaderTypeface.importedFont(postScriptName:name,filename:filename) else {
            throw ReplayError("Не удалось прочитать шрифт из файла.")
        }
        if let existing = registeredFontFiles[name],
           let current = ReaderTypeface.importedFont(postScriptName: name, filename: existing) {
            return current
        }
        guard UIFont(name:name,size:17) == nil else {
            throw ReplayError("Шрифт с таким именем уже есть на iPhone. Его можно выбрать в системном списке.")
        }
        guard registerReaderFont(at: destination,filename: filename,expectedName:name) else {
            throw ReplayError("Не удалось подключить этот шрифт.")
        }
        keepFile = true
        return selected
    }
    private static func removeUnusedFontCopies(keeping selected: String?) {
        guard let folder = try? fontFolder(), let files = try? FileManager.default.contentsOfDirectory(
            at: folder,includingPropertiesForKeys: nil,options: [.skipsHiddenFiles]) else { return }
        // Unapplied previews are temporary; never remove a file referenced by the last valid settings.
        for url in files where url.lastPathComponent != selected
            && ReaderTypeface.importedFont(postScriptName: "Replay", filename: url.lastPathComponent) != nil {
            try? FileManager.default.removeItem(at: url)
        }
    }

    func applyAppearance(size: Double, hue: Double, brightness: Double, typeface: ReaderTypeface) throws {
        try change { settings in
            settings.fontSize=size
            settings.hue=hue
            settings.brightness=brightness
            settings.readerTypeface=typeface
        }
    }

    private var scale: Double { min(1,max(0.45,data.fontSize/100)) }
    var accent: Color { ReplayScreenStyle.accent(hue:data.hue,brightness:data.brightness) }

    private func change(_ update:(inout LocalState)throws->Void) throws {
        if unreadable { throw ReplayError("Запись отключена: локальные данные не удалось прочитать.") }
        var copy=data
        try update(&copy)
        try AppDisk.write(copy)
        data=copy
    }
    func persist() {
        if unreadable { return }
        do { try AppDisk.write(data) }
        catch { self.error="Не удалось сохранить изменения." }
    }
    func story(_ id:String) -> Story? { data.stories.first { $0.id==id } }
    func deleteStory(id: String) throws {
        guard !sending.contains(id) else { throw ReplayError("Дождись завершения текущего хода.") }
        try change { settings in
            guard settings.removeStory(id:id) else { throw ReplayError("Новелла уже недоступна.") }
        }
    }
    func setDraft(_ draft:String,id:String) {
        guard let i=data.stories.firstIndex(where:{$0.id==id}), data.stories[i].draft != draft else { return }
        do { try change { $0.stories[i].draft=draft } }
        catch { self.error=error.localizedDescription }
    }
    func setLibrary(_ person:Person,index:Int?) {
        do { try change {
            if let i=index, $0.library.indices.contains(i) { $0.library[i]=person }
            else { $0.library.append(person) }
        } } catch { self.error=error.localizedDescription }
    }
    func deleteLibrary(_ index:Int) {
        guard data.library.indices.contains(index) else { return }
        do { try change { $0.library.remove(at:index) } } catch { self.error=error.localizedDescription }
    }
    private func config() throws -> ModelConfig {
        let p=data.provider
        let key = p=="Демо" ? "" : try KeyVault.read(p)
        return ModelConfig(provider:p,model:data.models[p] ?? ModelClient.defaultModel(p),key:key)
    }
    func create(_ story: Story, first: String) async throws -> String {
        guard !story.title.replayTrim.isEmpty, story.people.indices.contains(story.player), !first.replayTrim.isEmpty else {
            throw ReplayError("Нужно название, активный персонаж и первый пост.")
        }
        let turn=try await ModelClient.opening(config(),story:story,first:first)
        var new=story; new.turns=[turn]; new.clearRevisions()
        try change { $0.stories.insert(new,at:0) }
        return new.id
    }
    func send(_ answer:String,id:String) async throws {
        let action=answer.replayTrim
        guard !action.isEmpty, let before=story(id), !sending.contains(id) else { return }
        sending.insert(id); defer { sending.remove(id) }
        let turn=try await ModelClient.next(config(),story:before,answer:action)
        try Task.checkCancellation()
        try change { state in
            guard let i=state.stories.firstIndex(where:{$0.id==id}),sameGenerationContext(state.stories[i],before) else {
                throw ReplayError("Новелла изменилась во время запроса. Повтори ход.")
            }
            state.stories[i].clearRevisions()
            state.stories[i].turns.append(turn)
            if state.stories[i].draft.replayTrim==action { state.stories[i].draft="" }
        }
    }
    func regenerate(_ id:String) async throws {
        guard let before=story(id),!before.turns.isEmpty,!sending.contains(id) else { return }
        guard before.revisionCount<Story.maxRevisions else { throw ReplayDataError.tooManyRevisions }
        sending.insert(id); defer { sending.remove(id) }
        let turn=try await ModelClient.regenerate(config(),story:before)
        try Task.checkCancellation()
        try change { state in
            guard let i=state.stories.firstIndex(where:{$0.id==id}),sameGenerationContext(state.stories[i],before) else {
                throw ReplayError("Новелла изменилась во время запроса. Повтори попытку.")
            }
            try state.stories[i].addRevision(turn)
        }
    }
    func selectRevision(_ index:Int,id:String) {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}),
              index>=0,index<data.stories[i].revisionCount,index != data.stories[i].revisionIndex else { return }
        do { try change { $0.stories[i].selectRevision(index) } }
        catch { self.error=error.localizedDescription }
    }
    private func sameGenerationContext(_ current:Story,_ before:Story)->Bool {
        var c=current; var b=before
        c.draft=""; b.draft=""
        return c==b
    }
    func branch(_ id:String,title:String,count:Int) throws -> String {
        guard let source=story(id) else { throw ReplayError("Новелла не найдена.") }
        let copy=try source.branch(name:title.replayTrim,keepTurns:count)
        try change { $0.stories.insert(copy,at:0) }
        return copy.id
    }
    func editPerson(_ person:Person,index:Int,id:String) {
        guard let i=data.stories.firstIndex(where:{$0.id==id}), data.stories[i].people.indices.contains(index) else { return }
        do { try change { $0.stories[i].people[index]=person } }
        catch { self.error=error.localizedDescription }
    }
    func generateOpening(title:String,era:String,world:String,people:[Person],player:Person?) async throws -> String {
        try await ModelClient.generateOpening(config(),title:title,era:era,world:world,people:people,player:player)
    }
    func randomWorld() async throws -> World { try await ModelClient.randomWorld(config()) }
    func expandWorld(era:String,notes:String) async throws -> World { try await ModelClient.expandWorld(config(),era:era,notes:notes) }
    func analyze(_ person:Person) async throws -> Person { try await ModelClient.analyze(config(),person:person) }
    func backupData() throws -> Data {
        try Backup(stories:data.stories,library:data.library).encoded()
    }
    func importBackup(_ bytes:Data) throws -> (Int,Int) {
        let copy=try Backup.read(bytes)
        var added=(0,0)
        try change { current in
            var ids=Set(current.stories.map(\.id))
            for s in copy.stories where ids.insert(s.id).inserted {
                current.stories.append(s); added.0+=1
            }
            var people=Set(current.library)
            for person in copy.library where people.insert(person).inserted {
                current.library.append(person); added.1+=1
            }
        }
        return added
    }
    func hasKey(_ provider:String) -> Bool { (try? KeyVault.read(provider).isEmpty) == false }
    func key(for provider:String) throws -> String { try KeyVault.read(provider) }
    func saveModel(_ provider:String,model:String,key:String) throws {
        if unreadable { throw ReplayError("Локальная запись отключена.") }
        if provider != "Демо", model.replayTrim.isEmpty { throw ReplayError("Укажи ID модели.") }
        if provider != "Демо", !key.replayTrim.isEmpty { try KeyVault.write(key.replayTrim, for:provider) }
        try change { $0.provider=provider; $0.models[provider]=model.replayTrim }
    }
    func removeKey(_ provider:String) throws { try KeyVault.remove(provider) }
    func checkModel(_ provider:String,model:String,key:String) async throws {
        let token = provider=="Демо" ? "" : (key.replayTrim.isEmpty ? try KeyVault.read(provider):key.replayTrim)
        try await ModelClient.check(ModelConfig(provider:provider,model:model.replayTrim,key:token))
    }
}
