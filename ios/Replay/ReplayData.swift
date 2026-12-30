import Foundation
#if canImport(Security)
import Security
#endif

private extension String {
    var nonblank: Bool { !trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}

enum ReplayLanguage {
    static let codes = ["ru","en","de"]

    static func canonical(_ value:String) -> String {
        let code=value.trimmingCharacters(in:.whitespacesAndNewlines).lowercased()
        return codes.contains(code) ? code : "ru"
    }

    static func spoken(_ values:[String]) -> [String] {
        let aliases=["russian":"ru","русский":"ru","russisch":"ru",
                     "english":"en","английский":"en","englisch":"en",
                     "german":"de","немецкий":"de","deutsch":"de"]
        var seen=Set<String>()
        return values.compactMap { raw in
            let name=raw.trimmingCharacters(in:.whitespacesAndNewlines)
            guard !name.isEmpty else { return nil }
            let key=name.folding(options:[.caseInsensitive,.widthInsensitive],locale:nil)
            let normalized=codes.contains(key) ? key : aliases[key] ?? name
            return seen.insert(normalized.folding(options:[.caseInsensitive,.widthInsensitive],locale:nil)).inserted ? normalized : nil
        }
    }
}

enum ReplayDataError: LocalizedError {
    case unsupportedBackup, backupTooLarge, tooManyRecords, tooManyRevisions, invalidStory, invalidPerson
    case incompatibleStorage, damagedStorage, missingStorage, keychainFailure, invalidPostSeparators, invalidPostContent

    var errorDescription: String? {
        switch self {
        case .unsupportedBackup: return "Этот файл не является поддерживаемой резервной копией Replay."
        case .backupTooLarge: return "Копия превышает 12 МБ."
        case .tooManyRecords: return "В копии слишком много записей."
        case .tooManyRevisions: return "Для этого поста уже сохранено 20 версий. Выбери одну и продолжи историю."
        case .invalidPostSeparators: return "Сохрани линии между постами и не оставляй посты пустыми."
        case .invalidPostContent: return "Посты не должны быть пустыми."
        case .invalidStory: return "Некорректная новелла: проверь название, персонажей и ходы."
        case .invalidPerson: return "В копии есть карточка без имени."
        case .incompatibleStorage: return "Эта версия Replay не может открыть данные более новой версии."
        case .damagedStorage: return "Не удалось прочитать локальные данные. Запись отключена, чтобы сохранить исходный файл."
        case .missingStorage: return "Не удалось открыть хранилище Replay."
        case .keychainFailure: return "Не удалось открыть хранилище API-ключей. Проверь, что устройство разблокировано."
        }
    }
}

struct Person: Codable, Hashable, Identifiable {
    var id: String
    var name: String
    var age: String
    var job: String
    var notes: String
    var traits: String
    var avatar: String
    var languages: [String]

    static let maxAvatarSize = 196_608
    private enum CodingKeys: String, CodingKey { case id, name, age, job, notes, traits, avatar, languages }

    init(name: String = "", age: String = "", job: String = "", notes: String = "",
         traits: String = "", avatar: String = "", languages: [String] = [], id:String?=nil) {
        self.id = id.flatMap { $0.nonblank ? $0 : nil } ?? Self.legacyID(name:name,age:age,job:job,notes:notes,traits:traits)
        self.name = name
        self.age = age
        self.job = job
        self.notes = notes
        self.traits = traits
        self.avatar = Self.validAvatar(avatar)
        self.languages = ReplayLanguage.spoken(languages)
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        try self.init(name: c.decodeIfPresent(String.self, forKey: .name) ?? "",
                      age: c.decodeIfPresent(String.self, forKey: .age) ?? "",
                      job: c.decodeIfPresent(String.self, forKey: .job) ?? "",
                      notes: c.decodeIfPresent(String.self, forKey: .notes) ?? "",
                      traits: c.decodeIfPresent(String.self, forKey: .traits) ?? "",
                      avatar: c.decodeIfPresent(String.self, forKey: .avatar) ?? "",
                      languages: (try? c.decode([String].self, forKey: .languages)) ?? [],
                      id: (try? c.decode(String.self, forKey:.id)))
    }

    static func legacyID(name:String,age:String,job:String,notes:String,traits:String)->String {
        let data=[name,age,job,notes,traits].joined(separator:"\u{001f}").utf8
        var hash:UInt64=0xcbf29ce484222325
        for byte in data { hash=(hash ^ UInt64(byte)) &* 0x100000001b3 }
        return "legacy-"+String(format:"%016llx",hash)
    }

    var description: String {
        let tail = traits.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !tail.isEmpty, !notes.contains(tail) else { return notes }
        guard notes.nonblank else { return tail }
        return String(notes.reversed().drop(while: { $0.isWhitespace }).reversed()) + "\n\n" + tail
    }

    static func isAdultAge(_ input: String) -> Bool {
        let bytes = input.trimmingCharacters(in: .whitespacesAndNewlines).utf8
        guard !bytes.isEmpty, bytes.allSatisfy({ (48...57).contains($0) }) else { return false }
        let digits = bytes.drop(while: { $0 == 48 })
        if digits.count != 2 { return digits.count > 2 }
        return (digits.first ?? 48) > 49 || (digits.last ?? 48) >= 56
    }

    static func canSaveAge(_ value: String, initial: String = "") -> Bool {
        !value.nonblank || value == initial || isAdultAge(value)
    }

    private static func validAvatar(_ avatar: String) -> String {
        guard avatar.utf8.count <= maxAvatarSize,
              avatar.isEmpty || Data(base64Encoded: avatar) != nil else { return "" }
        return avatar
    }
}

struct Turn: Codable, Hashable {
    var answer: String
    var scene: String
    var options: [String]

    private enum CodingKeys: String, CodingKey { case answer, scene, options }

    init(answer: String = "", scene: String, options: [String]) {
        self.answer = answer
        self.scene = scene
        self.options = options
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        try self.init(answer: c.decodeIfPresent(String.self, forKey: .answer) ?? "",
                      scene: c.decode(String.self, forKey: .scene),
                      options: c.decode([String].self, forKey: .options))
        guard isValid else { throw ReplayDataError.invalidStory }
    }

    var isValid: Bool {
        let clean = options.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        return scene.nonblank && clean.count == 4 && clean.allSatisfy { !$0.isEmpty } && Set(clean).count == 4
    }

