import SwiftUI
import PhotosUI
import CoreTransferable
import UniformTypeIdentifiers
import ImageIO
import UIKit

private struct ReplayPhotoFile: Transferable {
    let bytes: Data

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType:.image,shouldAttemptToOpenInPlace:false) { received in
            let limit=50_000_000
            let file=received.file
            if let size=try file.resourceValues(forKeys:[.fileSizeKey]).fileSize,size>limit {
                throw CocoaError(.fileReadTooLarge)
            }
            let handle=try FileHandle(forReadingFrom:file)
            defer { try? handle.close() }
            var bytes=Data()
            while bytes.count<=limit {
                guard let chunk=try handle.read(upToCount:min(256*1024,limit+1-bytes.count)),!chunk.isEmpty else { break }
                bytes.append(chunk)
            }
            guard bytes.count<=limit else { throw CocoaError(.fileReadTooLarge) }
            return Self(bytes:bytes)
        }
    }
}

enum ReplayAvatar {
    private static let maximumSide=512
    private static let cache: NSCache<NSString,UIImage> = {
        let cache=NSCache<NSString,UIImage>()
        cache.countLimit=96; cache.totalCostLimit=24*1024*1024
        return cache
    }()

    static func image(_ avatar:String,pixelSize:CGFloat)->UIImage? {
        guard !avatar.isEmpty,avatar.utf8.count<=Person.maxAvatarSize,
              pixelSize.isFinite,pixelSize>0 else { return nil }
        let limit=[64,128,256,384,maximumSide].first { CGFloat($0)>=pixelSize } ?? maximumSide
        let key="\(limit) "+avatar
        if let image=cache.object(forKey:key as NSString) { return image }
        guard let data=Data(base64Encoded:avatar),let source=imageSource(data),
              let size=dimensions(source),size.width==size.height,size.width<=maximumSide,
              let thumbnail=thumbnail(source,limit:min(limit,size.width)) else { return nil }
        let image=UIImage(cgImage:thumbnail)
        cache.setObject(image,forKey:key as NSString,
                        cost:thumbnail.bytesPerRow*thumbnail.height+avatar.utf8.count)
        return image
    }

