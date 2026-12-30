import SwiftUI

private enum ReplayMemoryUI {
    static func title(_ kind:String)->LocalizedStringKey {
        switch kind {
        case "critical": return "Критическая"
        case "plot": return "Сюжетная"
        default: return "Обычная"
        }
    }
    static func color(_ kind:String,palette:ReplayGlassPalette)->Color {
        switch kind {
        case "critical": return .orange
        case "plot": return palette.readable
        default: return ReplayTheme.muted
        }
    }
    static func allPeople(_ state:LocalState)->[Person] {
        var ids=Set<String>()
        return (state.library+state.stories.flatMap(\.people)).filter { ids.insert($0.id).inserted }
    }
    static func selection(_ values:Binding<[String]>,id:String)->Binding<Bool> {
        Binding(get:{values.wrappedValue.contains(id)},set:{ selected in
            var list=values.wrappedValue
            if selected && !list.contains(id) {list.append(id)}
            else if !selected {list.removeAll{$0==id}}
            values.wrappedValue=list
        })
    }
    static func tagList(_ source:String)->[String] {
        var seen=Set<String>()
        return source.components(separatedBy:",").map(\.replayTrim).filter{ !$0.isEmpty && seen.insert($0.lowercased()).inserted }
    }
}

struct ReplayMemoryLibrary:View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @State private var edited:MemoryNote?
    @State private var deleting:MemoryNote?
    @State private var query=""
    @State private var kindFilter=""
    @State private var problem:String?
    private var visible:[MemoryNote] {
        store.data.notesLibrary.filter { note in
            (kindFilter.isEmpty || note.kind==kindFilter) && (query.replayTrim.isEmpty || ([note.title,note.text]+note.tags).contains{ $0.localizedCaseInsensitiveContains(query.replayTrim) })
        }
    }
    var body:some View {
        ScrollView {
            VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                ReplayScreenStyle.navigationHeading("Заметки",font:store.pixel(.navigation))
                Button { edited=MemoryNote() } label:{Text("Новая заметка").frame(maxWidth:.infinity)}
                    .buttonStyle(ReplayButtonStyle(accent:palette.accent)).disabled(store.unreadable)
                ReplayScreenCard {
                    Text("Библиотека памяти").font(store.pixel(.section)).foregroundStyle(palette.readable)
                    Text("Укажи связи с персонажами, сеттингами и новеллами. Связанные заметки копируются в память новеллы; локальные изменения не меняют библиотеку.")
                        .font(.footnote).foregroundStyle(ReplayTheme.muted)
                    TextField("Поиск по тексту и меткам",text:$query)
                        .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight)
                        .replayGlassSurface(radius:ReplayRadius.field,field:true)
                    Picker("Тип заметки",selection:$kindFilter) {
                        Text("Все").tag("")
                        Text("Обычные").tag("ordinary")
                        Text("Критические").tag("critical")
                        Text("Сюжетные").tag("plot")
                    }.pickerStyle(.menu)
                }
                if visible.isEmpty { Text("Нет заметок.").foregroundStyle(ReplayTheme.muted) }
                LazyVStack(spacing:ReplaySpacing.stack) {
                    ForEach(visible) { note in
                        ReplayScreenCard {
                            ReplayMemoryNoteHeading(note:note)
                            Text(note.text).font(.subheadline).lineLimit(5).frame(maxWidth:.infinity,alignment:.leading)
                            if !note.tags.isEmpty {Text(note.tags.map{"#"+$0}.joined(separator:"  ")).font(.caption).foregroundStyle(palette.readable)}
                            if !note.personIds.isEmpty || !note.settingIds.isEmpty || !note.storyIds.isEmpty {
                                Text("Связи: \(note.personIds.count+note.settingIds.count+note.storyIds.count)").font(.caption).foregroundStyle(ReplayTheme.muted)
                            }
                            HStack {
                                Button {edited=note} label:{Text("Редактировать").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                                Button(role:.destructive){deleting=note} label:{ReplayReaderIcon(glyph:.trash,tint:.orange)}
                                    .buttonStyle(ReplayButtonStyle()).accessibilityLabel("Удалить заметку")
                            }
                        }
                    }
                }
            }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
        }.background(ReplayGlassBackground())
        .sheet(item:$edited){ note in
            ReplayMemoryNoteEditor(initial:note,people:ReplayMemoryUI.allPeople(store.data),settings:store.data.settingsLibrary,stories:store.data.stories,allowLinks:true) { value in
                try store.saveNote(value)
            }.environmentObject(store)
        }
        .confirmationDialog("Удалить заметку?",isPresented:Binding(get:{deleting != nil},set:{if !$0 {deleting=nil}}),titleVisibility:.visible) {
            Button("Удалить",role:.destructive) {
                if let note=deleting {
                    do {try store.deleteNote(note.id)} catch {problem=error.localizedDescription}
                }
                deleting=nil
            }
            Button("Отмена",role:.cancel){deleting=nil}
        } message:{Text("Копии заметки в новеллах останутся.")}
        .alert("Replay",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})) {
            Button("Понятно",role:.cancel){problem=nil}
        } message:{Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage))}
    }
}