    var prose: String {
        guard answer.nonblank else { return scene }
        let marker = " действует: «" + answer + "».\n\n"
        guard let range = scene.range(of: marker), range.lowerBound != scene.startIndex,
              !scene[..<range.lowerBound].contains("\n") else { return scene }
        let rest = String(scene[range.upperBound...])
        switch rest {
        case "С другой стороны донёсся короткий стук. Кто-то явно пытался привлечь внимание, не выдавая себя.",
             "Собеседник замолчал и положил на стол сложенную записку. На полях повторялось одно и то же имя.",
             "Всё стихло. Остался след, который можно проверить сейчас, пока о нём не узнал никто другой.":
            return rest
        default: return scene
        }
    }
}


/// A library record or a value-copy attached to one story. Notes are data, not prompt commands.
struct MemoryNote: Codable, Identifiable, Hashable {
    var id:String = UUID().uuidString
    var title:String = ""
    var text:String = ""
    var tags:[String] = []
    var kind:String = "ordinary"
    var personIds:[String] = []
    var settingIds:[String] = []
    var storyIds:[String] = []
    var knownBy:[String] = []
    var enabled:Bool = true
    var atTurn:Int = 0

    init(id:String=UUID().uuidString,title:String="",text:String="",tags:[String]=[],kind:String="ordinary",
         personIds:[String]=[],settingIds:[String]=[],storyIds:[String]=[],knownBy:[String]=[],
         enabled:Bool=true,atTurn:Int=0) {
        self.id=id; self.title=title; self.text=text; self.tags=tags
        self.kind=["ordinary","critical","plot"].contains(kind) ? kind : "ordinary"
        self.personIds=personIds; self.settingIds=settingIds; self.storyIds=storyIds
        self.knownBy=knownBy.contains("author") ? ["author"] : knownBy
        self.enabled=enabled; self.atTurn=max(0,atTurn)
    }
    private enum CodingKeys:String,CodingKey {
        case id,title,text,tags,kind,personIds,settingIds,storyIds,knownBy,enabled,atTurn
    }
    init(from decoder:Decoder)throws {
        let c=try decoder.container(keyedBy:CodingKeys.self)
        try self.init(id:c.decode(String.self,forKey:.id),
                      title:c.decodeIfPresent(String.self,forKey:.title) ?? "",
                      text:c.decode(String.self,forKey:.text),
                      tags:c.decodeIfPresent([String].self,forKey:.tags) ?? [],
                      kind:c.decodeIfPresent(String.self,forKey:.kind) ?? "ordinary",
                      personIds:c.decodeIfPresent([String].self,forKey:.personIds) ?? [],
                      settingIds:c.decodeIfPresent([String].self,forKey:.settingIds) ?? [],
                      storyIds:c.decodeIfPresent([String].self,forKey:.storyIds) ?? [],
                      knownBy:c.decodeIfPresent([String].self,forKey:.knownBy) ?? [],
                      enabled:c.decodeIfPresent(Bool.self,forKey:.enabled) ?? true,
                      atTurn:c.decodeIfPresent(Int.self,forKey:.atTurn) ?? 0)
    }
    var isValid:Bool { id.nonblank && text.nonblank && ["ordinary","critical","plot"].contains(kind) && atTurn>=0 }
    func matches(_ story:Story)->Bool {
        if storyIds.contains(story.id) { return true }
        if let settingId=story.settingId,settingIds.contains(settingId) { return true }
        return story.people.contains { personIds.contains($0.id) }
    }
    func promptData(_ story:Story)->[String:Any] {
        let audience = knownBy.map { value in story.people.first(where:{$0.id==value})?.name ?? value }
        return ["title":title,"text":text,"kind":kind,"tags":tags,"knownBy":audience]
    }
}

struct SettingCard: Codable, Identifiable, Hashable {
    var id = UUID().uuidString
    var title = ""
    var era = ""
    var world = ""
}
struct StoryFolder: Codable, Identifiable, Hashable {
    var id = UUID().uuidString
    var name: String
}
struct HistoricalRevision: Codable, Hashable {
    var alternatives: [Turn]
    var selectedRevision: Int
}

// Pure color math is shared by the rendered SwiftUI palette and the offline contrast fixtures.
enum ReplayLayoutSizing {
    static func settingCardHeight(width:Double,idealHeight:Double)->Double {
        min(max(0,width)*0.75,max(0,idealHeight))
    }
}
enum ReplayTextSizing {
    static func factor(_ percent:Double)->Double {
        percent.isFinite ? min(1,max(0.45,percent/100)) : 0.90
    }
}
enum ReplayGlassColors {
    typealias RGB=(Double,Double,Double)
    static func hsl(_ hue:Double,_ saturation:Double,_ light:Double)->RGB {
        let h=((hue.truncatingRemainder(dividingBy:360)+360).truncatingRemainder(dividingBy:360))/60
        let c=(1-abs(2*light-1))*saturation
        let x=c*(1-abs(h.truncatingRemainder(dividingBy:2)-1)), m=light-c/2
        let base:RGB
        switch Int(h) {
        case 0:base=(c,x,0)
        case 1:base=(x,c,0)
        case 2:base=(0,c,x)
        case 3:base=(0,x,c)
        case 4:base=(x,0,c)
        default:base=(c,0,x)
        }
        return (base.0+m,base.1+m,base.2+m)
    }
    static func mix(_ base:RGB,_ layer:RGB,_ alpha:Double)->RGB {
        (base.0*(1-alpha)+layer.0*alpha,base.1*(1-alpha)+layer.1*alpha,base.2*(1-alpha)+layer.2*alpha)
    }
    static func luminance(_ rgb:RGB)->Double {
        func linear(_ v:Double)->Double {v<=0.04045 ? v/12.92 : pow((v+0.055)/1.055,2.4)}
        return 0.2126*linear(rgb.0)+0.7152*linear(rgb.1)+0.0722*linear(rgb.2)
    }
    static func contrast(_ a:RGB,_ b:RGB)->Double {
        let l=luminance(a),r=luminance(b)
        return (max(l,r)+0.05)/(min(l,r)+0.05)
    }
    static func strength(_ brightness:Double)->Double {0.72+0.28*min(100,max(10,brightness))/100}
    static func maximumCard(_ hue:Double,_ brightness:Double,fresh:Bool=false)->RGB {
        // Conservative overlapping glow maxima, including base and tinted foreground card.
        let k=strength(brightness)
        var rgb=hsl(hue,0.47,0.09)
        rgb=mix(rgb,hsl(hue,0.60,0.29),0.75*k)
        rgb=mix(rgb,hsl(hue-20,0.54,0.26),0.32*k)
        rgb=mix(rgb,hsl(hue+20,0.54,0.26),0.32*k)
        rgb=mix(rgb,hsl(hue-20,0.80,0.47),0.22*k)
        rgb=mix(rgb,hsl(hue+20,0.80,0.47),0.24*k)
        rgb=mix(rgb,(0,0,0),0.45)
        // Approximate the muted dark system material as a neutral grey layer; native blur depends on backdrop.
        rgb=mix(rgb,(0.33,0.33,0.33),0.19)
        rgb=mix(rgb,(0,0,0),0.29)
        return mix(rgb,hsl(hue,0.38,0.62),fresh ? 0.21 : 0.12)
    }
}
struct Story: Codable, Identifiable, Hashable {
    var id: String
    var title: String
    var era: String
    var world: String
    var point: String
    var people: [Person]
    var player: Int
    var turns: [Turn]
    var draft: String
    var folderId: String?
    var tones: [String] = []
    var language: String = "ru"
    var formattingEnabled = true
    var notes:[MemoryNote] = []
    var settingId:String?
    var contextWindow:Int = 8192
    var contextBudgetEnabled:Bool = true
    var outputReserve:Int = 1024
    var minResponseWords:Int = 0
    var maxResponseWords:Int = 0
    var accentHue: Double?
    var accentBrightness: Double?
    private var historicalRevisions: [String:HistoricalRevision] = [:]

