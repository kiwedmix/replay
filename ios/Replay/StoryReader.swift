import SwiftUI
import UniformTypeIdentifiers
import UIKit

struct StoryReader: View {
    let id: String
    let onDeleted: () -> Void
    @EnvironmentObject var store: ReplayStore
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.openURL) private var openURL
    @FocusState private var composerFocused: Bool
    @State private var busy=false
    @State private var latestIndex: Int?
    @State private var revealGeneration = 0
    @State private var notice: String?
    @State private var showSettings=false
    @State private var pendingExport: Bool?
    @State private var export=ReplayScreenDocument(text:"")
    @State private var exportType: UTType = .plainText
    @State private var exportTitle="Replay"
    @State private var showExport=false
    @State private var editPost:Int?
    @State private var retryNotice:String?
    @State private var infoExport=false
    @State private var pendingReturnToLibrary = false
    @State private var branchID: String?
    @State private var transcriptAtBottom = false
    private var palette:ReplayGlassPalette { store.glassPalette(for:id) }
    private var accent: Color { palette.readable }

    var body: some View {
        Group {
            if let story=store.story(id) {
                VStack(spacing:0) {
                    readerHeading(story)
                    transcript(story)
                    composer(story)
                }
            } else {
                ContentUnavailableView("Новелла не найдена",systemImage:"book.closed")
            }
        }
        .background(ReplayGlassBackground())
        .foregroundStyle(ReplayScreenStyle.text)
        .tint(accent)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.ultraThinMaterial,for:.navigationBar)
        .toolbarBackground(.visible,for:.navigationBar)
        .toolbar(.visible,for:.navigationBar)
        .sheet(isPresented:$showSettings,onDismiss:settingsClosed) {
            ReplayNovelSettings(id:id,onExport: { markdown in
                pendingExport=markdown; showSettings=false
            },onInfoExport:{ infoExport=true; showSettings=false },onDeleted:{
                pendingReturnToLibrary=true
                showSettings=false
            })
            .environmentObject(store)
            .preferredColorScheme(.dark)
        }
        .sheet(isPresented:Binding(get:{editPost != nil},set:{if !$0 { editPost=nil }})) {
            if let post=editPost, let story=store.story(id), story.turns.indices.contains(post) { ReplayPostEditor(turn:story.turns[post],opening:post==0,onSave:{ answer,scene in
                do { try store.editTurn(id:id,post:post,answer:answer,scene:scene);editPost=nil } catch { notice=error.localizedDescription }
            }).environmentObject(store) }
        }
        .navigationDestination(isPresented:Binding(get:{ branchID != nil },set:{ if !$0 { branchID=nil } })) {
            if let branchID { StoryReader(id:branchID,onDeleted:onDeleted).environmentObject(store) }
        }
        .fileExporter(isPresented:$showExport,document:export,contentType:exportType,defaultFilename:exportTitle) { result in
            if case .failure = result { notice="Не удалось сохранить текст новеллы." }
        }
        .alert("Replay",isPresented:Binding(get:{ notice != nil },set:{ if !$0 { notice=nil } })) {
            if store.data.provider=="ChatGPT" {
                Button("Управление использованием") { openURL(URL(string:"https://chatgpt.com/settings/usage")!);notice=nil }
            }
            Button("OK",role:.cancel) { notice=nil }
        } message: { Text(verbatim:ReplayL10n.message(notice ?? "",language:store.data.interfaceLanguage)) }
        .environment(\.replayGlass,palette)
    }

    private func transcript(_ story: Story) -> some View {
        ScrollViewReader { proxy in
            VStack(spacing:0) {
                GeometryReader { viewport in
                    ScrollView {
                        VStack(alignment:.leading,spacing:12) {
                            archive(story).id("reader-beginning")
                            ReplayScreenStyle.heading("Текст новеллы",accent:accent,font:store.pixel(.section))
                            if story.turns.isEmpty,!story.point.isEmpty {
                                prose(story.point,highlight:false)
                            }
                            ForEach(story.turns.indices,id:\.self) { i in
                                VStack(alignment:.leading,spacing:4) {
                                    revisionSurface(story,index:i).id(proseID(i))
                                    revisionControls(story,post:i)
                                }
                            }
                            if let retryNotice { Text(retryNotice).font(.footnote).foregroundStyle(.orange) }
                            if busy {
                                ReplayScreenCard { ReplayWaitingPixels(accent:accent) }
                                    .id("waiting")
                            } else if let last=story.turns.last,!last.options.isEmpty {
                                options(story,last.options)
                            }
                            Color.clear.frame(height:1).id("reader-end").accessibilityHidden(true)
                        }
                        .padding(.horizontal,ReplaySpacing.screen)
                        .padding(.vertical,10)
                        .frame(maxWidth:620)
                        .frame(maxWidth:.infinity)
                        .background {
                            GeometryReader { content in
                                Color.clear.preference(key:ReplayTranscriptBottomKey.self,value:
                                    content.frame(in:.named("replay-transcript")).maxY <= viewport.size.height+16)
                            }
                            .allowsHitTesting(false)
                        }
                    }
                    .coordinateSpace(name:"replay-transcript")
                    .onPreferenceChange(ReplayTranscriptBottomKey.self) { transcriptAtBottom=$0 }
                    .scrollDismissesKeyboard(.interactively)
                }
                HStack {
                    if store.data.provider=="ChatGPT",store.chatGPTPlanEnabled {
                        VStack(alignment:.leading,spacing:2) {
                            Text("Используется план ChatGPT").font(.caption).foregroundStyle(ReplayTheme.muted)
                            Link("Управление использованием",destination:URL(string:"https://chatgpt.com/settings/usage")!)
                                .font(.caption.weight(.medium))
                        }
                    }
                    Spacer()
                    Button {
                        reveal(transcriptAtBottom ? "reader-beginning" : "reader-end",
                               anchor:transcriptAtBottom ? .top : .bottom,proxy:proxy)
                    } label: {
                        ReplayReaderIcon(glyph:transcriptAtBottom ? .up : .down,tint:accent,glyphSize:22)
                            .replayGlassSurface(radius:ReplayRadius.control,field:true,translucent:true)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text(LocalizedStringKey(transcriptAtBottom ? "В начало новеллы" : "В конец новеллы")))
                    .accessibilityIdentifier("reader-jump")
                }
                .padding(.horizontal,ReplaySpacing.screen)
                .frame(maxWidth:620)
                .frame(maxWidth:.infinity)
            }
            .task(id:id) {
                if story.turns.count>1 {
                    await Task.yield()
                    proxy.scrollTo(proseID(story.turns.count-1),anchor:.top)
                }
            }
            .onChange(of:busy) { _, working in
                if working { reveal("waiting",anchor:.bottom,proxy:proxy) }
            }
            .onChange(of:revealGeneration) { _, _ in
                guard let latestIndex else { return }
                reveal(proseID(latestIndex),anchor:.top,proxy:proxy)
            }
        }
    }

    private func readerHeading(_ story: Story) -> some View {
        HStack(alignment:.center,spacing:4) {
            Text(story.title).font(store.pixel(.navigation))
                .lineLimit(2).fixedSize(horizontal:false,vertical:true)
                .frame(maxWidth:.infinity,alignment:.leading).offset(y:-2)
                .accessibilityAddTraits(.isHeader)
            Button { showSettings=true } label: { ReplayReaderIcon(glyph:.gear,tint:accent) }
                .accessibilityLabel("Настройки новеллы")
                .buttonStyle(.plain)
                .disabled(busy)
                .opacity(busy ? 0.6 : 1)
        }
        .padding(ReplaySpacing.inline)
        .replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
        .padding(.horizontal,ReplaySpacing.screen).padding(.top,ReplaySpacing.compact)
        .frame(maxWidth:620).frame(maxWidth:.infinity)
    }

    private func archive(_ story: Story) -> some View {
        ReplayScreenCard {
            ReplayScreenStyle.heading("Архив новеллы",accent:accent,font:store.pixel(.section))
            if let person=story.people[safe:story.player] {
                HStack(spacing:10) {
                    ReplayReaderPortrait(person:person,accent:accent,side:40)
                    VStack(alignment:.leading,spacing:3) {
                        Text("Активный персонаж: \(person.name)").font(.subheadline.weight(.semibold))
                        Text(LocalizedStringKey(store.data.provider)).font(.footnote).foregroundStyle(ReplayTheme.muted)
                    }
                }
            }
            if !story.people.isEmpty {
                ScrollView(.horizontal) {
                    HStack(spacing:8) {
                        ForEach(story.people.indices,id:\.self) { index in
                            let person=story.people[index]
                            HStack(spacing:6) {
                                ReplayReaderPortrait(person:person,accent:accent,side:26)
                                Text(person.name).font(.footnote.weight(.medium)).lineLimit(1)
                            }
                            .padding(6)
                            .replayGlassSurface(radius:ReplayRadius.field,field:true)
                            .overlay {
                                RoundedRectangle(cornerRadius:ReplayRadius.field)
                                    .strokeBorder(index == story.player ? accent : ReplayTheme.line)
                            }
                            .foregroundStyle(index == story.player ? accent : ReplayScreenStyle.text)
                            .accessibilityElement(children:.combine)
                            .accessibilityAddTraits(index == story.player ? .isSelected : [])
                        }
                    }
                }
                .scrollIndicators(.hidden)
            }
        }
    }

    private func prose(_ text:String,highlight:Bool) -> some View {
        ReplayScreenCard(tint:highlight ? accent : nil) {
            storyProseText(text)
                .font(store.prose(19)).lineSpacing(5)
                // Generated/imported prose is data, never a browser navigation.
                .environment(\.openURL,OpenURLAction { _ in .discarded })
                .textSelection(.enabled)
                .fixedSize(horizontal:false,vertical:true)
        }
    }

    private func storyProseText(_ text:String)->Text {
        guard var rendered=try? AttributedString(markdown:text,options:.init(interpretedSyntax:.inlineOnlyPreservingWhitespace)) else {
            return Text(verbatim:text)
        }
        // Keep inline emphasis while discarding link destinations from untrusted prose.
        rendered.link=nil
        if store.story(id)?.formattingEnabled ?? true { return Text(rendered) }
        return Text(verbatim:String(rendered.characters))
    }

    @ViewBuilder private func revisionSurface(_ story: Story,index: Int) -> some View {
        let card = prose(story.turns[index].prose,highlight:latestIndex == index)
        if story.revisions(at:index).count > 1 {
            card
                .contentShape(Rectangle())
                .simultaneousGesture(DragGesture(minimumDistance:25).onEnded { value in
                    finishRevisionSwipe(value.translation,post:index)
                })
                .focusable(!busy)
                .onKeyPress(.leftArrow) { !composerFocused && stepRevision(-1,post:index) ? .handled : .ignored }
                .onKeyPress(.rightArrow) { !composerFocused && stepRevision(1,post:index) ? .handled : .ignored }
                .accessibilityElement(children:.combine)
                .accessibilityValue("Версия \(story.revisionIndex(at:index)+1) из \(story.revisions(at:index).count)")
                .accessibilityAdjustableAction { direction in
                    switch direction {
                    case .increment: _=stepRevision(1,post:index)
                    case .decrement: _=stepRevision(-1,post:index)
                    @unknown default: break
                    }
                }
                #if targetEnvironment(macCatalyst)
                .background(ReplayTrackpadSwipe(onSwipe:{ finishRevisionSwipe($0,post:index) }).allowsHitTesting(false))
                #endif
        } else {
            card
        }
    }

    private func finishRevisionSwipe(_ translation: CGSize,post:Int) {
        guard abs(translation.width) >= 38,abs(translation.width) >= 1.4*abs(translation.height) else { return }
        if stepRevision(translation.width < 0 ? 1 : -1,post:post) { composerFocused=false }
    }

    private func stepRevision(_ delta: Int,post:Int) -> Bool {
        guard !busy,let story=store.story(id) else { return false }
        let target=story.revisionIndex(at:post)+delta
        guard target>=0,target<story.revisions(at:post).count else { return false }
        showRevision(target,post:post)
        return true
    }

    private func revisionControls(_ story: Story,post:Int) -> some View {
        let opening=post==0
        let total=max(1,story.revisions(at:post).count)
        let selected=min(total,max(1,story.revisionIndex(at:post)+1))
        return HStack(spacing:0) {
            Text("\(selected) из \(total)")
                .font(.footnote.weight(.medium)).monospacedDigit()
                .foregroundStyle(ReplayTheme.muted)
                .accessibilityLabel("Версия \(selected) из \(total)")
                .padding(.trailing,4)
            Button(action:{regenerate(post:post)}) {
                ReplayReaderIcon(glyph:.regenerate,tint:accent,glyphSize:19)
            }
            .buttonStyle(.plain)
            .disabled(story.revisions(at:post).count>=20)
            .accessibilityLabel("Перегенерировать")
            .accessibilityHint(Text(LocalizedStringKey(opening ? "Переписать вступление" : "Переписать ответ приложения на тот же ход")))
            Button { branchFromPost(story,post:post) } label:{
                ReplayReaderIcon(glyph:.branch,tint:accent,glyphSize:19)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Создать ветку")
            .accessibilityHint("Сохранить текущую версию в отдельной новелле")
            Button { editPost=post } label:{ ReplayReaderIcon(glyph:.pencil,tint:accent,glyphSize:19) }.buttonStyle(.plain).accessibilityLabel("Редактировать пост")
        }
        .frame(maxWidth:.infinity,alignment:.trailing)
        .disabled(busy)
        .opacity(busy ? 0.62 : 1)
    }

    private func showRevision(_ index: Int,post:Int) {
        guard !busy else {return}
        store.selectRevision(index,id:id,post:post)
    }
    private func regenerate(post:Int) {
        guard !busy else {return}
        performGeneration(post:post) { try await store.regenerate(id,post:post) }
    }
    private func performGeneration(post:Int?,_ operation:@escaping () async throws -> Void) {
        let original=store.generationSelection
        busy=true; composerFocused=false; retryNotice=nil
        Task {
            defer { busy=false }
            do {
                guard original==store.generationSelection else { throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.") }
                try await operation()
            }
            catch {
                if Task.isCancelled {return}
                // Plan-based inference is never automatically repeated: the user
                // can inspect plan usage and explicitly retry after an error.
                if original.provider=="ChatGPT" || original != store.generationSelection {notice=error.localizedDescription;return}
                if !ModelClient.canRetryGeneration(error) {notice=error.localizedDescription;return}
                retryNotice=ReplayL10n.message(error.localizedDescription,language:store.data.interfaceLanguage)+ReplayL10n.text(" · Повторяю запрос…",language:store.data.interfaceLanguage)
                do {
                    try await Task.sleep(nanoseconds:500_000_000)
                    guard original==store.generationSelection else { throw ReplayError("Подключение модели изменилось. Повтори запрос вручную.") }
                    try await operation()
                    retryNotice=retryNotice?.replacingOccurrences(of:ReplayL10n.text(" · Повторяю запрос…",language:store.data.interfaceLanguage),with:ReplayL10n.text(" · Повтор успешен",language:store.data.interfaceLanguage))
                }
                catch { retryNotice=ReplayL10n.message(error.localizedDescription,language:store.data.interfaceLanguage); notice=error.localizedDescription; return }
            }
            if let post { latestIndex=post; revealGeneration += 1 } else { revealLatestResponse() }
        }
    }

    private func revealLatestResponse() {
        guard let story=store.story(id),!story.turns.isEmpty else { return }
        latestIndex=story.turns.count-1
        revealGeneration += 1
    }

    private func branchFromPost(_ story: Story,post:Int) {
        guard !busy,!story.turns.isEmpty else { return }
        let base=story.title+ReplayL10n.text(" · ветка",language:store.data.interfaceLanguage)
        let existing=Set(store.data.stories.map(\.title))
        var title=base
        var number=2
        while existing.contains(title) {
            title=base+" \(number)"
            number += 1
        }
        do { branchID=try store.branch(id,title:title,count:post+1) }
        catch { notice=error.localizedDescription }
    }

    private func options(_ story: Story,_ entries:[String]) -> some View {
        VStack(alignment:.leading,spacing:6) {
            VStack(spacing:0) {
                ForEach(entries.indices,id:\.self) { index in
                    if index>0 { Divider().overlay(ReplayTheme.line) }
                    HStack(alignment:.center,spacing:2) {
                        Button { send(entries[index]) } label: { ReplayReaderIcon(glyph:.send,tint:accent) }
                            .buttonStyle(.plain).accessibilityLabel("Отправить вариант \(index+1)")
                        Text(entries[index]).font(.subheadline)
                            .frame(maxWidth:.infinity,alignment:.leading)
                            .fixedSize(horizontal:false,vertical:true)
                            .accessibilityLabel("Вариант \(index+1): \(entries[index])")
                        Button {
                            let old=store.story(id)?.draft ?? story.draft
                            store.setDraft(old.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty ? entries[index] : old+"\n"+entries[index],id:id)
                            composerFocused=true
                        } label: { ReplayReaderIcon(glyph:.insert,tint:ReplayScreenStyle.muted,glyphSize:17) }
                            .buttonStyle(.plain).accessibilityLabel("Вставить вариант \(index+1) для правки")
                    }
                    .padding(.horizontal,4).padding(.vertical,2)
                }
            }
            .replayGlassSurface(radius:ReplayRadius.card)

        }
    }

    private func composer(_ story: Story) -> some View {
        HStack(spacing:7) {
            if let person=story.people[safe:story.player] {
                ReplayReaderPortrait(person:person,accent:accent,side:32)
            }
            TextField("Твой следующий ход",text:Binding(
                get:{ store.story(id)?.draft ?? story.draft },
                set:{ store.setDraft($0,id:id) }
            ),axis:.vertical)
            .lineLimit(1...5)
            .focused($composerFocused)
            .textFieldStyle(.plain)
            .padding(.horizontal,10)
            .padding(.vertical,9)
            .replayGlassSurface(radius:ReplayRadius.field,field:true,translucent:true)
            .accessibilityLabel("Твой следующий ход")
            Button { send(store.story(id)?.draft ?? story.draft) } label: { ReplayReaderIcon(glyph:.send,tint:accent) }
                .buttonStyle(.plain).accessibilityLabel("Отправить ход")
                .disabled(story.draft.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
        }
        .frame(maxWidth:620)
        .frame(maxWidth:.infinity)
        .padding(ReplaySpacing.inline)
        .replayGlassSurface(radius:ReplayRadius.strip,chrome:true,translucent:true)
        .padding(.horizontal,ReplaySpacing.screen)
        .padding(.vertical,ReplaySpacing.compact)
        .disabled(busy)
    }

    private func send(_ text:String) {
        let answer=text.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !busy,!answer.isEmpty else { return }
        store.setDraft(answer,id:id)
        performGeneration(post:nil) { try await store.send(answer,id:id) }
    }

    private func proseID(_ index:Int) -> String { "prose-\(index)" }
    private func reveal(_ id:String,anchor:UnitPoint,proxy:ScrollViewProxy) {
        Task { @MainActor in
            await Task.yield() // Let SwiftUI lay out the newly inserted response before seeking to its first line.
            if reduceMotion { proxy.scrollTo(id,anchor:anchor) }
            else { withAnimation(.easeInOut(duration:0.46)) { proxy.scrollTo(id,anchor:anchor) } }
        }
    }

    private func settingsClosed() {
        if pendingReturnToLibrary {
            pendingReturnToLibrary=false
            onDeleted()
            return
        }
        if infoExport,let story=store.story(id) {
            infoExport=false
            func label(_ value:String)->String {ReplayL10n.text(value,language:story.language)}
            let worldText=[label("Сеттинг"),story.era,story.world,label("Тон: ")+story.tones.joined(separator:", ")].joined(separator:"\n")
            let characterText=story.people.map { [label("Имя: ")+$0.name,label("Возраст: ")+$0.age,label("Профессия: ")+$0.job,label("Языки персонажа")+": "+$0.languages.joined(separator:", "),$0.description].joined(separator:"\n") }.joined(separator:"\n\n")
            export=ReplayScreenDocument(text:[story.title,worldText,label("Персонажи")+"\n"+characterText].joined(separator:"\n\n"))
            exportType = .plainText
            exportTitle=ReplayScreenStyle.filename(story.title+label(" — сведения"),fallback:"Replay")
            showExport=true
            return
        }
        guard let markdown=pendingExport,let story=store.story(id) else { return }
        pendingExport=nil
        let body=story.turns.isEmpty ? (markdown ? "# " : "")+story.title+"\n\n"+story.point+"\n" : (markdown ? story.exportMarkdown() : story.exportText())
        export=ReplayScreenDocument(text:body)
        exportType=markdown ? ReplayScreenDocument.markdown : .plainText
        exportTitle=ReplayScreenStyle.filename(story.title,fallback:"Replay")
        showExport=true
    }
}

private struct ReplayTranscriptBottomKey: PreferenceKey {
    static let defaultValue=false
    static func reduce(value:inout Bool,nextValue:()->Bool) { value=nextValue() }
}

private struct ReplayNovelSettings: View {
    var id:String
    var onExport:(Bool)->Void
    var onInfoExport:()->Void
    var onDeleted:()->Void
    @EnvironmentObject var store: ReplayStore
    @Environment(\.dismiss) private var dismiss
    @State private var showCast=false
    @State private var addFromLibrary=false
    @State private var showSetting=false
    @State private var showAccent=false
    @State private var showFolders=false
    @State private var showTextEditor=false
    @State private var showMemory=false
    @State private var showResponseWords=false
    @State private var editError:String?
    @State private var confirmDelete=false
    @State private var deleteError:String?
    @State private var edit: CastEntry?
    private struct CastEntry: Identifiable {
        let id:Int
        let person:Person
    }
    private var palette:ReplayGlassPalette {store.glassPalette(for:id)}
    private var accent:Color {palette.readable}
    private var secondary:ReplayScreenPill {ReplayScreenPill(accent:palette.accent)}
    private var primary:ReplayScreenPill {ReplayScreenPill(accent:palette.accent,ink:ReplayScreenStyle.onAccent(palette.accent),primary:true)}

    var body: some View {
        NavigationStack {
            ScrollView {
                if let story=store.story(id) {
                    VStack(alignment:.leading,spacing:14) {
                        Text("Настройки новеллы").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader).frame(maxWidth:.infinity,alignment:.leading).offset(y:-2).padding(ReplaySpacing.card).replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
                        ReplayScreenCard {
                            ReplayLanguagePicker(title:"Язык новеллы",language:Binding(get:{store.story(id)?.language ?? "ru"},set:{ language in
                                do { try store.editStoryLanguage(id:id,language:language,formattingEnabled:store.story(id)?.formattingEnabled ?? true) }
                                catch {editError=error.localizedDescription}
                            }))
                            Toggle("Отображать разметку",isOn:Binding(get:{store.story(id)?.formattingEnabled ?? true},set:{ enabled in
                                do { try store.editStoryLanguage(id:id,language:store.story(id)?.language ?? "ru",formattingEnabled:enabled) }
                                catch {editError=error.localizedDescription}
                            })).tint(accent)
                            Text("Скрытие форматирования не удаляет исходную разметку.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                            Button { showResponseWords=true } label:{ actionLabel("Длина ответа",glyph:.document) }.buttonStyle(secondary)
                            Button { showTextEditor=true } label:{ actionLabel("Редактировать весь текст",glyph:.pencil) }.buttonStyle(secondary)
                            Button { showMemory=true } label:{ actionLabel("Память новеллы",glyph:.document) }.buttonStyle(secondary)
                            HStack(spacing:8) {
                                Button { showCast=true } label:{ actionLabel("Редактировать персонажей",glyph:.person) }.buttonStyle(secondary)
                                Button { showSetting=true } label:{ actionLabel("Сеттинг и тон",glyph:.globe) }.buttonStyle(secondary)
                            }
                            HStack(spacing:8) {
                                Button { onExport(false) } label:{ actionLabel("Скачать .txt",glyph:.document) }.buttonStyle(secondary)
                                Button { onExport(true) } label:{ actionLabel("Скачать .md",glyph:.document) }.buttonStyle(secondary)
                            }
                            HStack(spacing:8) {
                                Button { onInfoExport() } label:{ actionLabel("Экспорт персонажей и сеттинга",glyph:.export) }.buttonStyle(secondary)
                                Button { showFolders=true } label:{ actionLabel("Переместить в папку",glyph:.folder) }.buttonStyle(secondary)
                            }
                            HStack(spacing:8) {
                                Button(role:.destructive) { confirmDelete=true } label:{ actionLabel("Удалить новеллу",glyph:.trash,color:Color(red:1,green:0.56,blue:0.55)) }.buttonStyle(secondary)
                                Button { showAccent=true } label:{ actionLabel("Акцент новеллы",glyph:.palette) }.buttonStyle(secondary)
                            }
                            Button("Закрыть") { dismiss() }.buttonStyle(primary)
                        }
                    }
                    .padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
                }
            }
            .background(ReplayGlassBackground())
            .navigationDestination(isPresented:$showCast) {
                castScreen
            }
            .navigationDestination(isPresented:$showMemory) {
                if let story=store.story(id) {ReplayStoryMemory(story:story).environmentObject(store)}
            }
            .sheet(isPresented:$showTextEditor) {
                if let story=store.story(id) { ReplayFullStoryEditor(story:story).environmentObject(store) }
            }
            .sheet(isPresented:$showResponseWords) {
                if let story=store.story(id) { ReplayResponseWordsEditor(story:story).environmentObject(store) }
            }
            .sheet(isPresented:$showAccent) {
                if let story=store.story(id) { ReplayStoryAccentEditor(story:story,global:store.glassPalette).environmentObject(store) }
            }
            .sheet(isPresented:$showSetting) {
                if let story=store.story(id) { ReplaySettingEditor(initial:SettingCard(title:story.title,era:story.era,world:story.world),tones:story.tones,storyMode:true,storyLanguage:story.language,sourceSettingId:story.settingId) { card,tones,settingId in store.editSetting(id:id,era:card.era,world:card.world,tones:tones,settingId:settingId) }.environmentObject(store) }
            }
        }
        .background(ReplayGlassBackground())
        .environment(\.replayGlass,palette)
        .scrollContentBackground(.hidden)
        .foregroundStyle(ReplayScreenStyle.text)
        .tint(accent)
        .sheet(item:$edit) { entry in
            NavigationStack {
                CharacterEditor(initial:entry.person,onSave:{ person in
                    store.editPerson(person,index:entry.id,id:id)
                    edit=nil
                })
            }
            .environmentObject(store)
        }
        .sheet(isPresented:$addFromLibrary) {
            NavigationStack {
                ScrollView {
                    VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                        ReplayScreenStyle.navigationHeading("Выбрать из библиотеки",font:store.pixel(.navigation))
                        let used=Set((store.story(id)?.people ?? []).map(\.id))
                        let available=store.data.library.filter{!used.contains($0.id)}
                        if available.isEmpty {Text("В библиотеке ещё нет доступных персонажей.").foregroundStyle(ReplayTheme.muted)}
                        LazyVGrid(columns:[GridItem(.flexible()),GridItem(.flexible())],spacing:ReplaySpacing.grid) {
                            ForEach(available,id:\.id) { person in
                                Button {
                                    do {try store.addStoryPerson(id:id,person:person);addFromLibrary=false}
                                    catch {editError=error.localizedDescription;addFromLibrary=false}
                                } label:{PersonTile(person:person,accent:palette.accent)}.buttonStyle(.plain)
                            }
                        }
                        Button("Закрыть"){addFromLibrary=false}.buttonStyle(ReplayButtonStyle())
                    }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
                }.background(ReplayGlassBackground())
            }
            .environmentObject(store)
        }
        .confirmationDialog("Переместить новеллу",isPresented:$showFolders,titleVisibility:.visible) {
            Button("Вне папок") { store.moveStory(id,to:nil) }
            ForEach(store.data.folders) { folder in Button(folder.name) { store.moveStory(id,to:folder.id) } }
            Button("Отмена",role:.cancel) {}
        }
        .confirmationDialog("Удалить «\(store.story(id)?.title ?? "")»?",isPresented:$confirmDelete,titleVisibility:.visible) {
            Button("Отмена",role:.cancel) {}
            Button("Удалить новеллу",role:.destructive,action:deleteStory)
        } message:{
            Text("Текст, черновик и версии этой новеллы будут удалены без возможности отмены. Персонажи в библиотеке, отдельные ветки и уже сохранённые файлы останутся.")
        }
        .alert("Не удалось изменить новеллу",isPresented:Binding(get:{editError != nil},set:{if !$0 {editError=nil}})) {
            Button("Понятно",role:.cancel){editError=nil}
        } message:{Text(LocalizedStringKey(editError ?? ""))}
        .alert("Не удалось удалить новеллу",isPresented:Binding(get:{ deleteError != nil },set:{ if !$0 { deleteError=nil } })) {
            Button("Понятно",role:.cancel) { deleteError=nil }
        } message:{ Text(LocalizedStringKey(deleteError ?? "")) }
    }

    private func actionLabel(_ title:String,glyph:ReplayReaderGlyph,color:Color?=nil)->some View {
        HStack(alignment:.center,spacing:ReplaySpacing.compact) {
            ReplayReaderIcon(glyph:glyph,tint:color ?? accent,glyphSize:17,tapSize:22)
                .fixedSize()
            Text(LocalizedStringKey(title)).foregroundStyle(color ?? ReplayScreenStyle.text).font(.footnote.weight(.semibold))
                .multilineTextAlignment(.center).fixedSize(horizontal:false,vertical:true)
                .frame(maxWidth:.infinity,alignment:.center)
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    private func deleteStory() {
        do {
            try store.deleteStory(id:id)
            onDeleted()
        } catch { deleteError=error.localizedDescription }
    }

    private var castScreen: some View {
        ScrollView {
            ReplayScreenStyle.navigationHeading("Персонажи новеллы",font:store.pixel(.navigation))
                .padding(.horizontal,ReplaySpacing.screen).padding(.top,12)
            Button {addFromLibrary=true} label:{Text("Выбрать из библиотеки").frame(maxWidth:.infinity)}
                .buttonStyle(ReplayButtonStyle(accent:palette.accent))
                .padding(.horizontal,ReplaySpacing.screen)
            if let story=store.story(id) {
                LazyVGrid(columns:Array(repeating:GridItem(.flexible(),spacing:10),count:2),spacing:10) {
                    ForEach(story.people.indices,id:\.self) { index in
                        let person=story.people[index]
                        Button { edit=CastEntry(id:index,person:person) } label: {
                            ReplayScreenCard(tint:index == story.player ? accent : nil) {
                                ReplayReaderPortrait(person:person,accent:accent,side:66)
                                Text(person.name).font(.subheadline.weight(.semibold))
                                Text([person.job,person.age].filter{ !$0.isEmpty }.joined(separator:", "))
                                    .font(.caption).foregroundStyle(ReplayTheme.muted)
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(index == story.player ? .isSelected : [])
                    }
                }
                .padding(ReplaySpacing.screen).frame(maxWidth:620)
            }
        }
        .background(ReplayGlassBackground())
        .navigationBarTitleDisplayMode(.inline)
    }


}

private struct ReplayReaderPortrait: View {
    let person:Person
    let accent:Color
    let side:CGFloat
    @Environment(\.displayScale) private var displayScale
    var body: some View {
        ZStack {
            ReplayTheme.field
            if let image=ReplayAvatar.image(person.avatar,pixelSize:side*displayScale) {
                Image(uiImage:image).resizable().interpolation(.high).scaledToFill()
            } else {
                Text(String(person.name.first ?? "?")).font(.system(size:side*0.42,weight:.semibold,design:.monospaced))
                    .foregroundStyle(accent)
            }
        }
        .frame(width:side,height:side)
        .clipShape(RoundedRectangle(cornerRadius:ReplayRadius.portrait))
        .overlay {
            RoundedRectangle(cornerRadius:ReplayRadius.portrait).strokeBorder(ReplayTheme.line)
        }
        .accessibilityHidden(true)
    }
}

private struct ReplayWaitingPixels: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let accent:Color
    var body: some View {
        HStack(spacing:9) {
            if reduceMotion {
                pixels(step:0)
            } else {
                TimelineView(.periodic(from:Date(),by:0.18)) { context in
                    pixels(step:Int(context.date.timeIntervalSinceReferenceDate*5.56)%3)
                }
            }
            Text("Готовлю продолжение…").font(.footnote).foregroundStyle(ReplayTheme.muted)
        }
        .accessibilityElement(children:.combine)
    }
    private func pixels(step:Int) -> some View {
        HStack(spacing:5) {
            ForEach(0..<3) { i in Rectangle().fill(accent.opacity(i == step ? 1 : 0.36)).frame(width:5,height:5) }
        }
        .accessibilityHidden(true)
    }
}

private extension Array {
    subscript(safe index:Int) -> Element? { indices.contains(index) ? self[index] : nil }
}

#if targetEnvironment(macCatalyst)
// UIKit's scroll-pan recognizer receives indirect trackpad gestures that are not SwiftUI drags.
private struct ReplayTrackpadSwipe: UIViewRepresentable {
    let onSwipe:(CGSize)->Void

    func makeCoordinator()->Coordinator { Coordinator() }
    func makeUIView(context:Context)->Surface {
        let view=Surface()
        view.isUserInteractionEnabled=false
        let coordinator=context.coordinator
        coordinator.surface=view
        coordinator.onSwipe=onSwipe
        view.windowChanged={ [weak coordinator] in coordinator?.attach(to:$0) }
        return view
    }
    func updateUIView(_ uiView:Surface,context:Context) { context.coordinator.onSwipe=onSwipe }
    static func dismantleUIView(_ uiView:Surface,coordinator:Coordinator) { coordinator.attach(to:nil) }

    final class Surface:UIView {
        var windowChanged:((UIWindow?)->Void)?
        override func didMoveToWindow() {
            super.didMoveToWindow()
            windowChanged?(window)
        }
    }

    final class Coordinator:NSObject,UIGestureRecognizerDelegate {
        weak var surface:Surface?
        var onSwipe:((CGSize)->Void)?
        private lazy var pan:UIPanGestureRecognizer = {
            let value=UIPanGestureRecognizer(target:self,action:#selector(handle(_:)))
            value.allowedScrollTypesMask=[.continuous,.discrete]
            value.allowedTouchTypes=[] // Indirect scrolling only; SwiftUI handles mouse/finger drags.
            value.cancelsTouchesInView=false
            value.delegate=self
            return value
        }()
        func attach(to window:UIWindow?) {
            if pan.view !== window { pan.view?.removeGestureRecognizer(pan); window?.addGestureRecognizer(pan) }
        }
        func gestureRecognizerShouldBegin(_ gestureRecognizer:UIGestureRecognizer)->Bool {
            guard let surface,surface.window != nil,!surface.isHidden,
                  surface.bounds.contains(pan.location(in:surface)) else { return false }
            let v=pan.velocity(in:surface)
            return abs(v.x)>1.4*abs(v.y)
        }
        func gestureRecognizer(_ gestureRecognizer:UIGestureRecognizer,shouldRecognizeSimultaneouslyWith otherGestureRecognizer:UIGestureRecognizer)->Bool { true }
        @objc private func handle(_ gesture:UIPanGestureRecognizer) {
            guard gesture.state == .ended,let surface else { return }
            let delta=gesture.translation(in:surface)
            onSwipe?(CGSize(width:delta.x,height:delta.y))
        }
    }
}
#endif

private struct ReplayPostEditor: View {
    @EnvironmentObject var store:ReplayStore
    @Environment(\.replayGlass) private var palette
    @Environment(\.dismiss) var dismiss
    @State var answer:String
    @State var scene:String
    var opening:Bool
    let onSave:(String,String)->Void
    init(turn:Turn,opening:Bool,onSave:@escaping(String,String)->Void) {
       _answer=State(initialValue:turn.answer);_scene=State(initialValue:turn.prose);self.opening=opening;self.onSave=onSave
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                ReplayScreenCard {
                    if !opening { Text("Действие пользователя"); TextEditor(text:$answer).frame(minHeight:90).scrollContentBackground(.hidden).replayGlassSurface(radius:ReplayRadius.field,field:true) }
                    Text("Текст новеллы")
                    TextEditor(text:$scene).frame(minHeight:220).scrollContentBackground(.hidden).replayGlassSurface(radius:ReplayRadius.field,field:true)
                    Button("Сохранить") { onSave(answer,scene);dismiss() }.buttonStyle(ReplayButtonStyle(accent:palette.accent)).disabled(scene.replayTrim.isEmpty)
                    Button("Отмена") { dismiss() }.buttonStyle(ReplayButtonStyle())
                }.padding(ReplaySpacing.screen)
            }.background(ReplayGlassBackground()).navigationTitle("Редактировать пост")
        }
    }
}

private struct ReplayStoryAccentEditor: View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.dismiss) private var dismiss
    let storyID:String
    @State private var hue:Double
    @State private var brightness:Double
    @State private var inherits:Bool
    @State private var problem:String?
    init(story:Story,global:ReplayGlassPalette) {
        storyID=story.id
        _hue=State(initialValue:story.accentHue ?? global.hue)
        _brightness=State(initialValue:story.accentBrightness ?? global.brightness)
        _inherits=State(initialValue:story.accentHue == nil || story.accentBrightness == nil)
    }
    private var preview:ReplayGlassPalette {
        inherits ? store.glassPalette : ReplayGlassPalette(hue:hue,brightness:brightness,monochrome:store.data.monochrome)
    }
    var body:some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:16) {
                    ReplayScreenStyle.navigationHeading("Акцент новеллы",font:store.pixel(.navigation))
                    ReplayScreenCard {
                        Toggle("Использовать общий акцент",isOn:$inherits).tint(preview.accent)
                        Text("Этот цвет применяется только к выбранной новелле и её новым веткам. Остальная библиотека сохраняет общий акцент.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                        VStack(alignment:.leading,spacing:8) {
                            if !store.data.monochrome {
                                Text("Оттенок: \(Int(hue))°")
                                ReplayHuePalette(hue:$hue)
                            }
                            Text("Яркость: \(Int(brightness))%")
                            Slider(value:$brightness,in:10...100,step:1).accessibilityLabel("Яркость новеллы")
                        }.disabled(inherits).opacity(inherits ? 0.6 : 1)
                        ReplayRelatedPalette(palette:preview)
                    }
                    ReplayScreenCard(tint:preview.accent) {
                        ReplayScreenStyle.heading("Образец",accent:preview.readable,font:store.pixel(.section))
                        Text("На лестнице тихо отсчитывали шаги.").font(store.prose(19))
                        Text("Образец действия").font(.subheadline.weight(.semibold))
                            .foregroundStyle(ReplayScreenStyle.onAccent(preview.accent)).padding(12)
                            .frame(maxWidth:.infinity).background(preview.accent,in:RoundedRectangle(cornerRadius:ReplayRadius.control))
                    }
                    Button("Сохранить") {
                        do { try store.saveStoryAccent(id:storyID,hue:inherits ? nil : hue,brightness:inherits ? nil : brightness);dismiss() }
                        catch {problem=error.localizedDescription}
                    }.buttonStyle(ReplayButtonStyle(accent:preview.accent))
                    Button("Отмена") { dismiss() }.buttonStyle(ReplayButtonStyle())
                }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
            }.background(ReplayGlassBackground()).navigationBarTitleDisplayMode(.inline)
        }.environment(\.replayGlass,preview).tint(preview.readable)
            .alert("Не удалось сохранить",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})) {
                Button("OK"){problem=nil}
            } message:{Text(LocalizedStringKey(problem ?? ""))}
    }
}