private struct ReplayMemoryNoteHeading:View {
    let note:MemoryNote
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    var body:some View {
        VStack(alignment:.leading,spacing:4) {
            Text(note.title).font(store.pixel(.card)).fixedSize(horizontal:false,vertical:true)
            HStack(spacing:8) {
                Text(ReplayMemoryUI.title(note.kind)).font(.caption.weight(.semibold))
                    .foregroundStyle(ReplayMemoryUI.color(note.kind,palette:palette))
                if note.knownBy.contains("author") {
                    Text("Только автор").font(.caption).foregroundStyle(ReplayTheme.muted)
                } else if !note.knownBy.isEmpty {
                    Text("Ограниченное знание").font(.caption).foregroundStyle(ReplayTheme.muted)
                }
            }
        }
    }
}

private struct ReplayMemoryNoteEditor:View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.replayGlass) private var palette
    @State private var note:MemoryNote
    @State private var tags:String
    @State private var problem:String?
    @State private var discard=false
    let initial:MemoryNote
    let people:[Person]
    let settings:[SettingCard]
    let stories:[Story]
    let allowLinks:Bool
    let onSave:(MemoryNote)throws->Void
    init(initial:MemoryNote,people:[Person],settings:[SettingCard]=[],stories:[Story]=[],allowLinks:Bool,onSave:@escaping(MemoryNote)throws->Void) {
        self.initial=initial;self.people=people;self.settings=settings;self.stories=stories
        self.allowLinks=allowLinks;self.onSave=onSave
        _note=State(initialValue:initial);_tags=State(initialValue:initial.tags.joined(separator:", "))
    }
    private var changed:Bool {note != initial || ReplayMemoryUI.tagList(tags) != initial.tags}
    var body:some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                    ReplayScreenStyle.navigationHeading("Карточка заметки",font:store.pixel(.navigation))
                    ReplayScreenCard {
                        TextField("Название",text:$note.title)
                            .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                        Picker("Тип заметки",selection:$note.kind) {
                            Text("Обычная").tag("ordinary")
                            Text("Критическая").tag("critical")
                            Text("Сюжетная").tag("plot")
                        }.pickerStyle(.menu)
                        if note.kind=="critical" {
                            Text("Включённая критическая заметка обязательна для контекста. Если она не помещается, Replay предупредит и не потеряет её молча.").font(.footnote).foregroundStyle(.orange)
                        } else if note.kind=="plot" {
                            Text("Кратко запиши ключевые события и их последствия.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        } else {
                            Text("Обычная заметка добавляется в контекст, если есть место.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        }
                        Text("Текст заметки").font(.caption).foregroundStyle(ReplayTheme.muted)
                        TextEditor(text:$note.text).frame(minHeight:140).scrollContentBackground(.hidden).padding(5)
                            .replayGlassSurface(radius:ReplayRadius.field,field:true).accessibilityLabel("Текст заметки")
                        TextField("Метки через запятую",text:$tags)
                            .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                        if !allowLinks {
                            Toggle("Учитывать при генерации",isOn:$note.enabled)
                        }
                    }
                    if allowLinks {
                        ReplayScreenCard {
                            Text("Связи").font(store.pixel(.section)).foregroundStyle(palette.readable)
                            Text("Можно выбрать несколько связей одновременно.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                            DisclosureGroup("Персонажи") {
                                if people.isEmpty {Text("Пока нет персонажей.").font(.caption).foregroundStyle(ReplayTheme.muted)}
                                ForEach(people,id:\.id){ person in
                                    Toggle(isOn:ReplayMemoryUI.selection($note.personIds,id:person.id)){Text(person.name)}
                                }
                            }
                            DisclosureGroup("Сеттинги") {
                                if settings.isEmpty {Text("Пока нет сеттингов.").font(.caption).foregroundStyle(ReplayTheme.muted)}
                                ForEach(settings){ setting in
                                    Toggle(isOn:ReplayMemoryUI.selection($note.settingIds,id:setting.id)){Text(setting.title)}
                                }
                            }
                            DisclosureGroup("Новеллы") {
                                if stories.isEmpty {Text("Пока нет новелл.").font(.caption).foregroundStyle(ReplayTheme.muted)}
                                ForEach(stories){ story in
                                    Toggle(isOn:ReplayMemoryUI.selection($note.storyIds,id:story.id)){Text(story.title)}
                                }
                            }
                        }
                    }
                    ReplayScreenCard {
                        Text("Кто знает этот факт").font(store.pixel(.section)).foregroundStyle(palette.readable)
                        Text("Рассказчик учитывает заметку, но персонаж может знать её только согласно выбранным правам. Если никого не выбрать, факт доступен всем.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        Toggle("Только автор",isOn:Binding(get:{note.knownBy.contains("author")},set:{note.knownBy=$0 ? ["author"]:[]}))
                        if !note.knownBy.contains("author") {
                            ForEach(people,id:\.id){ person in
                                Toggle(isOn:ReplayMemoryUI.selection($note.knownBy,id:person.id)){Text(person.name)}
                            }
                        }
                    }
                    HStack(spacing:ReplaySpacing.inline) {
                        Button { if changed {discard=true} else {dismiss()} } label:{Text("Отмена").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                        Button {
                            var value=note
                            value.title=value.title.replayTrim
                            value.text=value.text.replayTrim
                            value.tags=ReplayMemoryUI.tagList(tags)
                            do {try onSave(value);dismiss()} catch {problem=error.localizedDescription}
                        } label:{Text("Сохранить").frame(maxWidth:.infinity)}
                            .buttonStyle(ReplayButtonStyle(accent:palette.accent))
                            .disabled(note.title.replayTrim.isEmpty || note.text.replayTrim.isEmpty)
                    }
                }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
            }.background(ReplayGlassBackground()).navigationBarTitleDisplayMode(.inline)
        }.interactiveDismissDisabled(changed)
        .confirmationDialog("Отменить несохранённые изменения?",isPresented:$discard,titleVisibility:.visible){
            Button("Не сохранять",role:.destructive){dismiss()}
            Button("Продолжить редактирование",role:.cancel){}
        }
        .alert("Replay",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})){
            Button("Понятно",role:.cancel){problem=nil}
        } message:{Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage))}
    }
}