    // The chosen version remains in turns.last so every existing reader/export sees it.
    // These optional backup fields keep the remaining versions in chronological order.
    static let maxRevisions = 20
    private var alternatives: [Turn]?
    private var selectedRevision: Int?

    private enum CodingKeys: String, CodingKey { case id, title, era, world, point, people, player, turns, draft, alternatives, selectedRevision, folderId, tones, historicalRevisions, accentHue, accentBrightness, language, formattingEnabled, notes, settingId, contextWindow, contextBudgetEnabled, outputReserve, minResponseWords, maxResponseWords }

    init(id: String = UUID().uuidString, title: String, era: String = "", world: String = "",
         point: String = "", people: [Person], player: Int, turns: [Turn] = [], draft: String = "", folderId: String? = nil, tones: [String] = [], accentHue:Double?=nil, accentBrightness:Double?=nil, language:String="ru", formattingEnabled:Bool=true, notes:[MemoryNote]=[], settingId:String?=nil, contextWindow:Int=8192, outputReserve:Int=1024, contextBudgetEnabled:Bool=true, minResponseWords:Int=0, maxResponseWords:Int=0) {
        self.id = id
        self.title = title
        self.era = era
        self.world = world
        self.point = point
        self.people = people
        self.player = player
        self.turns = turns
        self.draft = draft
        self.folderId = folderId
        self.tones = tones
        self.language = ReplayLanguage.canonical(language)
        self.formattingEnabled = formattingEnabled
        self.notes=notes; self.settingId=settingId
        self.contextBudgetEnabled=contextBudgetEnabled
        setBudget(window:contextWindow,reserve:outputReserve)
        let lo=(0...Self.responseWordLimit).contains(minResponseWords) ? minResponseWords : 0
        let hi=(0...Self.responseWordLimit).contains(maxResponseWords) ? maxResponseWords : 0
        if Self.validResponseWords(minimum:lo,maximum:hi) {
            self.minResponseWords=lo;self.maxResponseWords=hi
        }
        setAccent(hue:accentHue,brightness:accentBrightness)
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        try self.init(id: c.decode(String.self, forKey: .id),
                      title: c.decode(String.self, forKey: .title),
                      era: c.decodeIfPresent(String.self, forKey: .era) ?? "",
                      world: c.decodeIfPresent(String.self, forKey: .world) ?? "",
                      point: c.decodeIfPresent(String.self, forKey: .point) ?? "",
                      people: c.decode([Person].self, forKey: .people),
                      player: c.decode(Int.self, forKey: .player),
                      turns: c.decode([Turn].self, forKey: .turns),
                      draft: c.decodeIfPresent(String.self, forKey: .draft) ?? "",
                      folderId: c.decodeIfPresent(String.self, forKey: .folderId),
                      tones: c.decodeIfPresent([String].self, forKey: .tones) ?? [],
                      accentHue: (try? c.decodeIfPresent(Double.self,forKey:.accentHue)) ?? nil,
                      accentBrightness: (try? c.decodeIfPresent(Double.self,forKey:.accentBrightness)) ?? nil,
                      language: (try? c.decode(String.self,forKey:.language)) ?? "ru",
                      formattingEnabled: (try? c.decode(Bool.self,forKey:.formattingEnabled)) ?? true,
                      notes: c.decodeIfPresent([MemoryNote].self,forKey:.notes) ?? [],
                      settingId: c.decodeIfPresent(String.self,forKey:.settingId),
                      contextWindow: (try? c.decode(Int.self,forKey:.contextWindow)) ?? 8192,
                      outputReserve: (try? c.decode(Int.self,forKey:.outputReserve)) ?? 1024,
                      contextBudgetEnabled:(try? c.decode(Bool.self,forKey:.contextBudgetEnabled)) ?? true,
                      minResponseWords: (try? c.decode(Int.self,forKey:.minResponseWords)) ?? 0,
                      maxResponseWords: (try? c.decode(Int.self,forKey:.maxResponseWords)) ?? 0)
        historicalRevisions = (try? c.decode([String:HistoricalRevision].self, forKey: .historicalRevisions)) ?? [:]
        historicalRevisions = historicalRevisions.filter { key, value in
            guard let i=Int(key), i >= 0, i < turns.count-1 else { return false }
            return !value.alternatives.isEmpty && value.alternatives.count < Self.maxRevisions && (0...value.alternatives.count).contains(value.selectedRevision) && value.alternatives.allSatisfy(\.isValid)
        }
        if let storedAlternatives=try? c.decode([Turn].self,forKey:.alternatives),
           !storedAlternatives.isEmpty {
            alternatives=storedAlternatives
            selectedRevision=(try? c.decode(Int.self,forKey:.selectedRevision)) ?? 0
            // A damaged optional revision must not hide a valid main story.
            if !isValid { clearRevisions() }
        }
        guard isValid else { throw ReplayDataError.invalidStory }
    }