private struct ReplayFullStoryEditor:View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.dismiss) private var dismiss
    let storyID:String
    let original:[String]
    @State private var posts:[String]
    @State private var problem:String?
    @State private var confirmDiscard=false
    init(story:Story) {
        storyID=story.id
        let blocks=story.turns.map(\.prose)
        original=blocks
        _posts=State(initialValue:blocks)
    }
    private var palette:ReplayGlassPalette {store.glassPalette(for:storyID)}
    private var changed:Bool {posts != original}
    private func cancel() {
        if changed {confirmDiscard=true} else {dismiss()}
    }
    var body:some View {
        NavigationStack {
            VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                ReplayScreenStyle.navigationHeading("Редактор новеллы",font:store.pixel(.navigation))
                Text("Разделительные линии защищены. Можно редактировать текст каждого поста; варианты ответов и данные истории сохраняются.")
                    .font(.footnote).foregroundStyle(ReplayTheme.muted)
                ScrollView {
                    LazyVStack(alignment:.leading,spacing:ReplaySpacing.inline) {
                        ForEach(posts.indices,id:\.self) { i in
                            if i>0 {
                                Rectangle().fill(palette.readable.opacity(0.65))
                                    .frame(height:1).frame(maxWidth:.infinity)
                                    .padding(.vertical,ReplaySpacing.compact)
                                    .accessibilityHidden(true).allowsHitTesting(false)
                            }
                            ReplayEditablePost(text:$posts[i],font:store.prose(17))
                                .accessibilityLabel("Текст новеллы")
                        }
                    }.padding(ReplaySpacing.inline)
                }.scrollDismissesKeyboard(.interactively)
                    .replayGlassSurface(radius:ReplayRadius.field,field:true)
                HStack(spacing:ReplaySpacing.inline) {
                    Button("Отмена"){cancel()}.buttonStyle(ReplayButtonStyle())
                    Button("Сохранить") {
                        do {try store.editStoryPosts(id:storyID,original:original,posts:posts);dismiss()}
                        catch {problem=error.localizedDescription}
                    }.buttonStyle(ReplayButtonStyle(accent:palette.accent))
                }
            }.padding(ReplaySpacing.screen).background(ReplayGlassBackground())
                .navigationBarTitleDisplayMode(.inline)
        }.environment(\.replayGlass,palette)
        .interactiveDismissDisabled(changed)
        .confirmationDialog("Отменить несохранённые изменения?",isPresented:$confirmDiscard,titleVisibility:.visible) {
            Button("Не сохранять",role:.destructive){dismiss()}
            Button("Продолжить редактирование",role:.cancel){}
        }
        .alert("Не удалось изменить новеллу",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})) {
            Button("Понятно",role:.cancel){problem=nil}
        } message:{Text(LocalizedStringKey(problem ?? ""))}
    }
}