struct ReplayStoryMemory:View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.openURL) private var openURL
    @Environment(\.replayGlass) private var palette
    @State private var edited:MemoryNote?
    @State private var deleting:MemoryNote?
    @State private var picker=false
    @State private var budgetWindow:String
    @State private var budgetReserve:String
    @State private var problem:String?
    @State private var busy=false
    @State private var proposal:MemoryNote?
    let storyID:String
    init(story:Story) {
        storyID=story.id
        _budgetWindow=State(initialValue:String(story.contextWindow))
        _budgetReserve=State(initialValue:String(story.outputReserve))
    }
    private func attempt(_ operation:()throws->Void) {
        do {try operation()} catch {problem=error.localizedDescription}
    }
    private func requestProposal(_ story:Story) {
        guard !busy else {return}
        busy=true
        Task {
            defer {busy=false}
            do {
                let text=try await store.proposeMemory(id:storyID)
                var value=MemoryNote()
                value.title=ReplayL10n.text("Сюжетная память",language:store.data.interfaceLanguage)
                value.text=text
                value.kind="plot"
                value.atTurn=story.turns.count
                value.id="plot-summary:\(storyID):\(value.atTurn)"
                value.knownBy=["author"]
                proposal=value
            } catch {problem=error.localizedDescription}
        }
    }
    var body:some View {
        ScrollView {
            if let story=store.story(storyID) {
                VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                    ReplayScreenStyle.navigationHeading("Память новеллы",font:store.pixel(.navigation))
                    context(story)
                    ReplayScreenCard {
                        Text("Заметки новеллы").font(store.pixel(.section)).foregroundStyle(palette.readable)
                        Text("Это локальные копии. Изменения и отключение не меняют библиотеку.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        HStack(spacing:ReplaySpacing.inline) {
                            Button {var note=MemoryNote();note.atTurn=story.turns.count;edited=note} label:{Text("Новая заметка").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle(accent:palette.accent))
                            Button {picker=true} label:{Text("Из библиотеки").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                        }
                        Button {attempt{try store.attachNotes(id:storyID)}} label:{Text("Подтянуть связанные заметки").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                        if story.turns.count-(story.notes.filter{$0.kind=="plot" && $0.enabled}.map(\.atTurn).max() ?? 0)>=8 {
                            Text("Сюжетная память давно не обновлялась.").font(.footnote).foregroundStyle(palette.readable)
                        }
                        Button {
                            requestProposal(story)
                        } label:{
                            HStack {
                                if busy {ProgressView()}
                                Text("Предложить обновление сюжетной памяти")
                            }.frame(maxWidth:.infinity)
                        }.buttonStyle(ReplayButtonStyle()).disabled(busy || story.turns.isEmpty)
                        Text("Запрос к выбранной модели выполняется только по этой кнопке. Предложение сохраняется только после подтверждения.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    }
                    if story.notes.isEmpty {Text("Нет заметок.").foregroundStyle(ReplayTheme.muted)}
                    ForEach(story.notes){ note in
                        ReplayScreenCard {
                            ReplayMemoryNoteHeading(note:note)
                            Text(note.text).font(.subheadline).lineLimit(6)
                            if !note.tags.isEmpty {Text(note.tags.map{"#"+$0}.joined(separator:"  ")).font(.caption).foregroundStyle(palette.readable)}
                            if note.kind=="plot" {Text("Ход: \(note.atTurn)").font(.caption).foregroundStyle(ReplayTheme.muted)}
                            Toggle("Учитывать при генерации",isOn:Binding(get:{store.story(storyID)?.notes.first{$0.id==note.id}?.enabled ?? false},set:{ enabled in
                                var value=note;value.enabled=enabled
                                attempt{try store.saveStoryNote(id:storyID,note:value)}
                            }))
                            HStack {
                                Button {edited=note} label:{Text("Редактировать").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                                Button(role:.destructive){deleting=note} label:{ReplayReaderIcon(glyph:.trash,tint:.orange)}
                                    .buttonStyle(ReplayButtonStyle()).accessibilityLabel("Удалить заметку")
                            }
                        }
                    }
                }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
            }
        }.background(ReplayGlassBackground()).navigationBarTitleDisplayMode(.inline)
        .sheet(item:$edited){ note in
            ReplayMemoryNoteEditor(initial:note,people:store.story(storyID)?.people ?? [],allowLinks:false) { value in
                try store.saveStoryNote(id:storyID,note:value)
            }.environmentObject(store)
        }
        .sheet(isPresented:$picker){
            NavigationStack {
                ScrollView {
                    VStack(alignment:.leading,spacing:ReplaySpacing.stack){
                        ReplayScreenStyle.navigationHeading("Выбрать заметку",font:store.pixel(.navigation))
                        let attached=Set((store.story(storyID)?.notes ?? []).map(\.id))
                        let choices=store.data.notesLibrary.filter{!attached.contains($0.id)}
                        if choices.isEmpty {Text("Нет доступных заметок.").foregroundStyle(ReplayTheme.muted)}
                        ForEach(choices){ source in
                            ReplayScreenCard {
                                ReplayMemoryNoteHeading(note:source)
                                Text(source.text).font(.subheadline).lineLimit(4)
                                Button {
                                    attempt{
                                        var note=source;note.enabled=true
                                        if note.kind=="plot" {note.atTurn=store.story(storyID)?.turns.count ?? 0}
                                        try store.saveStoryNote(id:storyID,note:note)
                                        picker=false
                                    }
                                } label:{Text("Добавить").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle(accent:palette.accent))
                            }
                        }
                        Button("Закрыть"){picker=false}.buttonStyle(ReplayButtonStyle())
                    }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
                }.background(ReplayGlassBackground())
            }
        }
        .sheet(item:$proposal){ note in
            ReplayMemoryProposalEditor(note:note) { accepted in
                guard let story=store.story(storyID),story.turns.count==note.atTurn else {
                    throw ReplayError("Новелла изменилась во время запроса. Повтори ход.")
                }
                try store.saveStoryNote(id:storyID,note:accepted)
            }.environmentObject(store)
        }
        .confirmationDialog("Удалить заметку?",isPresented:Binding(get:{deleting != nil},set:{if !$0 {deleting=nil}}),titleVisibility:.visible) {
            Button("Удалить",role:.destructive){
                if let note=deleting {attempt{try store.deleteStoryNote(id:storyID,noteId:note.id)}}
                deleting=nil
            }
            Button("Отмена",role:.cancel){deleting=nil}
        } message:{Text("Заметка в библиотеке не изменится.")}
        .alert("Replay",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})){
            if store.data.provider=="ChatGPT" {Button("Управление использованием"){openURL(URL(string:"https://chatgpt.com/settings/usage")!);problem=nil}}
            Button("Понятно",role:.cancel){problem=nil}
        } message:{Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage))}
    }
    private func context(_ story:Story)->some View {
        let preview=ModelClient.contextPreview(story,answer:story.draft)
        return ReplayScreenCard {
            Text("Бюджет контекста").font(store.pixel(.section)).foregroundStyle(palette.readable)
            Toggle("Ограничивать контекст Replay",isOn:Binding(get:{store.story(storyID)?.contextBudgetEnabled ?? true},set:{enabled in
                attempt {try store.editContextBudgetEnabled(id:storyID,enabled:enabled)}
            }))
            Text("Если отключено, отправляется вся история, включая старые посты. Лимиты модели и расход токенов провайдера сохраняются.").font(.footnote).foregroundStyle(ReplayTheme.muted)
            Text("Оценка входных токенов: \(preview.estimatedTokens)").font(.caption).foregroundStyle(ReplayTheme.muted)
            if story.contextBudgetEnabled {
                Text("\(preview.estimatedTokens+preview.reserve) / \(preview.window)").font(.headline)
                ProgressView(value:Double(min(preview.estimatedTokens+preview.reserve,preview.window)),total:Double(max(1,preview.window))).tint(palette.readable)
            } else {
                Text("Ограничение контекста Replay отключено.").font(.headline)
            }
            Text("Резерв ответа: \(preview.reserve)").font(.caption).foregroundStyle(ReplayTheme.muted)
            Text("Исключено постов: \(preview.excludedPosts) · заметок: \(preview.excludedNotes)").font(.caption).foregroundStyle(ReplayTheme.muted)
            if preview.mandatoryOverflow {
                Label("Обязательный контекст не помещается. Увеличь окно или сократи обязательные данные.",systemImage:"exclamationmark.triangle.fill")
                    .font(.footnote).foregroundStyle(.orange)
            }
            Text("Включённые заметки").font(.caption.weight(.semibold))
            if preview.includedNotes.isEmpty {Text("Нет заметок.").font(.caption).foregroundStyle(ReplayTheme.muted)}
            else {
                ForEach(preview.includedNotes){ note in
                    HStack {
                        Text(note.title).font(.caption).lineLimit(2)
                        Spacer()
                        Text(ReplayMemoryUI.title(note.kind)).font(.caption2).foregroundStyle(ReplayMemoryUI.color(note.kind,palette:palette))
                    }
                }
            }
            Text("Это приблизительный расчёт. Реальное количество токенов зависит от модели.").font(.footnote).foregroundStyle(ReplayTheme.muted)
            Text("Размер окна контекста").font(.caption)
            TextField("Размер окна контекста",text:$budgetWindow)
                .keyboardType(.numberPad).padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight)
                .replayGlassSurface(radius:ReplayRadius.field,field:true)
            Text("Резерв токенов ответа").font(.caption)
            TextField("Резерв токенов ответа",text:$budgetReserve)
                .keyboardType(.numberPad).padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight)
                .replayGlassSurface(radius:ReplayRadius.field,field:true)
            Button {
                attempt {
                    guard let window=Int(budgetWindow),let reserve=Int(budgetReserve) else {throw ReplayError("Введи целые числа.")}
                    try store.editContextBudget(id:storyID,window:window,reserve:reserve)
                    if let updated=store.story(storyID) {
                        budgetWindow=String(updated.contextWindow);budgetReserve=String(updated.outputReserve)
                    }
                }
            } label:{Text("Применить бюджет").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle(accent:palette.accent))
        }
    }
}