    var isValid: Bool {
        guard id.nonblank,title.nonblank,people.indices.contains(player),turns.allSatisfy(\.isValid),
              notes.allSatisfy(\.isValid),Set(notes.map(\.id)).count==notes.count,
              Self.validResponseWords(minimum:minResponseWords,maximum:maxResponseWords) else { return false }
        guard let inactive=alternatives else { return selectedRevision==nil }
        guard !turns.isEmpty,let index=selectedRevision,!inactive.isEmpty,
              inactive.count<Self.maxRevisions,(0...inactive.count).contains(index) else { return false }
        return inactive.allSatisfy(\.isValid)
    }
    static let responseWordLimit=3000
    static let responseWordsError="Введи целые числа от 1 до 3000; минимум не должен превышать максимум."
    static func validResponseWords(minimum:Int,maximum:Int)->Bool {
        (0...responseWordLimit).contains(minimum) && (0...responseWordLimit).contains(maximum) &&
        (minimum==0 || maximum==0 || minimum<=maximum)
    }
    static func parseResponseWords(minimum:String,maximum:String)->(minimum:Int,maximum:Int)? {
        let a=minimum.trimmingCharacters(in:.whitespacesAndNewlines),b=maximum.trimmingCharacters(in:.whitespacesAndNewlines)
        guard (a.isEmpty || a.utf8.allSatisfy({ (48...57).contains($0) })),
              (b.isEmpty || b.utf8.allSatisfy({ (48...57).contains($0) })),
              let lo=Int(a.isEmpty ? "0" : a),let hi=Int(b.isEmpty ? "0" : b),
              validResponseWords(minimum:lo,maximum:hi) else { return nil }
        return (lo,hi)
    }
    mutating func setBudget(window:Int,reserve:Int) {
        contextWindow=min(131072,max(2048,window))
        outputReserve=min(8192,min(contextWindow/2,max(256,reserve)))
    }
    mutating func attachLinkedNotes(_ library:[MemoryNote]) {
        var ids=Set(notes.map(\.id))
        let additions=library.filter { $0.matches(self) && ids.insert($0.id).inserted }
        notes += additions
    }
    mutating func invalidatePlotAfter(_ retainedCount:Int) {
        for i in notes.indices where notes[i].kind=="plot" && notes[i].atTurn>retainedCount {
            notes[i].enabled=false
        }
    }
    mutating func setAccent(hue:Double?,brightness:Double?) {
        guard let hue, let brightness, hue.isFinite, brightness.isFinite else {
            accentHue=nil; accentBrightness=nil;return
        }
        accentHue=min(359,max(0,hue));accentBrightness=min(100,max(10,brightness))
    }
    func effectiveAccent(globalHue:Double,globalBrightness:Double)->(hue:Double,brightness:Double) {
        (accentHue ?? globalHue,accentBrightness ?? globalBrightness)
    }
    var revisionCount: Int { turns.isEmpty ? 0 : (alternatives?.count ?? 0)+1 }
    var revisionIndex: Int { selectedRevision ?? 0 }
    var revisions: [Turn] {
        guard let latest=turns.last else { return [] }
        var versions=alternatives ?? []
        versions.insert(latest,at:min(revisionIndex,versions.count))
        return versions
    }
    mutating func addRevision(_ new:Turn) throws {
        guard !turns.isEmpty,new.isValid else {
            throw ReplayDataError.invalidStory
        }
        let currentVersions=revisions
        guard currentVersions.count<Self.maxRevisions else {
            throw ReplayDataError.tooManyRevisions
        }
        alternatives=currentVersions; selectedRevision=currentVersions.count
        turns[turns.count-1]=new
        invalidatePlotAfter(turns.count-1)
    }
    mutating func selectRevision(_ index:Int) {
        var versions=revisions
        guard versions.indices.contains(index),index != revisionIndex else { return }
        let chosen=versions.remove(at:index)
        turns[turns.count-1]=chosen
        if turns.count==1 { point=chosen.prose }
        alternatives=versions; selectedRevision=index
        invalidatePlotAfter(turns.count-1)
    }
    func revisionIndex(at post:Int) -> Int {
        post == turns.count-1 ? revisionIndex : historicalRevisions[String(post)]?.selectedRevision ?? 0
    }
    func revisions(at post:Int) -> [Turn] {
        guard turns.indices.contains(post) else { return [] }
        if post == turns.count-1 { return revisions }
        var values=historicalRevisions[String(post)]?.alternatives ?? []
        values.insert(turns[post],at:min(values.count,revisionIndex(at:post)))
        return values
    }
    mutating func selectRevision(_ index:Int,at post:Int) {
        if post == turns.count-1 { selectRevision(index); return }
        var values=revisions(at:post)
        guard values.indices.contains(index), index != revisionIndex(at:post) else { return }
        turns[post]=values.remove(at:index)
        if post==0 { point=turns[post].prose }
        historicalRevisions[String(post)]=HistoricalRevision(alternatives:values,selectedRevision:index)
        invalidatePlotAfter(post)
    }
    mutating func addRevision(_ new:Turn,at post:Int) throws {
        if post == turns.count-1 { try addRevision(new); return }
        let values=revisions(at:post)
        guard !values.isEmpty,new.isValid else { throw ReplayDataError.invalidStory }
        guard values.count<Self.maxRevisions else { throw ReplayDataError.tooManyRevisions }
        turns[post]=new
        historicalRevisions[String(post)]=HistoricalRevision(alternatives:values,selectedRevision:values.count)
        invalidatePlotAfter(post)
    }
    mutating func clearRevisions() { alternatives=nil; selectedRevision=nil }
    var narrative: String { turns.map(\.prose).joined(separator: "\n\n") }

    private var postDelimiter: String {
        let line = String(repeating:"—",count:24)
        var suffix = ""
        var index = 0
        let lines = Set(turns.flatMap { $0.prose.components(separatedBy:.newlines).map { $0.trimmingCharacters(in:.whitespaces) } })
        while lines.contains(line+suffix) {
            index += 1
            suffix = " \(index)"
        }
        return "\n\n"+line+suffix+"\n\n"
    }

    var editableText: String { turns.map(\.prose).joined(separator:postDelimiter) }