    static func encode(_ bytes:Data)->String? {
        guard bytes.count<=50_000_000,let source=imageSource(bytes),let size=dimensions(source),
              max(size.width,size.height)<=32_768,
              Int64(size.width)*Int64(size.height)<=120_000_000,
              let normalized=thumbnail(source,limit:2_048) else { return nil }
        let short=min(normalized.width,normalized.height)
        guard short>0,let cropped=normalized.cropping(to:CGRect(
            x:(normalized.width-short)/2,y:(normalized.height-short)/2,width:short,height:short)) else { return nil }
        let colorSpace=CGColorSpace(name:CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let maxSide=min(short,maximumSide)
        var used=Set<Int>()
        for target in [maximumSide,448,384,320,256,192,144,96] {
            guard !Task.isCancelled else { return nil }
            let side=min(maxSide,target)
            guard used.insert(side).inserted,
                  let canvas=CGContext(data:nil,width:side,height:side,bitsPerComponent:8,bytesPerRow:0,
                                      space:colorSpace,bitmapInfo:CGImageAlphaInfo.noneSkipLast.rawValue) else { continue }
            let rect=CGRect(x:0,y:0,width:side,height:side)
            canvas.setFillColor(red:0.16,green:0.16,blue:0.16,alpha:1)
            canvas.fill(rect); canvas.interpolationQuality = .high
            canvas.draw(cropped,in:rect)
            guard let image=canvas.makeImage() else { continue }
            for quality in [0.94,0.89,0.84,0.80] {
                let output=NSMutableData()
                guard let encoding=CGImageDestinationCreateWithData(output as CFMutableData,
                                                                          UTType.jpeg.identifier as CFString,1,nil) else { continue }
                CGImageDestinationAddImage(encoding,image,[kCGImageDestinationLossyCompressionQuality:quality] as CFDictionary)
                guard CGImageDestinationFinalize(encoding),output.length<=(Person.maxAvatarSize/4)*3 else { continue }
                let encoded=output.base64EncodedString()
                if encoded.utf8.count<=Person.maxAvatarSize { return encoded }
            }
        }
        return nil
    }

    private static func imageSource(_ bytes:Data)->CGImageSource? {
        CGImageSourceCreateWithData(bytes as CFData,[kCGImageSourceShouldCache:false] as CFDictionary)
    }

    private static func dimensions(_ source:CGImageSource)->(width:Int,height:Int)? {
        guard let properties=CGImageSourceCopyPropertiesAtIndex(source,0,nil) as? [String:Any],
              let width=(properties[kCGImagePropertyPixelWidth as String] as? NSNumber)?.intValue,
              let height=(properties[kCGImagePropertyPixelHeight as String] as? NSNumber)?.intValue,
              width>0,height>0 else { return nil }
        return (width,height)
    }

    private static func thumbnail(_ source:CGImageSource,limit:Int)->CGImage? {
        CGImageSourceCreateThumbnailAtIndex(source,0,[
            kCGImageSourceCreateThumbnailFromImageAlways:true,
            kCGImageSourceCreateThumbnailWithTransform:true,
            kCGImageSourceThumbnailMaxPixelSize:limit,
            kCGImageSourceShouldCacheImmediately:true
        ] as CFDictionary)
    }
}

struct Portrait: View {
    var person:Person
    var accent:Color
    @Environment(\.displayScale) private var displayScale
    var body: some View {
        GeometryReader { proxy in
            ZStack {
                ReplayTheme.line
                if let image=ReplayAvatar.image(person.avatar,pixelSize:max(proxy.size.width,proxy.size.height)*displayScale) {
                    Image(uiImage:image).resizable().interpolation(.high).scaledToFill()
                        .frame(width:proxy.size.width,height:proxy.size.height).clipped()
                } else {
                    Text(person.name.first.map(String.init) ?? "?")
                        .font(.system(size:max(17,min(44,proxy.size.width/3)),design:.monospaced))
                        .foregroundStyle(accent)
                }
            }
        }.clipShape(RoundedRectangle(cornerRadius:ReplayRadius.portrait)).accessibilityHidden(true)
    }
}

struct PersonTile: View {
    let person:Person
    let accent:Color
    var active=false
    var body: some View {
        VStack(alignment:.leading,spacing:4) {
            Portrait(person:person,accent:accent).frame(maxHeight:.infinity)
            Text(person.name).font(.subheadline.bold()).lineLimit(1)
                .foregroundStyle(active ? accent : .white)
            if !person.job.isEmpty { Text(person.job).font(.caption).foregroundStyle(ReplayTheme.muted).lineLimit(1) }
            if !person.age.isEmpty { Text("Возраст: \(person.age)").font(.caption2).foregroundStyle(ReplayTheme.muted).lineLimit(1) }
        }.padding(7).frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
            .replayGlassSurface(radius:ReplayRadius.card)
            .overlay { RoundedRectangle(cornerRadius:ReplayRadius.card).strokeBorder(active ? accent : ReplayTheme.line) }
            .aspectRatio(3.0/4.0,contentMode:.fit)
            .accessibilityElement(children:.combine)
            .accessibilityAddTraits(active ? .isSelected : [])
    }
}

struct CharacterEditor: View {
    let initial:Person
    let onSave:(Person)->Void
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @Environment(\.dismiss) private var dismiss
    @State private var draft:Person
    @State private var rawText:String
    @State private var languagesText:String
    @State private var picture:PhotosPickerItem?
    @State private var problem:String?
    @State private var analyzing=false
    init(initial:Person,onSave:@escaping(Person)->Void) {
        self.initial=initial; self.onSave=onSave
        _draft=State(initialValue:initial)
        _rawText=State(initialValue:initial.description)
        _languagesText=State(initialValue:initial.languages.joined(separator:", "))
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:13) {
                    ReplayScreenStyle.navigationHeading("Карточка персонажа",font:store.pixel(.navigation))
                    HStack(alignment:.center,spacing:12) {
                        VStack(spacing:4) {
                            PhotosPicker(selection:$picture, matching:.images,preferredItemEncoding:.current) {
                                Portrait(person:draft,accent:palette.accent).aspectRatio(1,contentMode:.fit)
                                    .overlay(alignment:.bottomTrailing) { Image(systemName:draft.avatar.isEmpty ? "plus":"pencil")
                                        .padding(8).replayGlassSurface(radius:ReplayRadius.control,field:true) }
                            }.accessibilityLabel(Text(LocalizedStringKey(draft.avatar.isEmpty ? "Добавить фото персонажа":"Заменить фото персонажа")))
                            if !draft.avatar.isEmpty {
                                Button("Убрать фото",role:.destructive) { draft.avatar="" }.font(.caption)
                            }
                        }.frame(maxWidth:.infinity)
                        VStack(spacing:9) {
                            entry("Имя","Например, Мира Вейл",text:$draft.name)
                            entry("Возраст","Например, 29",text:$draft.age,numeric:true)
                        }.frame(maxWidth:.infinity)
                    }
                    entry("Профессия","Например, архивист",text:$draft.job)
                    entry("Языки персонажа","Например, русский, английский",text:$languagesText)
                    Text("Укажи языки через запятую.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    VStack(alignment:.leading,spacing:6) {
                        Text("Описание").font(.caption).foregroundStyle(ReplayTheme.muted)
                        TextEditor(text:$rawText).scrollContentBackground(.hidden).frame(minHeight:110)
                            .padding(5).replayGlassSurface(radius:ReplayRadius.field,field:true)
                            .accessibilityLabel("Описание")
                    }
                    Button {
                        guard !rawText.replayTrim.isEmpty else { problem="Вставь описание персонажа."; return }
                        let original=snapshot(); analyzing=true
                        Task {
                            defer { analyzing=false }
                            do {
                                let result=try await store.analyze(original)
                                if draft.name.replayTrim.isEmpty { draft.name=result.name }
                                if draft.age.replayTrim.isEmpty, Person.isAdultAge(result.age) { draft.age=result.age }
                                if draft.job.replayTrim.isEmpty { draft.job=result.job }
                                if rawText==original.description || rawText==original.notes {
                                    draft.traits=result.traits; rawText=result.description
                                    if languagesText.replayTrim.isEmpty { languagesText=result.languages.joined(separator:", ") }
                                }
                            } catch { problem=error.localizedDescription }
                        }
                    } label:{
                        HStack { if analyzing { ProgressView() }; Text("Проанализировать текст") }.frame(maxWidth:.infinity)
                    }.buttonStyle(ReplayButtonStyle()).disabled(analyzing)
                    HStack(spacing:8) {
                        Button { dismiss() } label:{ Text("Отмена").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle())
                        Button {
                            let card=snapshot()
                            guard !card.name.isEmpty else { problem="Укажи имя."; return }
                            guard Person.canSaveAge(card.age,initial:initial.age) else {
                                problem="Укажи целое число от 18 или оставь возраст пустым."; return
                            }
                            onSave(card); dismiss()
                        } label:{ Text(LocalizedStringKey(initial.name.isEmpty ? "Добавить":"Сохранить")).frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle(accent:palette.accent)).disabled(analyzing || picture != nil)
                    }
                }.padding(ReplaySpacing.screen)
            }.background(ReplayGlassBackground())
                .navigationBarTitleDisplayMode(.inline)
        }
        .task(id:picture) {
            guard let selected=picture else { return }
            defer { if picture==selected { picture=nil } }
            do {
                guard let photo=try await selected.loadTransferable(type:ReplayPhotoFile.self) else {
                    throw CocoaError(.fileReadCorruptFile)
                }
                try Task.checkCancellation()
                let worker=Task.detached(priority:.userInitiated) { ReplayAvatar.encode(photo.bytes) }
                let encoded=await withTaskCancellationHandler { await worker.value } onCancel: { worker.cancel() }
                try Task.checkCancellation()
                guard picture==selected else { return }
                guard let avatar=encoded else { throw CocoaError(.fileReadCorruptFile) }
                draft.avatar=avatar
            } catch is CancellationError {
                return
            } catch {
                if !Task.isCancelled,picture==selected {
                    problem="Не удалось открыть фото. Попробуй другое изображение."
                }
            }
        }
        .alert("Карточка персонажа",isPresented:Binding(get:{problem != nil},set:{if !$0 { problem=nil }})) {
            if store.data.provider=="ChatGPT" { Button("Управление использованием") { UIApplication.shared.open(URL(string:"https://chatgpt.com/settings/usage")!);problem=nil } }
            Button("Понятно",role:.cancel){ problem=nil }
        } message:{Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage))}
    }
    private func snapshot()->Person {
        let marker="\n\n"+draft.traits.replayTrim
        let retain = !draft.traits.replayTrim.isEmpty && rawText.hasSuffix(marker)
        var person=Person(name:draft.name.replayTrim,age:draft.age,job:draft.job.replayTrim,
                      notes:retain ? String(rawText.dropLast(marker.count)):rawText,traits:retain ? draft.traits:"",avatar:draft.avatar,id:draft.id)
        person.languages=ReplayLanguage.spoken(languagesText.components(separatedBy:","))
        return person
    }
    private func entry(_ title:String,_ hint:String,text:Binding<String>,numeric:Bool=false)->some View {
        VStack(alignment:.leading,spacing:6) {
            Text(LocalizedStringKey(title)).font(.caption).foregroundStyle(ReplayTheme.muted)
            TextField(LocalizedStringKey(hint),text:text).keyboardType(numeric ? .numberPad:.default)
                .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                .accessibilityLabel(Text(LocalizedStringKey(title)))
                .onChange(of:text.wrappedValue) { _, value in
                    if numeric && value != initial.age {
                        let clean=value.unicodeScalars.filter{(48...57).contains($0.value)}
                        let digits=String(String.UnicodeScalarView(clean))
                        if digits != value { text.wrappedValue=digits }
                    }
                }
        }
    }
}

