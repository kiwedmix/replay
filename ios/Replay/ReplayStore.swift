import SwiftUI
import CoreText

enum ReplayTheme {
    static let bg = Color(white: 0.083)
    static let panel = Color(white: 0.128)
    static let field = Color(white: 0.065)
    static let line = Color(white: 0.27)
    static let muted = Color(white: 0.73)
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

    init() {
        pixelName=Self.fontName("replay_signal","ttf") ?? "Menlo-Bold"
        proseName=Self.fontName("tt2020","otf") ?? "Menlo-Regular"
        do { if let saved=try AppDisk.read() { data=saved } }
        catch {
            unreadable=true
            self.error="Локальные данные не удалось прочитать. Запись отключена, чтобы ничего не потерять."
        }
    }
    private static func fontName(_ file:String,_ ext:String) -> String? {
        guard let url=Bundle.main.url(forResource:file,withExtension:ext),
              let descriptors=CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              let descriptor=descriptors.first else { return nil }
        return CTFontDescriptorCopyAttribute(descriptor,kCTFontNameAttribute) as? String
    }
    func pixel(_ size: Double) -> Font { .custom(pixelName, size:size * scale, relativeTo:.headline) }
    func prose(_ size: Double) -> Font { .custom(proseName, size:size * scale, relativeTo:.body) }
    private var scale: Double { min(1,max(0.45,data.fontSize/100)) }
    var accent: Color { Color(hue: Self.hueFraction(data.hue), saturation: 0.95, brightness: min(1,max(0.55,data.brightness/100))) }
    static func hueFraction(_ h: Double) -> Double { (h.truncatingRemainder(dividingBy:360)+360).truncatingRemainder(dividingBy:360)/360 }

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
        var new=story; new.turns=[turn]
        try change { $0.stories.insert(new,at:0) }
        return new.id
    }
    func send(_ answer:String,id:String) async throws {
        let action=answer.replayTrim
        guard !action.isEmpty, let before=story(id), !sending.contains(id) else { return }
        sending.insert(id); defer { sending.remove(id) }
        let turn=try await ModelClient.next(config(),story:before,answer:action)
        try change { state in
            guard let i=state.stories.firstIndex(where:{$0.id==id}),state.stories[i].turns.count==before.turns.count else {
                throw ReplayError("Новелла изменилась во время запроса. Повтори ход.")
            }
            state.stories[i].turns.append(turn)
            if state.stories[i].draft.replayTrim==action { state.stories[i].draft="" }
        }
    }
    func branch(_ id:String,title:String,count:Int) throws -> String {
        guard var copy=story(id), count>=1, count<=copy.turns.count, !title.replayTrim.isEmpty else {
            throw ReplayError("Укажи название и место развилки.")
        }
        copy.id=UUID().uuidString; copy.title=title.replayTrim; copy.draft=""
        copy.turns=Array(copy.turns.prefix(count))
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