    mutating func replaceEditableText(_ value:String) throws {
        func unix(_ source:String)->String {
            source.replacingOccurrences(of:"\r\n",with:"\n").replacingOccurrences(of:"\r",with:"\n")
        }
        let delimiter=postDelimiter.trimmingCharacters(in:.newlines)
        var blocks=[String](),block=[String]()
        var afterDelimiter=false
        for line in unix(value).components(separatedBy:"\n") {
            if line.trimmingCharacters(in:.whitespaces)==delimiter {
                if block.last=="" { block.removeLast() }
                blocks.append(block.joined(separator:"\n"))
                block=[]; afterDelimiter=true
            } else if afterDelimiter && line.isEmpty {
                afterDelimiter=false
            } else {
                block.append(line); afterDelimiter=false
            }
        }
        blocks.append(block.joined(separator:"\n"))
        guard blocks.count==turns.count,blocks.allSatisfy(\.nonblank) else { throw ReplayDataError.invalidPostSeparators }
        try replaceEditablePosts(blocks)
    }

    // The full editor draws separators outside the editable fields. Save the blocks directly,
    // so even literal rows of dashes in prose cannot be mistaken for structural boundaries.
    mutating func replaceEditablePosts(_ posts:[String]) throws {
        func unix(_ source:String)->String {
            source.replacingOccurrences(of:"\r\n",with:"\n").replacingOccurrences(of:"\r",with:"\n")
        }
        let blocks=posts.map(unix)
        guard blocks.count==turns.count,blocks.allSatisfy(\.nonblank) else { throw ReplayDataError.invalidPostContent }
        for i in turns.indices where blocks[i] != unix(turns[i].prose) {
            invalidatePlotAfter(i)
            turns[i].scene=blocks[i]
            if i==0 { point=blocks[i] }
        }
    }

    private static func plainMarkdown(_ text:String)->String {
        let patterns=[
            #"(?m)^[ \t]{0,3}#{1,6}[ \t]+(.+)$"#,
            #"(?m)^[ \t]{0,3}>[ \t]?(.+)$"#,
            #"(?<!\\)!?\[([^\]\n]+)\]\([^\s)\n]+(?:[ \t]+\"[^\"\n]*\")?\)"#,
            #"(?<!\\)\x60([^\x60\n]+)\x60"#,
            #"(?<!\\)\*\*(?=\S)([^\n]+?\S|\S)\*\*"#,
            #"(?<![\p{L}\p{N}\\])__(?=\S)([^\n]+?\S|\S)__(?![\p{L}\p{N}])"#,
            #"(?<!\\)~~(?=\S)([^\n]+?\S|\S)~~"#,
            #"(?<![\\*])\*(?!\*|\s)([^\n]+?\S|\S)\*(?!\*)"#,
            #"(?<![\p{L}\p{N}\\_])_(?!_|\s)([^\n]+?\S|\S)_(?![\p{L}\p{N}_])"#
        ]
        let plain=patterns.reduce(text) { input,pattern in
            input.replacingOccurrences(of:pattern,with:"$1",options:.regularExpression)
        }
        return plain.replacingOccurrences(of:#"\\([\\\x60*_\[\]~#>])"#,with:"$1",options:.regularExpression)
    }

    func exportText() -> String { title + "\n\n" + (formattingEnabled ? narrative : Self.plainMarkdown(narrative)) + "\n" }

    func exportMarkdown() -> String {
        let heading = title.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
        return "# " + heading + "\n\n" + narrative + "\n"
    }

    func branch(name: String, keepTurns: Int) throws -> Story {
        guard name.nonblank, keepTurns >= 1, keepTurns <= turns.count else { throw ReplayDataError.invalidStory }
        var copy = self
        copy.id = UUID().uuidString
        copy.title = name
        copy.turns = Array(turns.prefix(keepTurns))
        copy.notes = notes.filter { $0.kind != "plot" || $0.atTurn <= keepTurns }
        copy.clearRevisions()
        copy.historicalRevisions = copy.historicalRevisions.filter { (Int($0.key) ?? keepTurns) < keepTurns-1 }
        copy.draft = ""
        return copy
    }
}

struct Backup: Codable {
    static let supportedFormat = "replay-local-backup"
    static let maximumBytes = 12 * 1024 * 1024
    static let maximumRecords = 5_000
    var format: String = Self.supportedFormat
    var version: Int = 1
    var stories: [Story] = []
    var library: [Person] = []
    var settingsLibrary: [SettingCard] = []
    var folders: [StoryFolder] = []
    var notesLibrary:[MemoryNote] = []

    private enum CodingKeys:String,CodingKey { case format,version,stories,library,settingsLibrary,folders,notesLibrary }
    init(stories:[Story]=[],library:[Person]=[],settingsLibrary:[SettingCard]=[],folders:[StoryFolder]=[],notesLibrary:[MemoryNote]=[]) {
        self.stories=stories; self.library=library; self.settingsLibrary=settingsLibrary; self.folders=folders; self.notesLibrary=notesLibrary
    }
    init(from decoder:Decoder) throws {
        let c=try decoder.container(keyedBy:CodingKeys.self)
        format=try c.decode(String.self,forKey:.format)
        version=try c.decode(Int.self,forKey:.version)
        stories=try c.decode([Story].self,forKey:.stories)
        library=try c.decode([Person].self,forKey:.library)
        settingsLibrary=try c.decodeIfPresent([SettingCard].self,forKey:.settingsLibrary) ?? []
        folders=try c.decodeIfPresent([StoryFolder].self,forKey:.folders) ?? []
        notesLibrary=try c.decodeIfPresent([MemoryNote].self,forKey:.notesLibrary) ?? []
    }
    static func read(_ data: Data) throws -> Backup {
        guard data.count <= maximumBytes else { throw ReplayDataError.backupTooLarge }
        let backup: Backup
        do {
            backup = try JSONDecoder().decode(Self.self, from: data)
        } catch let error as ReplayDataError {
            throw error
        } catch {
            throw ReplayDataError.unsupportedBackup
        }
        try backup.validate()
        return backup
    }

    static func read(from url: URL) throws -> Backup {
        #if os(iOS) || os(macOS)
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        #endif
        let input = try FileHandle(forReadingFrom: url)
        defer { try? input.close() }
        var bytes = Data()
        while bytes.count <= maximumBytes {
            let count = min(64 * 1024, maximumBytes + 1 - bytes.count)
            guard let chunk = try input.read(upToCount: count), !chunk.isEmpty else { break }
            bytes.append(chunk)
        }
        return try read(bytes)
    }