// Size to the editable prose, so the surrounding scroll view is the only scroll
// container. The hidden measuring text is not an accessibility or selection target.
private struct ReplayEditablePost:View {
    @Binding var text:String
    let font:Font
    var body:some View {
        Text(text+" ")
            .font(font)
            .fixedSize(horizontal:false,vertical:true)
            .frame(maxWidth:.infinity,alignment:.leading)
            .padding(.horizontal,5).padding(.vertical,14)
            .frame(minHeight:76,alignment:.topLeading)
            .hidden().accessibilityHidden(true)
            .overlay {
                TextEditor(text:$text)
                    .font(font)
                    .scrollContentBackground(.hidden)
                    .scrollDisabled(true)
            }
    }
}


private struct ReplayResponseWordsEditor:View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.dismiss) private var dismiss
    let storyID:String
    @State private var minimum:String
    @State private var maximum:String
    @State private var problem:String?
    init(story:Story) {
        storyID=story.id
        _minimum=State(initialValue:story.minResponseWords==0 ? "" : String(story.minResponseWords))
        _maximum=State(initialValue:story.maxResponseWords==0 ? "" : String(story.maxResponseWords))
    }
    private var palette:ReplayGlassPalette {store.glassPalette(for:storyID)}
    var body:some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                    ReplayScreenStyle.navigationHeading("Длина ответа",font:store.pixel(.navigation))
                    ReplayScreenCard {
                        ReplayResponseWordFields(minimum:$minimum,maximum:$maximum)
                    }
                    Button("Сохранить") {
                        guard let words=Story.parseResponseWords(minimum:minimum,maximum:maximum) else { problem=Story.responseWordsError;return }
                        do { try store.editResponseWords(id:storyID,minimum:words.minimum,maximum:words.maximum);dismiss() }
                        catch {problem=error.localizedDescription}
                    }.buttonStyle(ReplayButtonStyle(accent:palette.accent))
                    Button("Отмена") { dismiss() }.buttonStyle(ReplayButtonStyle())
                }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
            }.background(ReplayGlassBackground()).navigationBarTitleDisplayMode(.inline)
        }.environment(\.replayGlass,palette).tint(palette.readable)
            .alert("Не удалось сохранить",isPresented:Binding(get:{problem != nil},set:{if !$0 {problem=nil}})) {
                Button("OK"){problem=nil}
            } message:{Text(LocalizedStringKey(problem ?? ""))}
    }
}
