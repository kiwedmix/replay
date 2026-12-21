import SwiftUI
import PhotosUI
import ImageIO
import UIKit

struct Portrait: View {
    var person:Person
    var accent:Color
    var body: some View {
        GeometryReader { proxy in
            ZStack {
                ReplayTheme.line
                if let data=Data(base64Encoded:person.avatar), data.count<=Person.maxAvatarSize,
                   let source=CGImageSourceCreateWithData(data as CFData,nil),
                   let image=CGImageSourceCreateThumbnailAtIndex(source,0,
                       [kCGImageSourceCreateThumbnailFromImageAlways:true,kCGImageSourceThumbnailMaxPixelSize:192] as CFDictionary) {
                    Image(uiImage:UIImage(cgImage:image)).resizable().scaledToFill()
                        .frame(width:proxy.size.width,height:proxy.size.height).clipped()
                } else {
                    Text(person.name.first.map(String.init) ?? "?")
                        .font(.system(size:max(17,min(44,proxy.size.width/3)),design:.monospaced))
                        .foregroundStyle(accent)
                }
            }
        }.clipShape(RoundedRectangle(cornerRadius:11)).accessibilityHidden(true)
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
            .background(ReplayTheme.panel,in:RoundedRectangle(cornerRadius:18))
            .overlay { RoundedRectangle(cornerRadius:18).strokeBorder(active ? accent : ReplayTheme.line) }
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
                            PhotosPicker(selection:$picture, matching:.images) {
                                Portrait(person:draft,accent:store.accent).aspectRatio(1,contentMode:.fit)
                                    .overlay(alignment:.bottomTrailing) { Image(systemName:draft.avatar.isEmpty ? "plus":"pencil")
                                        .padding(8).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:7)) }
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
                            .padding(5).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:12))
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
                            .buttonStyle(ReplayButtonStyle(accent:store.accent)).disabled(analyzing)
                    }
                }.padding(16)
            }.background(ReplayTheme.bg.ignoresSafeArea())
                .navigationTitle("Карточка персонажа").navigationBarTitleDisplayMode(.inline)
        }
        .onChange(of:picture) { _, selected in
            guard let selected else { return }
            Task {
                defer { picture=nil }
                guard let input=try? await selected.loadTransferable(type:Data.self),
                      let avatar=Self.avatar(input) else { problem="Не удалось открыть фото."; return }
                draft.avatar=avatar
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
                .padding(10).frame(minHeight:46).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:12))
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
    private static func avatar(_ bytes:Data)->String? {
        guard bytes.count<50_000_000,let source=CGImageSourceCreateWithData(bytes as CFData,nil),
              let image=CGImageSourceCreateThumbnailAtIndex(source,0,[
                kCGImageSourceCreateThumbnailFromImageAlways:true,kCGImageSourceCreateThumbnailWithTransform:true,
                kCGImageSourceThumbnailMaxPixelSize:1200
              ] as CFDictionary) else { return nil }
        let format=UIGraphicsImageRendererFormat(); format.scale=1;format.opaque=true
        let rendered=UIGraphicsImageRenderer(size:CGSize(width:144,height:144),format:format).image { context in
            UIColor(white:0.16,alpha:1).setFill(); context.fill(CGRect(x:0,y:0,width:144,height:144))
            let scale=144/CGFloat(min(image.width,image.height))
            let w=CGFloat(image.width)*scale,h=CGFloat(image.height)*scale
            UIImage(cgImage:image).draw(in:CGRect(x:(144-w)/2,y:(144-h)/2,width:w,height:h))
        }
        for quality:CGFloat in [0.85,0.72,0.55,0.35] {
            if let encoded=rendered.jpegData(compressionQuality:quality)?.base64EncodedString(),encoded.utf8.count<=Person.maxAvatarSize { return encoded }
        }
        return nil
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
                    HStack(alignment:.bottom) {
                        field("Первый абзац или сцена","Например, фонарь у причала погас",value:$opening,multi:true)
                        Button {
                            confirmIfNeeded(!opening.replayTrim.isEmpty,"Заменить отправную точку?") {
                                run {
                                    let active=cast.indices.contains(player) ? cast[player]:nil
                                    opening=try await store.generateOpening(title:title,era:era,world:world,people:cast,player:active)
                                }
                            }
                        } label:{ Image(systemName:"wand.and.stars").scaleEffect(x:-1,y:1).frame(width:44,height:44) }
                        .accessibilityLabel("Сгенерировать отправную точку")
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
                        .toolbar{ ToolbarItem(placement:.cancellationAction){ Button("Закрыть"){ openLibrary=false } } }
                }
            }
            .sheet(isPresented:$newCharacter,onDismiss:{
                if let card=saveCard { add(card) }
            }) {
                CharacterEditor(initial:Person()) { saveCard=$0 }
            }
            .sheet(isPresented:Binding(get:{editIndex != nil},set:{if !$0 { editIndex=nil }})) {
                if let index=editIndex,cast.indices.contains(index) {
                    CharacterEditor(initial:cast[index]) { cast[index]=$0 }
                }
            }
            .confirmationDialog("Сохранить и в библиотеке?",isPresented:Binding(
                get:{saveCard != nil && !newCharacter},set:{if !$0 { saveCard=nil }}),titleVisibility:.visible) {
                Button("Сохранить в библиотеке") {
                    if let card=saveCard,!store.data.library.contains(card) { store.setLibrary(card,index:nil) }
                    saveCard=nil
                }
                Button("Только в новеллу",role:.cancel){ saveCard=nil }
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
                .padding(10).frame(minHeight:46).background(ReplayTheme.field,in:RoundedRectangle(cornerRadius:12))
                .accessibilityLabel(label)
        }
    }
    private func section<Content:View>(_ title:String,@ViewBuilder content:()->Content)->some View {
        VStack(alignment:.leading,spacing:9) {
            Text(title).font(store.prose(14)).foregroundStyle(store.accent)
            content()
        }.frame(maxWidth:.infinity,alignment:.leading)
            .padding(14).background(ReplayTheme.panel,in:RoundedRectangle(cornerRadius:18))
            .overlay{ RoundedRectangle(cornerRadius:18).strokeBorder(ReplayTheme.line) }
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