    func encoded() throws -> Data {
        try validate()
        let encoder = JSONEncoder()
        // A JSON writer can otherwise escape each slash in a base64 avatar.
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        let bytes = try encoder.encode(self)
        guard bytes.count <= Self.maximumBytes else { throw ReplayDataError.backupTooLarge }
        return bytes
    }

    private func validate() throws {
        guard self.format == Self.supportedFormat, version == 1 else { throw ReplayDataError.unsupportedBackup }
        guard stories.count <= Self.maximumRecords, library.count <= Self.maximumRecords, settingsLibrary.count <= Self.maximumRecords, folders.count <= Self.maximumRecords, notesLibrary.count <= Self.maximumRecords else {
            throw ReplayDataError.tooManyRecords
        }
        guard stories.allSatisfy({ $0.isValid && !$0.turns.isEmpty }),
              Set(stories.map(\.id)).count == stories.count else { throw ReplayDataError.invalidStory }
        guard library.allSatisfy({ $0.name.nonblank }), Set(settingsLibrary.map(\.id)).count == settingsLibrary.count, Set(folders.map(\.id)).count == folders.count,
              notesLibrary.allSatisfy(\.isValid),Set(notesLibrary.map(\.id)).count==notesLibrary.count else { throw ReplayDataError.invalidPerson }
    }
}

enum ReaderTypeface: Equatable, Codable {
    case book, system, installed(String), file(name: String, filename: String)

    init(from decoder: Decoder) throws {
        let value = try decoder.singleValueContainer().decode(String.self)
        if value == "system" { self = .system }
        else if value.hasPrefix("installed:"),
                let selected = Self.installedFont(postScriptName: String(value.dropFirst(10))) {
            self = selected
        } else if value.hasPrefix("file:") {
            let parts = value.split(separator: ":", maxSplits: 2, omittingEmptySubsequences: false)
            self = parts.count == 3 ? Self.importedFont(postScriptName: String(parts[2]), filename: String(parts[1])) ?? .book : .book
        } else { self = .book }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .book: try c.encode("tt2020")
        case .system: try c.encode("system")
        case .installed(let name): try c.encode(Self.isValidPostScriptName(name) ? "installed:" + name : "tt2020")
        case .file(let name, let filename):
            try c.encode(Self.importedFont(postScriptName: name, filename: filename) == nil ? "tt2020" : "file:" + filename + ":" + name)
        }
    }

    static func installedFont(postScriptName name: String) -> Self? {
        isValidPostScriptName(name) ? .installed(name) : nil
    }

    static func importedFont(postScriptName name: String, filename: String) -> Self? {
        let parts = filename.split(separator: ".", omittingEmptySubsequences: false)
        guard isValidPostScriptName(name), parts.count == 2, parts[0].utf8.count == 36,
              let id = UUID(uuidString: String(parts[0])), id.uuidString == parts[0],
              parts[1] == "ttf" || parts[1] == "otf" else { return nil }
        return .file(name: name, filename: filename)
    }

    private static func isValidPostScriptName(_ name: String) -> Bool {
        let bytes = name.utf8
        let reserved = "()<>[]{}/%".utf8
        return !bytes.isEmpty && bytes.count <= 127
            && bytes.allSatisfy { (33...126).contains($0) && !reserved.contains($0) }
    }
}

struct LocalState: Codable {
    var stories: [Story] = []
    var library: [Person] = []
    var settingsLibrary: [SettingCard] = []
    var folders: [StoryFolder] = []
    var notesLibrary:[MemoryNote] = []
    var interfaceLanguage = "ru"
    var provider = "Демо"
    var models: [String: String] = [:]
    var fontSize: Double = 90
    var readerTypeface: ReaderTypeface = .book
    var hue: Double = 189
    var brightness: Double = 91
    var monochrome: Bool = false
    private var schemaVersion = 1

    private enum CodingKeys: String, CodingKey {
        case stories, library, settingsLibrary, folders, notesLibrary, provider, models, fontSize, readerTypeface, hue, brightness, monochrome, interfaceLanguage, schemaVersion
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        schemaVersion = try c.decodeIfPresent(Int.self, forKey: .schemaVersion) ?? 1
        guard schemaVersion == 1 else { throw ReplayDataError.incompatibleStorage }
        stories = try c.decode([Story].self, forKey: .stories)
        library = try c.decode([Person].self, forKey: .library)
        settingsLibrary = try c.decodeIfPresent([SettingCard].self,forKey:.settingsLibrary) ?? []
        folders = try c.decodeIfPresent([StoryFolder].self,forKey:.folders) ?? []
        notesLibrary = try c.decodeIfPresent([MemoryNote].self,forKey:.notesLibrary) ?? []
        interfaceLanguage = ReplayLanguage.canonical((try? c.decode(String.self,forKey:.interfaceLanguage)) ?? "ru")
        provider = try c.decodeIfPresent(String.self, forKey: .provider) ?? "Демо"
        models = try c.decodeIfPresent([String: String].self, forKey: .models) ?? [:]
        fontSize = try c.decodeIfPresent(Double.self, forKey: .fontSize) ?? 90
        // A missing or unfamiliar font preference must never block access to the library.
        readerTypeface = (try? c.decode(ReaderTypeface.self, forKey: .readerTypeface)) ?? .book
        hue = try c.decodeIfPresent(Double.self, forKey: .hue) ?? 189
        brightness = try c.decodeIfPresent(Double.self, forKey: .brightness) ?? 91
        monochrome = (try? c.decode(Bool.self,forKey:.monochrome)) ?? false
        guard isValid else { throw ReplayDataError.damagedStorage }
    }

    private var isValid: Bool {
        stories.allSatisfy(\.isValid) && Set(stories.map(\.id)).count == stories.count
            && library.allSatisfy { $0.name.nonblank } && notesLibrary.allSatisfy(\.isValid)
            && Set(notesLibrary.map(\.id)).count==notesLibrary.count && fontSize.isFinite && hue.isFinite && brightness.isFinite
    }

    fileprivate func validate() throws {
        guard isValid else { throw ReplayDataError.damagedStorage }
    }

    /// Story IDs are unique. A branch and its source may share a title, so never delete by title.
    @discardableResult
    mutating func removeStory(id: String) -> Bool {
        guard let index = stories.firstIndex(where: { $0.id == id }) else { return false }
        stories.remove(at: index)
        return true
    }