private struct ReplayMemoryProposalEditor:View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.replayGlass) private var palette
    @State private var draft:MemoryNote
    @State private var problem:String?
    let onSave:(MemoryNote)throws->Void
    init(note:MemoryNote,onSave:@escaping(MemoryNote)throws->Void) {_draft=State(initialValue:note);self.onSave=onSave}
    var body:some View {
        NavigationStack {
            ScrollView {
                ReplayScreenCard {
                    ReplayScreenStyle.navigationHeading("Предложение сюжетной памяти",font:store.pixel(.navigation))
                    Text("Проверь факты и отредактируй текст перед сохранением. Критические заметки не изменятся.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    TextField("Название",text:$draft.title).padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight)
                        .replayGlassSurface(radius:ReplayRadius.field,field:true)
                    TextEditor(text:$draft.text).frame(minHeight:240).scrollContentBackground(.hidden).padding(5).replayGlassSurface(radius:ReplayRadius.field,field:true)
                    HStack(spacing:ReplaySpacing.inline) {
                        Button {dismiss()} label:{Text("Отклонить").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle())
                        Button {
                            do {try onSave(draft);dismiss()} catch {problem=error.localizedDescription}
                        } label:{Text("Принять").frame(maxWidth:.infinity)}.buttonStyle(ReplayButtonStyle(accent:palette.accent))
                            .disabled(draft.title.replayTrim.isEmpty || draft.text.replayTrim.isEmpty)
                    }
                }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
            }.background(ReplayGlassBackground()).navigationBarTitleDisplayMode(.inline)
        }.interactiveDismissDisabled()
        .alert("Replay",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})){
            Button("Понятно",role:.cancel){problem=nil}
        } message:{Text(verbatim:ReplayL10n.message(problem ?? "",language:store.data.interfaceLanguage))}
    }
}
