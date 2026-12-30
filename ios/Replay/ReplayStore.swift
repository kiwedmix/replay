import SwiftUI
import CoreText
import UIKit

enum ReplayTheme {
    static let bg = Color(white: 0.083)
    static let panel = Color(white: 0.128)
    static let field = Color(white: 0.065)
    static let line = Color(white: 0.27)
    static let muted = Color(white: 0.84)
}
enum ReplayHeadingTier {
    case screen, navigation, card, section

    var points: CGFloat {
        switch self {
        case .screen: return 48
        case .navigation: return 38
        case .card: return 34
        case .section: return 26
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

struct GenerationSelection:Equatable {
    let provider:String
    let model:String
    let profile:String?
    let revision:UInt64
}

@MainActor final class ReplayStore: ObservableObject {
    @Published var data = LocalState()
    @Published var error: String?
    @Published private(set) var unreadable = false
    private var sending: Set<String> = []
    private var generationRevision:UInt64=0
    var generationSelection:GenerationSelection {
        GenerationSelection(provider:data.provider,
            model:data.models[data.provider] ?? ModelClient.defaultModel(data.provider),
            profile:data.provider=="ChatGPT" ? chatGPT.active : nil,revision:generationRevision)
    }
    private func selectionChanged(){generationRevision &+= 1}
    private let chatGPT = ReplayChatGPT()
    @Published private(set) var chatGPTAccount:String?
    @Published private(set) var chatGPTPlanEnabled=false
    @Published private(set) var chatGPTModels:[ChatGPTModel]=[]
    @Published private(set) var chatGPTProfiles:[ChatGPTProfile]=[]
    @Published private(set) var chatGPTActiveProfile:String?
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
        syncChatGPT()
        // Profile-specific choice is held in the local Keychain, not shared across accounts.
        data.models["ChatGPT"]=chatGPT.selectedModel ?? ""
    }
    private static func fontName(_ file:String,_ ext:String) -> String? {
        guard let url=Bundle.main.url(forResource:file,withExtension:ext),
              let descriptors=CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              let descriptor=descriptors.first else { return nil }
        return CTFontDescriptorCopyAttribute(descriptor,kCTFontNameAttribute) as? String
    }
    func pixel(_ tier: ReplayHeadingTier) -> Font {
        .custom(pixelName,size:tier.points*CGFloat(scale),relativeTo:tier.relativeTo)
    }
    func folderCountFont() -> Font { .custom(pixelName,size:76*CGFloat(scale),relativeTo:.largeTitle) }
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
        let input=try FileHandle(forReadingFrom:source)
        defer {try? input.close()}
        var contents=Data()
        while contents.count<=Self.maximumFontBytes {
            let count=min(64*1024,Self.maximumFontBytes+1-contents.count)
            guard let chunk=try input.read(upToCount:count),!chunk.isEmpty else {break}
            contents.append(chunk)
        }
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

    func applyAppearance(size: Double, hue: Double, brightness: Double, typeface: ReaderTypeface, monochrome:Bool) throws {
        try change { settings in
            settings.fontSize=size
            settings.hue=hue
            settings.brightness=brightness
            settings.readerTypeface=typeface
            settings.monochrome=monochrome
        }
    }

    private var scale: Double { ReplayTextSizing.factor(data.fontSize) }
    var accent: Color { glassPalette.accent }
    var glassPalette: ReplayGlassPalette { ReplayGlassPalette(hue:data.hue,brightness:data.brightness,monochrome:data.monochrome) }
    func glassPalette(for id:String) -> ReplayGlassPalette {
        guard let current=story(id) else {return glassPalette}
        let color=current.effectiveAccent(globalHue:data.hue,globalBrightness:data.brightness)
        return ReplayGlassPalette(hue:color.hue,brightness:color.brightness,monochrome:data.monochrome)
    }
    func saveStoryAccent(id:String,hue:Double?,brightness:Double?) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else {throw ReplayDataError.invalidStory}
        try change { $0.stories[i].setAccent(hue:hue,brightness:brightness) }
    }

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
    func setInterfaceLanguage(_ code:String) {
        let selected=ReplayLanguage.canonical(code)
        guard selected != data.interfaceLanguage else { return }
        do { try change { $0.interfaceLanguage=selected } }
        catch { self.error=error.localizedDescription }
    }

    func editStoryLanguage(id:String,language:String,formattingEnabled:Bool) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{ $0.id==id }) else {
            throw ReplayDataError.invalidStory
        }
        try change { state in
            state.stories[i].language=ReplayLanguage.canonical(language)
            state.stories[i].formattingEnabled=formattingEnabled
        }
    }

    func editResponseWords(id:String,minimum:Int,maximum:Int) throws {
        guard Story.validResponseWords(minimum:minimum,maximum:maximum) else { throw ReplayError(Story.responseWordsError) }
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else { throw ReplayDataError.invalidStory }
        try change { state in
            state.stories[i].minResponseWords=minimum
            state.stories[i].maxResponseWords=maximum
        }
    }

    func editStoryText(id:String,text:String) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{ $0.id==id }) else {
            throw ReplayDataError.invalidStory
        }
        try change { state in
            try state.stories[i].replaceEditableText(text)
        }
    }

    func editStoryPosts(id:String,original:[String],posts:[String]) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{ $0.id==id }),
              data.stories[i].turns.map(\.prose)==original else {
            throw ReplayDataError.invalidStory
        }
        try change { state in
            try state.stories[i].replaceEditablePosts(posts)
        }
    }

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
            if let i=index, $0.library.indices.contains(i) { var copy=person; copy.id=$0.library[i].id; $0.library[i]=copy }
            else if !$0.library.contains(where:{$0.id==person.id}) { $0.library.append(person) }
        } } catch { self.error=error.localizedDescription }
    }
    func deleteLibrary(_ index:Int) {
        guard data.library.indices.contains(index) else { return }
        do { try change { $0.library.remove(at:index) } } catch { self.error=error.localizedDescription }
    }
    private func config() async throws -> ModelConfig {
        let initial=generationSelection
        let p=initial.provider
        if p=="ChatGPT" {
            guard let slug=chatGPT.selectedModel,!slug.isEmpty else { throw ReplayError("Подключи ChatGPT и выбери доступную модель.") }
            let request=try await chatGPTConfig(slug:slug)
            guard generationSelection==initial else {throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.")}
            return request
        }
        let key = p=="Демо" ? "" : try KeyVault.read(p)
        return ModelConfig(provider:p,model:data.models[p] ?? ModelClient.defaultModel(p),key:key)
    }
    func create(_ story: Story, first: String) async throws -> String {
        guard !story.title.replayTrim.isEmpty, story.people.indices.contains(story.player), !first.replayTrim.isEmpty else {
            throw ReplayError("Нужно название, активный персонаж и первый пост.")
        }
        var new=story
        new.attachLinkedNotes(data.notesLibrary)
        let turn=try await ModelClient.opening(config(),story:new,first:first)
        new.turns=[turn]; new.clearRevisions()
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
    func regenerate(_ id:String,post:Int?=nil) async throws {
        guard let before=story(id),!before.turns.isEmpty,!sending.contains(id) else { return }
        let index=post ?? before.turns.count-1
        guard before.turns.indices.contains(index) else { throw ReplayDataError.invalidStory }
        guard before.revisions(at:index).count<Story.maxRevisions else { throw ReplayDataError.tooManyRevisions }
        sending.insert(id); defer { sending.remove(id) }
        var prefix=before
        prefix.turns=Array(before.turns.prefix(index+1)); prefix.clearRevisions()
        let versions=before.revisions(at:index)
        for version in versions where version != before.turns[index] { try prefix.addRevision(version) }
        prefix.selectRevision(0)
        let selection=generationSelection
        let requestConfig=try await config()
        guard generationSelection==selection else {throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.")}
        let turn:Turn
        if index==0 {
            let scene=try await ModelClient.generateOpening(requestConfig,title:before.title,era:before.era,world:before.world,people:before.people,
                player:before.people[before.player],source:before.turns[index].scene,tones:before.tones,language:before.language,
                notes:prefix.notes.filter { $0.kind != "plot" || $0.atTurn==0 },settingId:before.settingId,
                contextWindow:before.contextWindow,outputReserve:before.outputReserve,contextBudgetEnabled:before.contextBudgetEnabled,minResponseWords:before.minResponseWords,maxResponseWords:before.maxResponseWords)
            var firstContext=prefix; firstContext.turns=[]; firstContext.point=""
            try Task.checkCancellation()
            guard generationSelection==selection else {throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.")}
            turn=try await ModelClient.opening(requestConfig,story:firstContext,first:scene)
        }
        else { turn=try await ModelClient.regenerate(requestConfig,story:prefix) }
        try Task.checkCancellation()
        try change { state in
            guard let i=state.stories.firstIndex(where:{$0.id==id}),sameGenerationContext(state.stories[i],before) else {
                throw ReplayError("Новелла изменилась во время запроса. Повтори попытку.")
            }
            try state.stories[i].addRevision(turn,at:index)
        }
    }
    func selectRevision(_ index:Int,id:String) {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}),
              index>=0,index<data.stories[i].revisionCount,index != data.stories[i].revisionIndex else { return }
        do { try change { $0.stories[i].selectRevision(index) } }
        catch { self.error=error.localizedDescription }
    }
    func selectRevision(_ index:Int,id:String,post:Int) {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else { return }
        do { try change { $0.stories[i].selectRevision(index,at:post) } }
        catch { self.error=error.localizedDescription }
    }
    func editTurn(id:String,post:Int,answer:String,scene:String) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}), data.stories[i].turns.indices.contains(post),!scene.replayTrim.isEmpty else { throw ReplayDataError.invalidStory }
        try change { state in
            var value=state.stories[i].turns[post]
            value.answer=post==0 ? "" : answer
            value.scene=scene
            state.stories[i].turns[post]=value
            state.stories[i].invalidatePlotAfter(post)
            if post==0 { state.stories[i].point=value.prose }
        }
    }
    func saveSetting(_ card:SettingCard) {
        guard !card.title.replayTrim.isEmpty else { return }
        do { try change { state in
            if let i=state.settingsLibrary.firstIndex(where:{$0.id==card.id}) { state.settingsLibrary[i]=card }
            else { state.settingsLibrary.append(card) }
        } } catch { self.error=error.localizedDescription }
    }
    func deleteSetting(_ id:String) {
        do { try change { $0.settingsLibrary.removeAll(where:{$0.id==id}) } } catch { self.error=error.localizedDescription }
    }
    func editSetting(id:String,era:String,world:String,tones:[String],settingId:String?=nil) {
        guard !sending.contains(id), let i=data.stories.firstIndex(where:{$0.id==id}) else { return }
        do { try change { state in
            state.stories[i].era=era; state.stories[i].world=world; state.stories[i].tones=tones
            if let settingId {
                state.stories[i].settingId=settingId.isEmpty ? nil : settingId
                let library=state.notesLibrary
                state.stories[i].attachLinkedNotes(library)
            }
        } } catch { self.error=error.localizedDescription }
    }
    func addFolder(_ name:String) -> String? {
        guard !name.replayTrim.isEmpty else { return nil }
        let folder=StoryFolder(name:name.replayTrim)
        do { try change { $0.folders.append(folder) }; return folder.id } catch { self.error=error.localizedDescription;return nil }
    }
    func renameFolder(_ id:String,name:String) throws {
        guard !name.replayTrim.isEmpty else {throw ReplayError("Введите название папки.")}
        try change { state in
            guard state.renameFolder(id:id,name:name) else {throw ReplayError("Папка не найдена.")}
        }
    }
    func moveStory(_ id:String,to folder:String?) {
        guard let i=data.stories.firstIndex(where:{$0.id==id}) else { return }
        do { try change { $0.stories[i].folderId=folder } } catch { self.error=error.localizedDescription }
    }
    private func sameGenerationContext(_ current:Story,_ before:Story)->Bool {
        var c=current; var b=before
        c.draft=""; b.draft=""
        return c==b
    }
    func branch(_ id:String,title:String,count:Int) throws -> String {
        guard let source=story(id) else { throw ReplayError("Новелла не найдена.") }
        var copy=try source.branch(name:title.replayTrim,keepTurns:count)
        try change { state in
            if copy.folderId == nil || !state.folders.contains(where:{$0.id==copy.folderId}) {
                let folder=StoryFolder(name:source.title)
                state.folders.append(folder)
                if let i=state.stories.firstIndex(where:{$0.id==id}) { state.stories[i].folderId=folder.id }
                copy.folderId=folder.id
            }
            state.stories.insert(copy,at:0)
        }
        return copy.id
    }
    func addStoryPerson(id:String,person:Person) throws {
        guard !sending.contains(id),!person.name.replayTrim.isEmpty,let i=data.stories.firstIndex(where:{$0.id==id}) else { throw ReplayDataError.invalidStory }
        try change { state in
            guard !state.stories[i].people.contains(where:{$0.id==person.id}) else { return }
            state.stories[i].people.append(person)
            let library=state.notesLibrary
            state.stories[i].attachLinkedNotes(library)
        }
    }
    func editPerson(_ person:Person,index:Int,id:String) {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}), data.stories[i].people.indices.contains(index) else { return }
        do { try change { state in
            var copy=person; copy.id=state.stories[i].people[index].id
            state.stories[i].people[index]=copy
            let library=state.notesLibrary
            state.stories[i].attachLinkedNotes(library)
        } }
        catch { self.error=error.localizedDescription }
    }
    func generateOpening(title:String,era:String,world:String,people:[Person],player:Person?,source:String="",tones:[String]=[],language:String?=nil,settingId:String?=nil,contextWindow:Int=8192,outputReserve:Int=1024,contextBudgetEnabled:Bool=true,minResponseWords:Int=0,maxResponseWords:Int=0) async throws -> String {
        var story=Story(title:title,era:era,world:world,people:people,player:people.firstIndex(where:{$0.id==player?.id}) ?? 0,
                        tones:tones,language:language ?? data.interfaceLanguage,settingId:settingId,contextWindow:contextWindow,outputReserve:outputReserve,contextBudgetEnabled:contextBudgetEnabled,minResponseWords:minResponseWords,maxResponseWords:maxResponseWords)
        story.attachLinkedNotes(data.notesLibrary)
        return try await ModelClient.generateOpening(config(),title:title,era:era,world:world,people:people,player:player,
                    source:source,tones:tones,language:story.language,notes:story.notes,settingId:settingId,
                    contextWindow:story.contextWindow,outputReserve:story.outputReserve,contextBudgetEnabled:story.contextBudgetEnabled,minResponseWords:story.minResponseWords,maxResponseWords:story.maxResponseWords)
    }
    func saveNote(_ note:MemoryNote) throws {
        guard note.isValid else { throw ReplayError("Заполни текст заметки.") }
        let busy=sending
        try change { $0.upsertNote(note,skipping:busy) }
    }
    func deleteNote(_ id:String) throws {
        try change { $0.notesLibrary.removeAll(where:{$0.id==id}) }
    }
    func saveStoryNote(id:String,note:MemoryNote) throws {
        guard !sending.contains(id),note.isValid,let i=data.stories.firstIndex(where:{$0.id==id}) else {
            throw ReplayDataError.invalidStory
        }
        try change { state in
            if let index=state.stories[i].notes.firstIndex(where:{$0.id==note.id}) { state.stories[i].notes[index]=note }
            else {
                var copy=note
                if copy.kind=="plot",copy.atTurn==0 { copy.atTurn=state.stories[i].turns.count }
                state.stories[i].notes.append(copy)
            }
        }
    }
    func deleteStoryNote(id:String,noteId:String) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else { throw ReplayDataError.invalidStory }
        try change { $0.stories[i].notes.removeAll(where:{$0.id==noteId}) }
    }
    func attachNotes(id:String) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else { throw ReplayDataError.invalidStory }
        try change { state in
            let notes=state.notesLibrary; state.stories[i].attachLinkedNotes(notes)
        }
    }
    func editContextBudgetEnabled(id:String,enabled:Bool) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else {throw ReplayDataError.invalidStory}
        try change { $0.stories[i].contextBudgetEnabled=enabled }
    }
    func editContextWindow(id:String,window:Int) throws {
        guard let value=story(id) else { throw ReplayDataError.invalidStory }
        try editContextBudget(id:id,window:window,reserve:value.outputReserve)
    }
    func editContextBudget(id:String,window:Int,reserve:Int) throws {
        guard !sending.contains(id),let i=data.stories.firstIndex(where:{$0.id==id}) else { throw ReplayDataError.invalidStory }
        try change { $0.stories[i].setBudget(window:window,reserve:reserve) }
    }
    func proposeMemory(id:String) async throws -> String {
        guard !sending.contains(id),let before=story(id) else { throw ReplayDataError.invalidStory }
        sending.insert(id); defer { sending.remove(id) }
        let proposal=try await ModelClient.summarize(config(),story:before)
        try Task.checkCancellation()
        guard let current=story(id),sameGenerationContext(current,before) else { throw ReplayDataError.invalidStory }
        return proposal
    }
    func randomWorld(language:String?=nil) async throws -> World { try await ModelClient.randomWorld(config(),language:language ?? data.interfaceLanguage) }
    func expandWorld(era:String,notes:String,language:String?=nil) async throws -> World { try await ModelClient.expandWorld(config(),era:era,notes:notes,language:language ?? data.interfaceLanguage) }
    func analyze(_ person:Person) async throws -> Person { try await ModelClient.analyze(config(),person:person,language:data.interfaceLanguage) }
    func backupData() throws -> Data {
        try Backup(stories:data.stories,library:data.library,settingsLibrary:data.settingsLibrary,folders:data.folders,notesLibrary:data.notesLibrary).encoded()
    }
    func importBackup(_ bytes:Data) throws -> (Int,Int) {
        let copy=try Backup.read(bytes)
        var added=(0,0)
        try change { current in added=current.merge(copy) }
        return added
    }
    private func syncChatGPT() {
        chatGPTAccount=chatGPT.account;chatGPTPlanEnabled=chatGPT.planEnabled
        chatGPTProfiles=chatGPT.profiles;chatGPTActiveProfile=chatGPT.active
    }
    func signInChatGPT(newProfile:Bool=false) async throws -> Bool {
        if unreadable { throw ReplayError("Локальная запись отключена.") }
        selectionChanged()
        defer { syncChatGPT();chatGPTModels=[];data.models["ChatGPT"]=chatGPT.selectedModel ?? "" }
        return try await chatGPT.signIn(newProfile:newProfile)
    }
    func cancelChatGPTSignIn() { selectionChanged();chatGPT.cancel() }
    func selectChatGPTProfile(_ id:String) async throws {
        if unreadable { throw ReplayError("Локальная запись отключена.") }
        selectionChanged()
        try chatGPT.select(id);chatGPTModels=[];syncChatGPT();data.models["ChatGPT"]=chatGPT.selectedModel ?? ""
    }
    func signOutChatGPT() async throws {
        selectionChanged()
        defer { syncChatGPT();chatGPTModels=[] }
        try await chatGPT.signOut()
    }
    func refreshChatGPTModels() async throws {
        let id=chatGPT.active
        defer { syncChatGPT() }
        let values=try await chatGPT.models()
        guard id==chatGPT.active else { throw ReplayError("Подключение ChatGPT истекло. Войди снова.") }
        chatGPTModels=values
    }
    private func chatGPTConfig(slug:String)async throws->ModelConfig {
        let id=chatGPT.active
        defer { syncChatGPT() }
        if !chatGPTModels.contains(where:{$0.slug==slug}) { try await refreshChatGPTModels() }
        guard id==chatGPT.active,chatGPTModels.contains(where:{$0.slug==slug}) else { throw ReplayError("Выбери модель из списка этого аккаунта ChatGPT.") }
        let token=try await chatGPT.accessToken()
        try Task.checkCancellation()
        guard id==chatGPT.active,chatGPT.planEnabled else { throw ReplayError("Подключение ChatGPT истекло. Войди снова.") }
        return ModelConfig(provider:"ChatGPT",model:slug,key:token)
    }
    func savedKeys(_ provider:String)throws->SavedProviderKeys {
        guard provider != "Демо",provider != "ChatGPT" else {return .empty}
        return try KeyVault.summary(provider)
    }
    func saveModel(_ provider:String,model:String,key:String,selectedKeyID:String?) throws {
        if unreadable { throw ReplayError("Локальная запись отключена.") }
        guard ModelClient.providers.contains(provider) else {throw ReplayError("Неизвестный провайдер.")}
        selectionChanged()
        if provider=="ChatGPT" {
            guard key.replayTrim.isEmpty,chatGPT.planEnabled,chatGPTModels.contains(where:{$0.slug==model}) else { throw ReplayError("Выбери модель из списка этого аккаунта ChatGPT.") }
            let old=chatGPT.selectedModel
            try chatGPT.saveModel(model)
            do { try change { $0.provider=provider;$0.models[provider]=model } }
            catch { try? chatGPT.saveModel(old);throw error }
            return
        }
        if provider != "Демо",model.replayTrim.isEmpty {throw ReplayError("Укажи ID модели.")}
        if provider=="Демо" {
            try change { $0.provider=provider;$0.models[provider]=model.replayTrim }
        } else {
            // Vault history/selection change is atomic; a failed disk save
            // restores the previous secure item on the same actor.
            try KeyVault.save(provider,newKey:key,selectedID:selectedKeyID) {
                try change { $0.provider=provider;$0.models[provider]=model.replayTrim }
            }
        }
    }
    func removeSavedKey(_ provider:String,id:String)throws {
        guard provider != "ChatGPT",provider != "Демо" else {return}
        selectionChanged()
        try KeyVault.delete(provider,id:id)
    }
    func checkModel(_ provider:String,model:String,key:String,selectedKeyID:String?) async throws {
        if provider=="ChatGPT" {
            guard key.replayTrim.isEmpty else { throw ReplayError("Подключи ChatGPT и выбери доступную модель.") }
            try await ModelClient.check(chatGPTConfig(slug:model));return
        }
        // A temporary test uses the typed key or selected entry without
        // committing either credential or provider preference.
        let token=provider=="Демо" ? "" : (key.replayTrim.isEmpty ? try KeyVault.key(provider,id:selectedKeyID):key.replayTrim)
        try await ModelClient.check(ModelConfig(provider:provider,model:model.replayTrim,key:token))
    }
}