    /// Rename only the selected ID. The saved story/branch references remain unchanged.
    @discardableResult
    mutating func renameFolder(id:String,name:String)->Bool {
        let cleaned=name.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !cleaned.isEmpty,let index=folders.firstIndex(where:{$0.id==id}) else {return false}
        folders[index].name=cleaned
        return true
    }

    /// A library change may add new linked snapshots, but never changes existing story-local values.
    /// Stories with an in-flight model request are excluded until the author next attaches links.
    mutating func upsertNote(_ note:MemoryNote,skipping storyIDs:Set<String> = []) {
        if let index=notesLibrary.firstIndex(where:{$0.id==note.id}) { notesLibrary[index]=note }
        else { notesLibrary.append(note) }
        for i in stories.indices where !storyIDs.contains(stories[i].id) {
            stories[i].attachLinkedNotes([note])
        }
    }

    /// Keep a newer local copy when the same story ID is imported.
    mutating func merge(_ backup: Backup) -> (stories: Int, people: Int) {
        var storyIDs = Set(stories.map(\.id))
        var cards = Set(library.map(\.id))
        let additions = backup.stories.filter { storyIDs.insert($0.id).inserted }
        let newPeople = backup.library.filter { cards.insert($0.id).inserted }
        var settingIDs = Set(settingsLibrary.map(\.id)); settingsLibrary += backup.settingsLibrary.filter { settingIDs.insert($0.id).inserted }
        var folderIDs = Set(folders.map(\.id)); folders += backup.folders.filter { folderIDs.insert($0.id).inserted }
        var noteIDs=Set(notesLibrary.map(\.id)); notesLibrary += backup.notesLibrary.filter { noteIDs.insert($0.id).inserted }
        stories.append(contentsOf: additions)
        library.append(contentsOf: newPeople)
        return (additions.count, newPeople.count)
    }
}

enum AppDisk {
    private static let lock = NSLock()

    private static func localURL() throws -> URL {
        guard let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            throw ReplayDataError.missingStorage
        }
        return support.appendingPathComponent("Replay", isDirectory: true).appendingPathComponent("local-v1.json")
    }

    static func read() throws -> LocalState? { try read(from: localURL()) }
    static func write(_ value: LocalState) throws { try write(value, to: localURL()) }

    static func read(from url: URL) throws -> LocalState? {
        lock.lock()
        defer { lock.unlock() }
        return try readLocked(from: url)
    }

    static func write(_ value: LocalState, to url: URL) throws {
        lock.lock()
        defer { lock.unlock() }
        try value.validate()
        // Refuse to overwrite corrupt or newer-version data even if the caller initialized an empty state.
        _ = try readLocked(from: url)
        var folder = url.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        #if os(iOS)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
        let options: Data.WritingOptions = [.atomic, .completeFileProtectionUntilFirstUserAuthentication]
        #else
        let options: Data.WritingOptions = [.atomic]
        #endif
        try JSONEncoder().encode(value).write(to: url, options: options)
    }

    private static func readLocked(from url: URL) throws -> LocalState? {
        let data: Data
        do {
            data = try Data(contentsOf: url)
        } catch let error as NSError where error.domain == NSCocoaErrorDomain
            && error.code == NSFileReadNoSuchFileError {
            return nil
        } catch {
            throw ReplayDataError.damagedStorage
        }
        do {
            return try JSONDecoder().decode(LocalState.self, from: data)
        } catch ReplayDataError.incompatibleStorage {
            throw ReplayDataError.incompatibleStorage
        } catch {
            throw ReplayDataError.damagedStorage
        }
    }
}

/// Non-secret projection for the settings screen. IDs identify entries, not
/// credentials, and the optional suffix never includes a short key in full.
struct SavedProviderKey: Identifiable,Equatable {
    let id:String
    let mask:String
}
struct SavedProviderKeys: Equatable {
    let entries:[SavedProviderKey]
    let selectedID:String?
    static let empty=Self(entries:[],selectedID:nil)
}

/// Versioned data written only into the existing provider's Keychain item.
/// Updating the same item migrates legacy bytes without a second stale copy.
struct ProviderKeyHistory: Codable,Equatable {
    private struct Entry:Codable,Equatable {
        let id:String
        let secret:String
    }
    private var version=1
    private var entries:[Entry]=[]
    private(set) var selectedID:String?
    private static let marker=Data([0])+Data("ReplayProviderKeys:".utf8)

    static func decode(_ bytes:Data?) throws -> Self {
        guard let bytes else {return Self()}
        if bytes.starts(with:marker) {
            do {
                let value=try JSONDecoder().decode(Self.self,from:Data(bytes.dropFirst(marker.count)))
                guard value.version==1,value.valid else {throw ReplayDataError.keychainFailure}
                return value
            } catch {throw ReplayDataError.keychainFailure}
        }
        // The pre-history format was a single UTF-8 key. Its ID is stable
        // before any mutation so merely viewing the list need not write.
        guard let key=String(data:bytes,encoding:.utf8) else {throw ReplayDataError.keychainFailure}
        var legacy=Self()
        if key.nonblank {
            legacy.entries=[Entry(id:"legacy",secret:key)]
            legacy.selectedID="legacy"
        }
        return legacy
    }

    private var valid:Bool {
        entries.allSatisfy{!$0.id.isEmpty && $0.secret.nonblank}
            && Set(entries.map(\.id)).count==entries.count
            && Set(entries.map(\.secret)).count==entries.count
            && (selectedID==nil || entries.contains(where:{$0.id==selectedID}))
    }

    func encoded() throws -> Data {
        guard valid else {throw ReplayDataError.keychainFailure}
        return Self.marker + (try JSONEncoder().encode(self))
    }

    var summary:SavedProviderKeys {
        let rows=entries.map { item -> SavedProviderKey in
            let suffix=String(item.secret.suffix(4))
            let safe=item.secret.count>8 && suffix.utf8.count==4
                && suffix.utf8.allSatisfy { (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) }
            return SavedProviderKey(id:item.id,mask:safe ? "••••"+suffix : "••••")
        }
        return SavedProviderKeys(entries:rows,selectedID:selectedID)
    }

    var activeKey:String { selectedID.flatMap { id in entries.first(where:{$0.id==id})?.secret } ?? "" }
    func key(_ id:String?) throws -> String {
        guard let id else {return ""}
        guard let entry=entries.first(where:{$0.id==id}) else {throw ReplayDataError.keychainFailure}
        return entry.secret
    }