struct NovelSetupView: View {
    let onCreate:(String)->Void
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @Environment(\.dismiss) private var dismiss
    @State private var title=""
    @State private var storyLanguage="ru"
    @State private var memoryWindow="8192"
    @State private var contextBudgetEnabled=true
    @State private var memoryReserve="1024"
    @State private var minResponseWords=""
    @State private var maxResponseWords=""
    @State private var era=""
    @State private var settingId:String?
    @State private var world=""
    @State private var opening=""
    @State private var tones:[String]=[]
    @State private var toneDraft=""
    @State private var inheritsAccent=true
    @State private var accentHue=189.0
    @State private var accentBrightness=91.0
    @State private var accentInitialized=false
    private var draftPalette:ReplayGlassPalette {
        inheritsAccent ? store.glassPalette : ReplayGlassPalette(hue:accentHue,brightness:accentBrightness,monochrome:store.data.monochrome)
    }
    @State private var retryNotice:String?
    @State private var settingsPicker=false
    @State private var cast:[Person]=[]
    @State private var player=0
    @State private var openLibrary=false
    @State private var editIndex:Int?
    @State private var newCharacter=false
    @State private var saveCard:Person?
    @State private var showSaveCard=false
    @State private var problem:String?
    @State private var busy=false
    @State private var confirm: String?
    @State private var nextAction:(()->Void)?
    var body: some View {
        ScrollView {
            VStack(alignment:.leading,spacing:12) {
                ReplayScreenStyle.navigationHeading("Новая новелла",font:store.pixel(.navigation))
                section("01 / НАЗВАНИЕ") {
                    field("Название новеллы","Например, Чужие письма",value:$title)
                    Text("Язык новеллы").font(.caption).foregroundStyle(ReplayTheme.muted)
                    ReplayLanguagePicker(title:"Язык новеллы",language:$storyLanguage)
                }
                section("02 / ПЕРСОНАЖИ") {
                    Picker("Активный персонаж",selection:$player) {
                        if cast.isEmpty { Text("Не выбран").tag(0) }
                        ForEach(cast.indices,id:\.self) { i in Text(cast[i].name).tag(i) }
                    }.frame(maxWidth:.infinity,alignment:.leading)
                    if !cast.isEmpty {
                        ScrollView(.horizontal) {
                            HStack {
                                ForEach(cast.indices,id:\.self) { i in
                                    Button { editIndex=i } label:{
                                        PersonTile(person:cast[i],accent:palette.accent,active:i==player).frame(width:116)
                                    }.buttonStyle(.plain)
                                        .contextMenu { Button("Убрать",role:.destructive){ remove(i) } }
                                }
                            }
                        }.scrollIndicators(.hidden)
                    }
                    HStack(spacing:8) {
                        Button { newCharacter=true } label:{ Text("Создать нового персонажа").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle())
                        Button { openLibrary=true } label:{ Text("Выбрать из библиотеки").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle(accent:palette.accent))
                    }
                }
                section("03 / СЕТТИНГ") {
                    field("Эпоха","Например, 20-й век",value:$era)
                    Text("Описание мира").font(.caption).foregroundStyle(ReplayTheme.muted)
                    HStack(alignment:.bottom,spacing:2) {
                        TextField("Например, северный порт и закрытая гавань",text:$world,axis:.vertical)
                            .lineLimit(2...6).padding(.leading,10).padding(.vertical,10).accessibilityLabel("Описание мира")
                        Menu {
                            Button("Полный рандом") { run { let result=try await store.randomWorld(language:storyLanguage);era=result.era;world=result.notes;settingId=nil } }
                            Button("Улучшить написанное") { run { let result=try await store.expandWorld(era:era,notes:world,language:storyLanguage);era=result.era;world=result.notes } }
                        } label:{ ReplayReaderIcon(glyph:.wand,tint:palette.readable) }.buttonStyle(.plain).accessibilityLabel("ИИ сеттинг")
                    }.replayGlassSurface(radius:ReplayRadius.field,field:true)
                    HStack(spacing:8) {
                        Button { settingsPicker=true } label:{Text("Из библиотеки").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                        Button { let card=SettingCard(title:title.replayTrim.isEmpty ? (era.replayTrim.isEmpty ? "Сеттинг" : era) : title,era:era,world:world);store.saveSetting(card);if store.data.settingsLibrary.contains(where:{$0.id==card.id}) {settingId=card.id} } label:{Text("В библиотеку").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle()).disabled(world.replayTrim.isEmpty)
                    }
                    if let id=settingId {
                        HStack {
                            Text(store.data.settingsLibrary.first{$0.id==id}?.title ?? id).font(.caption).foregroundStyle(palette.readable).lineLimit(1)
                            Spacer()
                            Button("Отвязать сеттинг"){settingId=nil}.font(.caption)
                        }
                    }
                }
                ReplayScreenCard { ReplayToneTags(tags:$tones,draft:$toneDraft) }
                ReplayScreenCard {
                    DisclosureGroup("Бюджет контекста") {
                        Text("Все связанные заметки добавляются в новеллу автоматически. Размер окна можно изменить позже.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        Toggle("Ограничивать контекст Replay",isOn:$contextBudgetEnabled)
                        Text("Если отключено, отправляется вся история, включая старые посты. Лимиты модели и расход токенов провайдера сохраняются.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        field("Размер окна контекста","8192",value:$memoryWindow)
                        field("Резерв токенов ответа","1024",value:$memoryReserve)
                    }
                }
                ReplayScreenCard {
                    ReplayScreenStyle.heading("Длина ответа",accent:palette.readable,font:store.pixel(.section))
                    ReplayResponseWordFields(minimum:$minResponseWords,maximum:$maxResponseWords)
                }
                section("04 / ОТПРАВНАЯ ТОЧКА") {
                    VStack(alignment:.leading,spacing:4) {
                        Text("Первый абзац или сцена").font(.caption).foregroundStyle(ReplayTheme.muted)
                        HStack(alignment:.bottom,spacing:2) {
                            TextField("Например, фонарь у причала погас",text:$opening,axis:.vertical)
                                .lineLimit(3...9)
                                .accessibilityLabel("Первый абзац или сцена")
                                .padding(.leading,10).padding(.vertical,10)
                            Menu {
                                Button("Полный рандом") { generateOpening(source:"") }
                                Button("Улучшить написанное") { generateOpening(source:opening) }.disabled(opening.replayTrim.isEmpty)
                            } label:{ ReplayReaderIcon(glyph:.wand,tint:ReplayScreenStyle.readableAccent(palette.accent)) }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Сгенерировать отправную точку")
                        }
                        .replayGlassSurface(radius:ReplayRadius.field,field:true)
                    }
                    if let retryNotice { Text(retryNotice).font(.footnote).foregroundStyle(.orange) }
                }
                section("05 / АКЦЕНТ НОВЕЛЛЫ") {
                    Toggle("Использовать общий акцент",isOn:$inheritsAccent).tint(draftPalette.accent)
                    if !inheritsAccent {
                        if !store.data.monochrome {
                            Text("Оттенок: \(Int(accentHue))°")
                            ReplayHuePalette(hue:$accentHue)
                        }
                        Text("Яркость: \(Int(accentBrightness))%")
                        Slider(value:$accentBrightness,in:10...100,step:1).accessibilityLabel("Яркость новеллы")
                    }
                    ReplayRelatedPalette(palette:draftPalette)
                    Text("Цвет можно изменить позже в настройках новеллы.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                }.environment(\.replayGlass,draftPalette)
                Button {
                        run {
                            var story=Story(title:title.replayTrim,era:era.replayTrim,world:world.replayTrim,people:cast,player:player,tones:ReplayToneTags.merged(tones,toneDraft),accentHue:inheritsAccent ? nil : accentHue,accentBrightness:inheritsAccent ? nil : accentBrightness,language:storyLanguage)
                            story.settingId=settingId
                            let budget=try contextBudget()
                            story.contextWindow=budget.window;story.outputReserve=budget.reserve;story.contextBudgetEnabled=contextBudgetEnabled
                            let words=try responseWords()
                            story.minResponseWords=words.minimum;story.maxResponseWords=words.maximum
                            let id=try await store.create(story,first:opening)
                            onCreate(id)
                        }
                    } label:{
                        HStack{ if busy { ProgressView() }; Text("Создать историю") }.frame(maxWidth:.infinity)
                    }.buttonStyle(ReplayButtonStyle(accent:draftPalette.accent))
            }.padding(ReplaySpacing.screen).disabled(busy)
        }.background(ReplayGlassBackground())
            .onAppear {
                if !accentInitialized {
                    accentHue=store.data.hue;accentBrightness=store.data.brightness;accentInitialized=true
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar(.visible,for:.navigationBar)
            .sheet(isPresented:$settingsPicker) { ReplaySettingLibrary(onPick:{ card in era=card.era;world=card.world;settingId=card.id;settingsPicker=false }).environmentObject(store) }
            .sheet(isPresented:$openLibrary) {
                NavigationStack {
                    ScrollView {
                        ReplayScreenStyle.navigationHeading("Выбрать из библиотеки",font:store.pixel(.navigation))
                            .padding(.horizontal,ReplaySpacing.screen).padding(.top,12)
                        if store.data.library.isEmpty { Text("В библиотеке ещё нет персонажей.").foregroundStyle(ReplayTheme.muted).padding() }
                        LazyVGrid(columns:[GridItem(.flexible()),GridItem(.flexible())],spacing:ReplaySpacing.grid) {
                            ForEach(store.data.library,id:\.self) { card in
                                Button { add(card); openLibrary=false } label:{ PersonTile(person:card,accent:palette.accent) }
                                    .buttonStyle(.plain)
                            }
                        }.padding(ReplaySpacing.screen)
                    }.background(ReplayGlassBackground()).navigationBarTitleDisplayMode(.inline)
                        .toolbar{ ToolbarItem(placement:.cancellationAction){ Button("Закрыть"){ openLibrary=false } } }
                }.presentationBackground { ReplayGlassBackground() }.environment(\.replayGlass,palette)
            }
            .sheet(isPresented:$newCharacter,onDismiss:{
                if let card=saveCard { add(card); showSaveCard=true }
            }) {
                CharacterEditor(initial:Person(id:UUID().uuidString)) { saveCard=$0 }
            }
            .sheet(isPresented:Binding(get:{editIndex != nil},set:{if !$0 { editIndex=nil }})) {
                if let index=editIndex,cast.indices.contains(index) {
                    CharacterEditor(initial:cast[index]) { cast[index]=$0 }
                }
            }
            .sheet(isPresented:$showSaveCard) {
                ScrollView {
                    ReplayScreenCard {
                        Text("Сохранить и в библиотеке?").font(store.pixel(.card)).accessibilityAddTraits(.isHeader)
                        Text("Персонаж уже добавлен в новеллу. Сохрани карточку, чтобы использовать её снова.")
                            .font(.subheadline).foregroundStyle(ReplayTheme.muted)
                        HStack(spacing:8) {
                            Button { saveCard=nil; showSaveCard=false } label:{
                                Text("Отменить").frame(maxWidth:.infinity)
                            }
                            .buttonStyle(ReplayButtonStyle())
                            .keyboardShortcut(.cancelAction)
                            Button {
                                if let card=saveCard,!store.data.library.contains(where:{$0.id==card.id}) { store.setLibrary(card,index:nil) }
                                saveCard=nil; showSaveCard=false
                            } label:{ Text("Сохранить").frame(maxWidth:.infinity) }
                                .buttonStyle(ReplayButtonStyle(accent:palette.accent))
                                .keyboardShortcut(.defaultAction)
                        }
                    }
                    .padding(ReplaySpacing.screen).frame(maxWidth:440).frame(maxWidth:.infinity)
                }
                .presentationDetents([.medium,.large])
                .presentationBackground { ReplayGlassBackground() }
                .interactiveDismissDisabled()
            }
            .confirmationDialog(confirm ?? "",isPresented:Binding(get:{confirm != nil},set:{if !$0 { confirm=nil }}),titleVisibility:.visible) {
                Button("Сгенерировать"){ let action=nextAction; confirm=nil; nextAction=nil; action?() }
                Button("Отмена",role:.cancel){ confirm=nil;nextAction=nil }
            }
            .alert("Новая новелла",isPresented:Binding(get:{problem != nil},set:{if !$0 { problem=nil }})) {
                if store.data.provider=="ChatGPT" { Button("Управление использованием") { UIApplication.shared.open(URL(string:"https://chatgpt.com/settings/usage")!);problem=nil } }
            Button("Понятно",role:.cancel){ problem=nil }
            } message: { Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage)) }
    }
    private func contextBudget() throws -> (window:Int,reserve:Int) {
        guard let requestedWindow=Int(memoryWindow),let requestedReserve=Int(memoryReserve) else {
            throw ReplayError("Введи целые числа.")
        }
        let window=min(131072,max(2048,requestedWindow))
        let reserve=min(min(8192,window/2),max(256,requestedReserve))
        return (window,reserve)
    }
    private func responseWords() throws -> (minimum:Int,maximum:Int) {
        guard let words=Story.parseResponseWords(minimum:minResponseWords,maximum:maxResponseWords) else { throw ReplayError(Story.responseWordsError) }
        return words
    }
    private func generateOpening(source:String) {
        run {
            let active=cast.indices.contains(player) ? cast[player]:nil
            let budget=try contextBudget()
            let words=try responseWords()
            opening=try await store.generateOpening(title:title,era:era,world:world,people:cast,player:active,source:source,tones:ReplayToneTags.merged(tones,toneDraft),language:storyLanguage,settingId:settingId,contextWindow:budget.window,outputReserve:budget.reserve,contextBudgetEnabled:contextBudgetEnabled,minResponseWords:words.minimum,maxResponseWords:words.maximum)
        }
    }
    private func field(_ label:String,_ hint:String,value:Binding<String>,multi:Bool=false)->some View {
        VStack(alignment:.leading,spacing:5) {
            Text(LocalizedStringKey(label)).font(.caption).foregroundStyle(ReplayTheme.muted)
            TextField(LocalizedStringKey(hint),text:value,axis:multi ? .vertical:.horizontal).lineLimit(multi ? 2...6 : 1...1)
                .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                .accessibilityLabel(Text(LocalizedStringKey(label)))
        }
    }
    private func section<Content:View>(_ title:String,@ViewBuilder content:()->Content)->some View {
        VStack(alignment:.leading,spacing:9) {
            Text(LocalizedStringKey(title)).font(store.pixel(.section)).foregroundStyle(ReplayScreenStyle.readableAccent(palette.accent)).accessibilityAddTraits(.isHeader)
            content()
        }.frame(maxWidth:.infinity,alignment:.leading)
            .padding(ReplaySpacing.card).replayGlassSurface(radius:ReplayRadius.card)
    }
    private func add(_ card:Person) { if !cast.contains(where:{$0.id==card.id}) { cast.append(card) } }
    private func remove(_ index:Int) {
        guard cast.indices.contains(index) else { return }
        cast.remove(at:index); if player>=index { player=max(0,player-1) }
    }
    private func confirmIfNeeded(_ flag:Bool,_ message:String,_ action:@escaping()->Void) {
        if flag { nextAction=action;confirm=message } else { action() }
    }
    private func run(_ action:@escaping () async throws->Void) {
        guard !busy else { return }
        let original=store.generationSelection
        busy=true;retryNotice=nil
        Task {
            defer { busy=false }
            do {
                guard original==store.generationSelection else { throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.") }
                try await action()
            }
            catch {
                if Task.isCancelled {return}
                if original.provider=="ChatGPT" || original != store.generationSelection {problem=error.localizedDescription;return}
                guard ModelClient.canRetryGeneration(error) else {problem=error.localizedDescription;return}
                retryNotice=ReplayL10n.message(error.localizedDescription,language:store.data.interfaceLanguage)+ReplayL10n.text(" · Повторяю запрос…",language:store.data.interfaceLanguage)
                do {
                    try await Task.sleep(nanoseconds:500_000_000)
                    guard original==store.generationSelection else { throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.") }
                    try await action();retryNotice=nil
                }
                catch { retryNotice=ReplayL10n.message(error.localizedDescription,language:store.data.interfaceLanguage);problem=error.localizedDescription }
            }
        }
    }
}

struct ReplaySettingLibrary: View {
    @EnvironmentObject var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @Environment(\.dismiss) var dismiss
    var onPick:((SettingCard)->Void)? = nil
    @State private var editing:SettingCard?
    @State private var deleting:SettingCard?
    var body: some View {
        Group {
            if onPick != nil {
                NavigationStack {
                    content.toolbar { ToolbarItem(placement:.cancellationAction) { Button("Закрыть") { dismiss() } } }
                }
            } else { content }
        }
        .sheet(item:$editing) { card in ReplaySettingEditor(initial:card) { updated,_,_ in store.saveSetting(updated) }.environmentObject(store) }
        .confirmationDialog("Удалить сеттинг из библиотеки?",isPresented:Binding(get:{deleting != nil},set:{if !$0 { deleting=nil }})) {
            Button("Удалить",role:.destructive) { if let deleting { store.deleteSetting(deleting.id) };deleting=nil }
            Button("Отмена",role:.cancel) { deleting=nil }
        }
    }
    private var content:some View {
        ScrollView {
            VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                ReplayScreenStyle.navigationHeading("Библиотека сеттингов",font:store.pixel(.navigation))
                // Match primary actions in the rest of Replay: an opaque, accent-filled pill.
                // The button is its own measured row; cards below are clipped to their bounds.
                Button { editing=SettingCard() } label:{Text("Новый сеттинг").frame(maxWidth:.infinity)}
                    .buttonStyle(ReplayScreenPill(accent:palette.accent,ink:ReplayScreenStyle.onAccent(palette.accent),primary:true))
                    .disabled(store.unreadable)
                    .padding(.bottom,ReplaySpacing.compact)
                if store.data.settingsLibrary.isEmpty { Text("Пока нет сеттингов.").foregroundStyle(ReplayTheme.muted) }
                ForEach(store.data.settingsLibrary) { card in
                    ReplaySettingCardBounds {
                        VStack(alignment:.leading,spacing:8) {
                            Text(card.title).font(store.pixel(.card)).lineLimit(2).truncationMode(.tail).minimumScaleFactor(0.65).layoutPriority(1)
                            Text(card.era).font(.caption.weight(.medium)).foregroundStyle(palette.readable).lineLimit(1).truncationMode(.tail).layoutPriority(1)
                            Text(card.world).font(.subheadline).foregroundStyle(ReplayTheme.muted).lineLimit(5).truncationMode(.tail).layoutPriority(0)
                            HStack(spacing:6) {
                                if let onPick { Button { onPick(card);dismiss() } label:{Text("Выбрать").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle(accent:palette.accent)) }
                                Button { editing=card } label:{Text("Редактировать").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                                Button(role:.destructive) { deleting=card } label:{ Image(systemName:"trash").frame(width:28,height:28) }.buttonStyle(ReplayButtonStyle()).accessibilityLabel("Удалить сеттинг")
                            }.layoutPriority(2)
                        }.padding(ReplaySpacing.card).frame(maxWidth:.infinity,alignment:.topLeading)
                    }.replayGlassSurface(radius:ReplayRadius.card).clipShape(RoundedRectangle(cornerRadius:ReplayRadius.card))
                }
            }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
        }.background(ReplayGlassBackground())
    }

}
private struct ReplaySettingCardBounds:Layout {
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize {
        guard let content=subviews.first else {return .zero}
        let width=proposal.width ?? content.sizeThatFits(.unspecified).width
        let idealHeight=content.sizeThatFits(ProposedViewSize(width:width,height:nil)).height
        return CGSize(width:width,height:CGFloat(ReplayLayoutSizing.settingCardHeight(width:Double(width),idealHeight:Double(idealHeight))))
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        subviews.first?.place(at:bounds.origin,anchor:.topLeading,proposal:ProposedViewSize(bounds.size))
    }
}
struct ReplaySettingEditor: View {
    @EnvironmentObject var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @Environment(\.dismiss) var dismiss
    @State private var card:SettingCard
    @State private var sourceSettingId:String?
    @State private var toneTags:[String]
    @State private var toneDraft=""
    @State private var retryNotice:String?
    @State private var busy=false
    @State private var problem:String?
    @State private var library=false
    let storyMode:Bool
    let storyLanguage:String?
    let onSave:(SettingCard,[String],String?)->Void
    init(initial:SettingCard,tones:[String]=[],storyMode:Bool=false,storyLanguage:String?=nil,sourceSettingId:String?=nil,onSave:@escaping(SettingCard,[String],String?)->Void) {
        _card=State(initialValue:initial);_sourceSettingId=State(initialValue:sourceSettingId);_toneTags=State(initialValue:tones);self.storyMode=storyMode;self.storyLanguage=storyLanguage;self.onSave=onSave
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                ReplayScreenCard {
                    if !storyMode { TextField("Название",text:$card.title).padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true) }
                    TextField("Эпоха",text:$card.era).padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                    HStack(alignment:.bottom,spacing:2) {
                        TextEditor(text:$card.world).frame(minHeight:150).scrollContentBackground(.hidden).padding(5)
                        Menu {
                            Button("Полный рандом") { generate(false) }
                            Button("Улучшить написанное") { generate(true) }
                        } label:{ ReplayReaderIcon(glyph:.wand,tint:palette.readable) }.buttonStyle(.plain).accessibilityLabel("ИИ сеттинг")
                    }.replayGlassSurface(radius:ReplayRadius.field,field:true)
                    if storyMode {
                        HStack(spacing:8) {
                            Button { library=true } label:{Text("Из библиотеки").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                            Button { let saved=SettingCard(title:card.title,era:card.era,world:card.world);store.saveSetting(saved);if store.data.settingsLibrary.contains(where:{$0.id==saved.id}) {sourceSettingId=saved.id} } label:{Text("В библиотеку").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle()).disabled(card.world.replayTrim.isEmpty)
                        }
                    }
                    if storyMode, let id=sourceSettingId {
                        HStack {
                            Text(store.data.settingsLibrary.first{$0.id==id}?.title ?? id).font(.caption).foregroundStyle(palette.readable).lineLimit(1)
                            Spacer()
                            Button("Отвязать сеттинг"){sourceSettingId=nil}.font(.caption)
                        }
                    }
                    if storyMode { ReplayToneTags(tags:$toneTags,draft:$toneDraft) }
                    if let retryNotice { Text(retryNotice).font(.footnote).foregroundStyle(.orange) }
                    if busy { ProgressView() }
                    Button("Сохранить") { onSave(card,ReplayToneTags.merged(toneTags,toneDraft),storyMode ? (sourceSettingId ?? "") : nil);dismiss() }.buttonStyle(ReplayButtonStyle(accent:palette.accent)).disabled(card.title.replayTrim.isEmpty)
                    Button("Отмена") { dismiss() }.buttonStyle(ReplayButtonStyle())
                }.padding(ReplaySpacing.screen).disabled(busy)
            }.background(ReplayGlassBackground()).navigationTitle("Сеттинг")
        }.sheet(isPresented:$library) { ReplaySettingLibrary(onPick:{ chosen in card.era=chosen.era;card.world=chosen.world;sourceSettingId=chosen.id;library=false }).environmentObject(store) }
        .alert("Replay",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})) {
            if store.data.provider=="ChatGPT" { Button("Управление использованием") { UIApplication.shared.open(URL(string:"https://chatgpt.com/settings/usage")!);problem=nil } }
            Button("OK"){problem=nil}
        } message:{Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage))}
    }
    private func generate(_ improve:Bool) {
        let original=store.generationSelection
        busy=true;retryNotice=nil
        Task {
            defer {busy=false}
            do {
                guard original==store.generationSelection else { throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.") }
                try await generateOnce(improve)
            }
            catch {
                if Task.isCancelled {return}
                if original.provider=="ChatGPT" || original != store.generationSelection {problem=error.localizedDescription;return}
                guard ModelClient.canRetryGeneration(error) else {problem=error.localizedDescription;return}
                retryNotice=ReplayL10n.message(error.localizedDescription,language:store.data.interfaceLanguage)+ReplayL10n.text(" · Повторяю запрос…",language:store.data.interfaceLanguage)
                do {
                    try await Task.sleep(nanoseconds:500_000_000)
                    guard original==store.generationSelection else { throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.") }
                    try await generateOnce(improve);retryNotice=nil
                }
                catch {retryNotice=ReplayL10n.message(error.localizedDescription,language:store.data.interfaceLanguage);problem=error.localizedDescription}
            }
        }
    }
    private func generateOnce(_ improve:Bool) async throws {
        let result:World
        if improve { result=try await store.expandWorld(era:card.era,notes:card.world,language:storyLanguage) } else { result=try await store.randomWorld(language:storyLanguage) }
        card.era=result.era;card.world=result.notes;if !improve {sourceSettingId=nil}
    }
}

private struct ReplayToneTags: View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @Binding var tags:[String]
    @Binding var draft:String
    var body: some View {
        VStack(alignment:.leading,spacing:8) {
            Text("Тон истории").font(store.pixel(.section)).foregroundStyle(palette.readable).accessibilityAddTraits(.isHeader)
            if !tags.isEmpty {
                ReplayTagWrap {
                    ForEach(Array(tags.enumerated()),id:\.offset) { index,tag in
                        HStack(alignment:.center,spacing:4) {
                            Text(tag).font(.footnote).fixedSize(horizontal:false,vertical:true).layoutPriority(1)
                            Button {
                                guard tags.indices.contains(index) else {return}
                                tags.remove(at:index)
                            } label:{ ReplayReaderIcon(glyph:.close,tint:palette.readable,glyphSize:11,tapSize:30).fixedSize() }
                            .buttonStyle(.plain).accessibilityLabel(Text("Удалить метку \(tag)"))
                        }.padding(.leading,10).padding(.trailing,2)
                            .foregroundStyle(ReplayScreenStyle.readableAccent(palette.accent))
                            .replayGlassSurface(radius:ReplayRadius.control,field:true)
                    }
                }.padding(.bottom,5)
            }
            HStack(spacing:8) {
                TextField("Например, флафф, медленный роман",text:$draft)
                    .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                    .accessibilityLabel("Новая метка тона")
                    .onSubmit { add() }
                    .onChange(of:draft) { _, value in
                        guard value.contains(",") else {return}
                        var entries=value.components(separatedBy:",")
                        let pending=entries.removeLast()
                        for entry in entries { tags=Self.merged(tags,entry) }
                        draft=pending
                    }
                Button { add() } label:{ ReplayReaderIcon(glyph:.plus,tint:ReplayScreenStyle.onAccent(palette.accent),glyphSize:15,tapSize:32)
                        .background(ReplayScreenStyle.accentGradient(palette.accent),in:RoundedRectangle(cornerRadius:ReplayRadius.control))
                        .frame(width:44,height:44).contentShape(Rectangle()) }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Добавить метку тона")
                    .disabled(draft.replayTrim.isEmpty)
            }
            Text("Добавь любую метку; Enter или запятая завершает её. Тон влияет на развитие сюжета.").font(.footnote).foregroundStyle(ReplayTheme.muted)
        }
    }
    private func add() { tags=Self.merged(tags,draft);draft="" }
    static func merged(_ existing:[String],_ pending:String)->[String] {
        var result=existing
        for label in pending.components(separatedBy:",").map(\.replayTrim) where !label.isEmpty {
            if !result.contains(where:{$0.caseInsensitiveCompare(label) == .orderedSame}) {result.append(label)}
        }
        return result
    }
}
private struct ReplayTagWrap: Layout {
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize {
        let width=proposal.width ?? max(1,subviews.reduce(CGFloat.zero){$0+$1.sizeThatFits(.unspecified).width+8})
        return arrange(width,subviews:subviews).size
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        let result=arrange(bounds.width,subviews:subviews)
        for (index,frame) in result.frames.enumerated() {
            subviews[index].place(at:CGPoint(x:bounds.minX+frame.minX,y:bounds.minY+frame.minY),anchor:.topLeading,proposal:ProposedViewSize(frame.size))
        }
    }
    private func arrange(_ width:CGFloat,subviews:Subviews)->(size:CGSize,frames:[CGRect]) {
        var x:CGFloat=0,y:CGFloat=0,row:CGFloat=0
        var frames:[CGRect]=[]
        for subview in subviews {
            let natural=subview.sizeThatFits(.unspecified)
            let measured=subview.sizeThatFits(ProposedViewSize(width:min(width,natural.width),height:nil))
            if x>0 && x+measured.width>width {x=0;y += row+6;row=0}
            frames.append(CGRect(x:x,y:y,width:measured.width,height:measured.height))
            x += measured.width+6;row=max(row,measured.height)
        }
        return (CGSize(width:width,height:y+row),frames)
    }
}


struct ReplayResponseWordFields: View {
    @Binding var minimum:String
    @Binding var maximum:String

    var body:some View {
        VStack(alignment:.leading,spacing:ReplaySpacing.inline) {
            HStack(alignment:.top,spacing:ReplaySpacing.inline) {
                wordField("Минимум слов",value:$minimum)
                wordField("Максимум слов",value:$maximum)
            }
            Text("Пустое поле или 0 — автоматически. Модель старается соблюдать длину прозы, но это не гарантия; резерв токенов может ограничивать ответ.").font(.footnote).foregroundStyle(ReplayTheme.muted)
        }
    }

    private func wordField(_ title:String,value:Binding<String>)->some View {
        VStack(alignment:.leading,spacing:ReplaySpacing.compact) {
            Text(LocalizedStringKey(title)).font(.caption).foregroundStyle(ReplayTheme.muted)
            TextField("Автоматически",text:value)
                .keyboardType(.numberPad)
                .padding(ReplaySpacing.controlHorizontal)
                .frame(minHeight:ReplaySpacing.controlHeight)
                .replayGlassSurface(radius:ReplayRadius.field,field:true)
                .accessibilityLabel(Text(LocalizedStringKey(title)))
        }
    }
}
