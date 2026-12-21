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
            if !person.age.isEmpty { Text("Возраст: "+person.age).font(.caption2).foregroundStyle(ReplayTheme.muted).lineLimit(1) }
        }.padding(7).frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
            .background(ReplayTheme.panel,in:RoundedRectangle(cornerRadius:ReplayRadius.card))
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
    @Environment(\.dismiss) private var dismiss
    @State private var draft:Person
    @State private var rawText:String
    @State private var picture:PhotosPickerItem?
    @State private var problem:String?
    @State private var analyzing=false
    init(initial:Person,onSave:@escaping(Person)->Void) {
        self.initial=initial; self.onSave=onSave
        _draft=State(initialValue:initial)
        _rawText=State(initialValue:initial.description)
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:13) {
                    HStack(alignment:.center,spacing:12) {
                        VStack(spacing:4) {
                            PhotosPicker(selection:$picture, matching:.images,preferredItemEncoding:.current) {
                                Portrait(person:draft,accent:store.accent).aspectRatio(1,contentMode:.fit)
                                    .overlay(alignment:.bottomTrailing) { Image(systemName:draft.avatar.isEmpty ? "plus":"pencil")
                                        .padding(8).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:ReplayRadius.control)) }
                            }.accessibilityLabel(draft.avatar.isEmpty ? "Добавить фото персонажа":"Заменить фото персонажа")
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
                    VStack(alignment:.leading,spacing:6) {
                        Text("Описание").font(.caption).foregroundStyle(ReplayTheme.muted)
                        TextEditor(text:$rawText).scrollContentBackground(.hidden).frame(minHeight:110)
                            .padding(5).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:ReplayRadius.field))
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
                        } label:{ Text(initial.name.isEmpty ? "Добавить":"Сохранить").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle(accent:store.accent)).disabled(analyzing || picture != nil)
                    }
                }.padding(16)
            }.background(ReplayTheme.bg.ignoresSafeArea())
                .navigationTitle("Карточка персонажа").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement:.principal) { ReplayScreenStyle.navigationHeading("Карточка персонажа",font:store.pixel(.navigation)) } }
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
            Button("Понятно",role:.cancel){ problem=nil }
        } message:{Text(problem ?? "")}
    }
    private func snapshot()->Person {
        let marker="\n\n"+draft.traits.replayTrim
        let retain = !draft.traits.replayTrim.isEmpty && rawText.hasSuffix(marker)
        return Person(name:draft.name.replayTrim,age:draft.age,job:draft.job.replayTrim,
                      notes:retain ? String(rawText.dropLast(marker.count)):rawText,traits:retain ? draft.traits:"",avatar:draft.avatar)
    }
    private func entry(_ title:String,_ hint:String,text:Binding<String>,numeric:Bool=false)->some View {
        VStack(alignment:.leading,spacing:6) {
            Text(title).font(.caption).foregroundStyle(ReplayTheme.muted)
            TextField(hint,text:text).keyboardType(numeric ? .numberPad:.default)
                .padding(10).frame(minHeight:46).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:ReplayRadius.field))
                .accessibilityLabel(title)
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
    @Environment(\.dismiss) private var dismiss
    @State private var title=""
    @State private var era=""
    @State private var world=""
    @State private var opening=""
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
                section("01 / НАЗВАНИЕ") { field("Название новеллы","Например, Чужие письма",value:$title) }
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
                                        PersonTile(person:cast[i],accent:store.accent,active:i==player).frame(width:116)
                                    }.buttonStyle(.plain)
                                        .contextMenu { Button("Убрать",role:.destructive){ remove(i) } }
                                }
                            }
                        }.scrollIndicators(.hidden)
                    }
                    HStack(spacing:8) {
                        Button { newCharacter=true } label:{ Text("Создать нового персонажа").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle(accent:store.accent))
                        Button { openLibrary=true } label:{ Text("Выбрать из библиотеки").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle())
                    }
                }
                section("03 / СЕТТИНГ") {
                    field("Эпоха","Например, 20-й век",value:$era)
                    field("Описание мира","Например, северный порт и закрытая гавань",value:$world,multi:true)
                    HStack(spacing:8) {
                        Button {
                            confirmIfNeeded(!era.replayTrim.isEmpty || !world.replayTrim.isEmpty,"Заменить сеттинг?") {
                                run { let result=try await store.randomWorld(); era=result.era;world=result.notes }
                            }
                        } label:{ Text("Сгенерировать сеттинг").frame(maxWidth:.infinity) }.buttonStyle(ReplayButtonStyle())
                        Button {
                            run { let result=try await store.expandWorld(era:era,notes:world); era=result.era;world=result.notes }
                        } label:{ Text("Расширить сеттинг").frame(maxWidth:.infinity) }.buttonStyle(ReplayButtonStyle())
                    }
                }
                section("04 / ОТПРАВНАЯ ТОЧКА") {
                    VStack(alignment:.leading,spacing:4) {
                        Text("Первый абзац или сцена").font(.caption).foregroundStyle(ReplayTheme.muted)
                        HStack(alignment:.bottom,spacing:2) {
                            TextField("Например, фонарь у причала погас",text:$opening,axis:.vertical)
                                .lineLimit(3...9)
                                .accessibilityLabel("Первый абзац или сцена")
                                .padding(.leading,10).padding(.vertical,10)
                            Button {
                                confirmIfNeeded(!opening.replayTrim.isEmpty,"Заменить отправную точку?") {
                                    run {
                                        let active=cast.indices.contains(player) ? cast[player]:nil
                                        opening=try await store.generateOpening(title:title,era:era,world:world,people:cast,player:active)
                                    }
                                }
                            } label:{ ReplayReaderIcon(glyph:.wand,tint:ReplayScreenStyle.readableAccent(store.accent)) }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Сгенерировать отправную точку")
                        }
                        .background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:ReplayRadius.field))
                    }
                    Button {
                        run {
                            let id=try await store.create(Story(title:title.replayTrim,era:era.replayTrim,world:world.replayTrim,people:cast,player:player),first:opening)
                            onCreate(id)
                        }
                    } label:{
                        HStack{ if busy { ProgressView() }; Text("Создать историю") }.frame(maxWidth:.infinity)
                    }.buttonStyle(ReplayButtonStyle(accent:store.accent))
                }
            }.padding(16).disabled(busy)
        }.background(ReplayTheme.bg.ignoresSafeArea()).navigationTitle("Новая новелла")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement:.principal) { ReplayScreenStyle.navigationHeading("Новая новелла",font:store.pixel(.navigation)) } }
            .toolbar(.visible,for:.navigationBar)
            .sheet(isPresented:$openLibrary) {
                NavigationStack {
                    ScrollView {
                        if store.data.library.isEmpty { Text("В библиотеке ещё нет персонажей.").foregroundStyle(ReplayTheme.muted).padding() }
                        LazyVGrid(columns:[GridItem(.flexible()),GridItem(.flexible())],spacing:10) {
                            ForEach(store.data.library,id:\.self) { card in
                                Button { add(card); openLibrary=false } label:{ PersonTile(person:card,accent:store.accent) }
                                    .buttonStyle(.plain)
                            }
                        }.padding(16)
                    }.background(ReplayTheme.bg.ignoresSafeArea()).navigationTitle("Выбрать из библиотеки").navigationBarTitleDisplayMode(.inline)
                        .toolbar { ToolbarItem(placement:.principal) { ReplayScreenStyle.navigationHeading("Выбрать из библиотеки",font:store.pixel(.navigation)) } }
                        .toolbar{ ToolbarItem(placement:.cancellationAction){ Button("Закрыть"){ openLibrary=false } } }
                }
            }
            .sheet(isPresented:$newCharacter,onDismiss:{
                if let card=saveCard { add(card); showSaveCard=true }
            }) {
                CharacterEditor(initial:Person()) { saveCard=$0 }
            }
            .sheet(isPresented:Binding(get:{editIndex != nil},set:{if !$0 { editIndex=nil }})) {
                if let index=editIndex,cast.indices.contains(index) {
                    CharacterEditor(initial:cast[index]) { cast[index]=$0 }
                }
            }
            .sheet(isPresented:$showSaveCard) {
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
                            if let card=saveCard,!store.data.library.contains(card) { store.setLibrary(card,index:nil) }
                            saveCard=nil; showSaveCard=false
                        } label:{ Text("Сохранить").frame(maxWidth:.infinity) }
                            .buttonStyle(ReplayButtonStyle(accent:store.accent))
                            .keyboardShortcut(.defaultAction)
                    }
                }
                .padding(16).frame(maxWidth:440)
                .presentationDetents([.height(210),.medium])
                .presentationBackground(ReplayTheme.bg)
                .interactiveDismissDisabled()
            }
            .confirmationDialog(confirm ?? "",isPresented:Binding(get:{confirm != nil},set:{if !$0 { confirm=nil }}),titleVisibility:.visible) {
                Button("Сгенерировать"){ let action=nextAction; confirm=nil; nextAction=nil; action?() }
                Button("Отмена",role:.cancel){ confirm=nil;nextAction=nil }
            }
            .alert("Новая новелла",isPresented:Binding(get:{problem != nil},set:{if !$0 { problem=nil }})) {
                Button("Понятно",role:.cancel){ problem=nil }
            } message: { Text(problem ?? "") }
    }
    private func field(_ label:String,_ hint:String,value:Binding<String>,multi:Bool=false)->some View {
        VStack(alignment:.leading,spacing:5) {
            Text(label).font(.caption).foregroundStyle(ReplayTheme.muted)
            TextField(hint,text:value,axis:multi ? .vertical:.horizontal).lineLimit(multi ? 2...6 : 1...1)
                .padding(10).frame(minHeight:46).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:ReplayRadius.field))
                .accessibilityLabel(label)
        }
    }
    private func section<Content:View>(_ title:String,@ViewBuilder content:()->Content)->some View {
        VStack(alignment:.leading,spacing:9) {
            Text(title).font(store.pixel(.section)).foregroundStyle(ReplayScreenStyle.readableAccent(store.accent)).accessibilityAddTraits(.isHeader)
            content()
        }.frame(maxWidth:.infinity,alignment:.leading)
            .padding(14).background(ReplayTheme.panel,in:RoundedRectangle(cornerRadius:ReplayRadius.card))
            .overlay{ RoundedRectangle(cornerRadius:ReplayRadius.card).strokeBorder(ReplayTheme.line) }
    }
    private func add(_ card:Person) { if !cast.contains(card) { cast.append(card) } }
    private func remove(_ index:Int) {
        guard cast.indices.contains(index) else { return }
        cast.remove(at:index); if player>=index { player=max(0,player-1) }
    }
    private func confirmIfNeeded(_ flag:Bool,_ message:String,_ action:@escaping()->Void) {
        if flag { nextAction=action;confirm=message } else { action() }
    }
    private func run(_ action:@escaping () async throws->Void) {
        guard !busy else { return }
        busy=true
        Task {
            defer { busy=false }
            do { try await action() } catch { problem=error.localizedDescription }
        }
    }
}