    mutating func addAndSelect(_ raw:String) throws {
        let key=raw.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !key.isEmpty else {return}
        guard key.utf8.count<=8192,key.utf8.allSatisfy({(0x21...0x7e).contains($0)}) else {
            throw ReplayDataError.keychainFailure
        }
        if let existing=entries.first(where:{$0.secret==key}) { selectedID=existing.id;return }
        let entry=Entry(id:UUID().uuidString,secret:key)
        entries.append(entry);selectedID=entry.id
    }

    mutating func select(_ id:String?) throws {
        guard id==nil || entries.contains(where:{$0.id==id}) else {throw ReplayDataError.keychainFailure}
        selectedID=id
    }

    mutating func delete(_ id:String) throws {
        guard entries.contains(where:{$0.id==id}) else {throw ReplayDataError.keychainFailure}
        entries.removeAll(where:{$0.id==id})
        // Don't automatically send a future request on someone else's key.
        if selectedID==id { selectedID=nil }
    }
}

private let replayOAuthKeychainAccount="Replay.ChatGPT.oauth.v1"

/// Injectable synchronous storage enables tests without Keychain or API calls.
/// Production stores the entire history and active pointer in one secure item.
struct ProviderKeyStorage {
    let readBytes:(String)throws->Data?
    let writeBytes:(String,Data?)throws->Void

    private func checked(_ provider:String)throws {
        guard provider.nonblank,provider != "Демо",provider != "ChatGPT",provider != replayOAuthKeychainAccount else {throw ReplayDataError.keychainFailure}
    }
    private func history(_ provider:String)throws->ProviderKeyHistory {
        try checked(provider)
        return try ProviderKeyHistory.decode(readBytes(provider))
    }
    func summary(_ provider:String)throws->SavedProviderKeys {try history(provider).summary}
    func active(_ provider:String)throws->String {try history(provider).activeKey}
    func key(_ provider:String,id:String?)throws->String {try history(provider).key(id)}

    /// If saving the app's provider/model preference fails, roll the vault
    /// item back byte-for-byte, including the legacy format and prior pointer.
    func save<T>(_ provider:String,newKey:String,selectedID:String?,commit:()throws->T)throws->T {
        try update(provider,mutate:{ history in
            if newKey.nonblank {try history.addAndSelect(newKey)}
            else {try history.select(selectedID)}
        },commit:commit)
    }
    func delete(_ provider:String,id:String)throws {
        try update(provider,mutate:{try $0.delete(id)},commit:{})
    }

    private func update<T>(_ provider:String,mutate:(inout ProviderKeyHistory)throws->Void,commit:()throws->T)throws->T {
        try checked(provider)
        let previous=try readBytes(provider)
        let original=try ProviderKeyHistory.decode(previous)
        var updated=original
        try mutate(&updated)
        let changed=updated != original
        if changed {try writeBytes(provider,updated.encoded())}
        do {return try commit()}
        catch {
            if changed {try writeBytes(provider,previous)}
            throw error
        }
    }
}

enum KeyVault {
    private static let storage=ProviderKeyStorage(readBytes:readBytes,writeBytes:writeBytes)
    private static let lock=NSRecursiveLock()
    private static func protected<T>(_ action:()throws->T)rethrows->T {
        lock.lock();defer{lock.unlock()}
        return try action()
    }
    static func read(_ provider:String)throws->String {try protected{try storage.active(provider)}}
    static func summary(_ provider:String)throws->SavedProviderKeys {try protected{try storage.summary(provider)}}
    static func key(_ provider:String,id:String?)throws->String {try protected{try storage.key(provider,id:id)}}
    static func save<T>(_ provider:String,newKey:String,selectedID:String?,commit:()throws->T)throws->T {
        try protected{try storage.save(provider,newKey:newKey,selectedID:selectedID,commit:commit)}
    }
    static func delete(_ provider:String,id:String)throws {try protected{try storage.delete(provider,id:id)}}
    // Preserve the existing OAuth account bytes separately. No provider
    // history operation can list, replace or delete this item.
    static func readOAuth()throws->Data? {try protected{try readBytes(replayOAuthKeychainAccount)}}
    static func writeOAuth(_ bytes:Data)throws {try protected{try writeBytes(replayOAuthKeychainAccount,bytes)}}

    private static func readBytes(_ provider:String)throws->Data? {
        #if canImport(Security)
        var copy=query(provider)
        copy[kSecReturnData as String]=true
        copy[kSecMatchLimit as String]=kSecMatchLimitOne
        var item:CFTypeRef?
        let status=SecItemCopyMatching(copy as CFDictionary,&item)
        if status==errSecItemNotFound {return nil}
        guard status==errSecSuccess,let bytes=item as? Data else {throw ReplayDataError.keychainFailure}
        return bytes
        #else
        throw ReplayDataError.keychainFailure
        #endif
    }

    private static func writeBytes(_ provider:String,_ bytes:Data?)throws {
        #if canImport(Security)
        let base=query(provider)
        guard let bytes else {
            let status=SecItemDelete(base as CFDictionary)
            guard status==errSecSuccess || status==errSecItemNotFound else {throw ReplayDataError.keychainFailure}
            return
        }
        let changed=SecItemUpdate(base as CFDictionary,[kSecValueData as String:bytes] as CFDictionary)
        if changed==errSecSuccess {return}
        guard changed==errSecItemNotFound else {throw ReplayDataError.keychainFailure}
        var entry=base
        entry[kSecValueData as String]=bytes
        entry[kSecAttrAccessible as String]=kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let status=SecItemAdd(entry as CFDictionary,nil)
        if status==errSecSuccess {return}
        // Never overwrite an unexpected concurrent creation with an outdated
        // vault snapshot. Fail closed; the next explicit save reads it again.
        throw ReplayDataError.keychainFailure
        #else
        throw ReplayDataError.keychainFailure
        #endif
    }
    #if canImport(Security)
    private static func query(_ provider:String)->[String:Any] {
        [kSecClass as String:kSecClassGenericPassword,
         kSecAttrService as String:"io.github.kiwedmix.replay.provider.keys",
         kSecAttrAccount as String:provider,
         // Apple TN3137: iOS and Mac Catalyst already target the data-protection
         // Keychain exclusively; this flag is ignored there and preserves lookup.
         kSecUseDataProtectionKeychain as String:true,
         kSecAttrSynchronizable as String:false]
    }
    #endif
}
