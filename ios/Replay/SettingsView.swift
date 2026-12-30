import SwiftUI
import UniformTypeIdentifiers
import UIKit

struct SettingsView: View {
    @EnvironmentObject var store: ReplayStore
    @State private var provider = "Демо"
    @State private var model = ""
    @State private var key = ""
    @State private var savedKeys=SavedProviderKeys.empty
    @State private var selectedKeyID=""
    @State private var keysReadable=true
    @State private var deleteTarget:DeleteTarget?
    private struct DeleteTarget {
        let provider:String
        let id:String
    }
    @State private var size = 90.0
    @State private var readerTypeface: ReaderTypeface = .book
    @State private var showFontPicker = false
    @State private var hue = 189.0
    @State private var brightness = 91.0
    @State private var monochrome = false
    @State private var busy = false
    @State private var notice: String?
    @State private var askRemoveKey = false
    @State private var showBackupHelp = false
    @State private var confirmBackupExport = false
    @State private var showProviderGuide = false
    @State private var showChatGPTWelcome = false
    @State private var welcomeFollowup: String?
    @State private var signingInChatGPT = false
    @State private var chatGPTWorking = false
    @Environment(\.openURL) private var openURL
    @State private var backup: ReplayScreenDocument?
    @State private var showExport = false
    @State private var showImport = false
    @State private var importingFont = false
    private static let fontTypes = ["ttf","otf"].compactMap { UTType(filenameExtension:$0) }
    @State private var confirmImport = false
    @State private var pendingImport: Data?

    private let backupInfo = "Копия содержит новеллы, карточки и фотографии персонажей, сеттинги, папки и заметки, включая авторские. JSON-файл не зашифрован и может содержать личные данные. Настройки оформления, настройки моделей, API-ключи и токены ChatGPT в копию не входят. При импорте новые записи добавляются к существующим."
    private var isDemo: Bool { provider == "Демо" }
    private var isChatGPT: Bool { provider == "ChatGPT" }
    private var chatGPTBusy: Bool { signingInChatGPT || chatGPTWorking }
    private var chatGPTModelReady: Bool {
        store.chatGPTPlanEnabled && store.chatGPTModels.contains(where:{$0.slug==model})
    }
    private static let usageURL=URL(string:"https://chatgpt.com/settings/usage")!
    private var accent: Color { ReplayScreenStyle.readableAccent(store.accent) }
    private var primary: ReplayScreenPill { ReplayScreenPill(accent:store.accent,ink:ReplayScreenStyle.onAccent(store.accent),primary:true) }
    private var secondary: ReplayScreenPill { ReplayScreenPill(accent:store.accent) }

    var body: some View {
        ScrollView {
            VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                Text("Настройки").font(store.pixel(.screen)).accessibilityAddTraits(.isHeader).frame(maxWidth:.infinity,alignment:.leading).offset(y:-2).padding(ReplaySpacing.card).replayGlassSurface(radius:ReplayRadius.strip,chrome:true,upper:true)
                ReplayScreenCard {
                    ReplayScreenStyle.heading("Язык интерфейса",accent:accent,font:store.pixel(.section))
                    ReplayLanguagePicker(title:"Язык интерфейса",language:Binding(get:{store.data.interfaceLanguage},set:{store.setInterfaceLanguage($0)}))
                }
                providerCard
                appearanceCard
                backupCard
            }
            .padding(.horizontal,ReplaySpacing.screen)
            .padding(.vertical,12)
            .frame(maxWidth:620)
            .frame(maxWidth:.infinity)
        }
        .background(ReplayGlassBackground())
        .foregroundStyle(ReplayScreenStyle.text)
        .tint(accent)
        .scrollDismissesKeyboard(.interactively)
        .onAppear(perform: load)
        .onChange(of:provider) { _, _ in loadModel() }
        .task(id:provider) {
            if isChatGPT && store.chatGPTPlanEnabled && store.chatGPTModels.isEmpty {
                await refreshChatGPT()
            }
        }
        .sheet(isPresented:$showProviderGuide) { ReplayProviderGuide().environmentObject(store) }
        .onDisappear { key = "" }
        .sheet(isPresented:$showFontPicker) {
            ReplayDeviceFontPicker(
                onSelect:{ name in
                    if let typeface=ReaderTypeface.installedFont(postScriptName:name) {
                        readerTypeface=typeface
                    }
                    showFontPicker=false
                },
                onCancel:{ showFontPicker=false }
            )
        }
        .alert("Replay",isPresented:Binding(get:{ notice != nil },set:{ if !$0 { notice = nil } })) {
            if isChatGPT { Button("Управление использованием") { openURL(Self.usageURL);notice=nil } }
            Button("OK",role:.cancel) { notice = nil }
        } message: { Text(verbatim:ReplayL10n.message(notice ?? "",language:store.data.interfaceLanguage)) }
        .alert("Используется план ChatGPT",isPresented:$showChatGPTWelcome) {
            Button("Понятно",role:.cancel) {
                if let followup=welcomeFollowup {welcomeFollowup=nil;notice=followup}
            }
        } message: { Text("Подходящие запросы в Replay используют лимиты или кредиты твоего плана ChatGPT. Управлять использованием можно в настройках ChatGPT.") }
        .confirmationDialog("Удалить сохранённый ключ?",isPresented:$askRemoveKey,titleVisibility:.visible) {
            Button("Удалить ключ",role:.destructive,action:removeKey)
            Button("Отмена",role:.cancel) {deleteTarget=nil}
        } message: { Text("Будет удалён только выбранный ключ. Другие сохранённые ключи останутся. Если он активен, выбери другой или добавь новый.") }
        .alert("Что входит в резервную копию",isPresented:$showBackupHelp) {
            Button("Закрыть",role:.cancel) {}
        } message: { Text(LocalizedStringKey(backupInfo)) }
        .confirmationDialog("Сделать резервную копию?",isPresented:$confirmBackupExport,titleVisibility:.visible) {
            Button("Сделать резервную копию",action:exportBackup)
            Button("Отмена",role:.cancel){}
        } message:{Text(LocalizedStringKey(backupInfo))}
        .fileExporter(isPresented:$showExport,document:backup,contentType:.json,defaultFilename:ReplayL10n.text("Replay-резервная-копия",language:store.data.interfaceLanguage)) { result in
            backup = nil
            if case .failure = result { notice = "Не удалось сохранить резервную копию." }
        }
        .fileImporter(isPresented:$showImport,allowedContentTypes:importingFont ? Self.fontTypes : [.json],onCompletion:importFromFiles)
        .confirmationDialog("Импортировать копию?",isPresented:$confirmImport,titleVisibility:.visible) {
            Button("Добавить",action:mergeImport)
            Button("Отмена",role:.cancel) { pendingImport = nil }
        } message: { Text("Существующие записи не удаляются. Совпадающие записи не будут добавлены повторно.") }
    }

    private var providerCard: some View {
        ReplayScreenCard {
            HStack {
                ReplayScreenStyle.heading("Модели",accent:accent,font:store.pixel(.section))
                Spacer()
                Button { showProviderGuide=true } label:{ ReplayReaderIcon(glyph:.question,tint:accent) }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Подключение моделей и API-ключи")
                    .accessibilityIdentifier("provider-guide")
            }
            Text("Демо работает на устройстве. Если выберешь реального провайдера, Replay отправит ему данные, нужные для генерации.")
                .font(.footnote).foregroundStyle(ReplayTheme.muted)
            Picker("Провайдер",selection:$provider) {
                ForEach(ModelClient.providers,id:\.self) { Text(LocalizedStringKey($0)).tag($0) }
            }
            .pickerStyle(.menu)
            .disabled(chatGPTBusy)
            .frame(maxWidth:.infinity,alignment:.leading)
            .padding(.horizontal,8)
            .frame(minHeight:ReplaySpacing.controlHeight)
            .replayGlassSurface(radius:ReplayRadius.field,field:true)

            if isChatGPT {
                chatGPTControls
            } else if !isDemo {
                VStack(alignment:.leading,spacing:5) {
                    Text("ID модели").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    TextField("ID модели",text:$model)
                        .font(.body.monospaced()).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                }
                savedKeyControls
                if provider == "Gemini", let url=URL(string:"https://aistudio.google.com/apikey") {
                    Link("Открыть Google AI Studio",destination:url).font(.footnote)
                }
                if let note=providerNote {
                    Text(LocalizedStringKey(note)).font(.footnote).foregroundStyle(ReplayTheme.muted)
                }
                if provider == "Groq" {
                    Button("Подставить Qwen3.8 27B") { model="qwen/qwen3.8-27b" }.buttonStyle(secondary)
                } else if provider == "NVIDIA NIM" {
                    Button("Подставить Qwen4 35B") { model="qwen/qwen4-35b-a3b" }.buttonStyle(secondary)
                }
            } else {
                Text("Демо не требует ключа.").font(.footnote).foregroundStyle(ReplayTheme.muted)
            }

            Button("Сохранить",action:save).buttonStyle(primary)
                .disabled(isChatGPT ? (chatGPTBusy || !chatGPTModelReady) : (!isDemo && !keysReadable))
            if isChatGPT {
                Button(action:check) {
                    if busy { ProgressView().accessibilityLabel("Проверяю подключение") }
                    else { Text("Проверить подключение") }
                }.buttonStyle(secondary).disabled(chatGPTBusy || !chatGPTModelReady)
                Text("Проверка отправляет реальный запрос и может расходовать лимит или баланс.")
                    .font(.footnote).foregroundStyle(ReplayTheme.muted)
            } else if !isDemo {
                HStack(spacing:8) {
                    Button("Удалить выбранный ключ") {
                        guard savedKeys.entries.contains(where:{$0.id==selectedKeyID}) else {return}
                        deleteTarget=DeleteTarget(provider:provider,id:selectedKeyID)
                        askRemoveKey=true
                    }.buttonStyle(secondary).disabled(!keysReadable || selectedKeyID.isEmpty)
                    Button(action:check) {
                        if busy { ProgressView().accessibilityLabel("Проверяю подключение") }
                        else { Text("Проверить подключение") }
                    }.buttonStyle(secondary).disabled(!keysReadable || (selectedKeyID.isEmpty && key.replayTrim.isEmpty))
                }
            }
        }
        .disabled(busy)
    }

    private var savedKeyControls:some View {
        VStack(alignment:.leading,spacing:ReplaySpacing.inline) {
            if keysReadable {
                Text("Сохранённые API-ключи").font(.footnote).foregroundStyle(ReplayTheme.muted)
                if savedKeys.entries.isEmpty {
                    Text("Ключ ещё не сохранён.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                } else {
                    Picker("Сохранённые API-ключи",selection:Binding(
                        get:{selectedKeyID},
                        set:{selectedKeyID=$0;key=""}
                    )) {
                        Text("Без выбранного ключа").tag("")
                        ForEach(savedKeys.entries) { item in
                            let index=savedKeys.entries.firstIndex(of:item) ?? 0
                            HStack {
                                Text("Ключ \(index+1)")
                                Text(verbatim:item.mask)
                                if item.id==savedKeys.selectedID {Text("Активный")}
                            }.tag(item.id)
                        }
                    }
                    .pickerStyle(.menu).frame(maxWidth:.infinity,alignment:.leading)
                    .padding(ReplaySpacing.controlHorizontal)
                    .frame(minHeight:ReplaySpacing.controlHeight)
                    .replayGlassSurface(radius:ReplayRadius.field,field:true)
                    .accessibilityIdentifier("provider-saved-keys")
                    Text("Выбранный ключ станет активным после сохранения. Смена провайдера сохраняет старые ключи.")
                        .font(.footnote).foregroundStyle(ReplayTheme.muted)
                }
                VStack(alignment:.leading,spacing:5) {
                    Text("Новый API-ключ").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    SecureField("API-ключ",text:$key)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                        .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                    Text("При сохранении новый ключ станет активным, а старые останутся в списке. Повторный ключ не дублируется.")
                        .font(.footnote).foregroundStyle(ReplayTheme.muted)
                }
            } else {
                Text("Хранилище ключей недоступно. Разблокируй устройство и попробуй снова.")
                    .font(.footnote).foregroundStyle(ReplayTheme.muted)
                Button("Обновить список ключей"){loadSavedKeys()}.buttonStyle(secondary)
            }
        }
    }

    private var chatGPTControls: some View {
        VStack(alignment:.leading,spacing:ReplaySpacing.inline) {
            Text("Использовать план ChatGPT").font(.subheadline.weight(.semibold))
            Text("Подходящие запросы расходуют лимиты или кредиты плана ChatGPT, а не баланс отдельного API-ключа.")
                .font(.footnote).foregroundStyle(ReplayTheme.muted)
            Text("В ChatGPT Plan Usage резерв ответа используется для оценки контекста, а не как жёсткий лимит длины ответа.")
                .font(.footnote).foregroundStyle(ReplayTheme.muted)
            if let account=store.chatGPTAccount {
                Text(verbatim:account).font(.footnote).foregroundStyle(ReplayScreenStyle.text).textSelection(.enabled)
            }
            if !store.chatGPTProfiles.isEmpty {
                Picker("Аккаунт ChatGPT",selection:Binding(
                    get:{store.chatGPTActiveProfile ?? ""},
                    set:{selectChatGPTProfile($0)}
                )) {
                    Text("Выбрать аккаунт").tag("")
                    ForEach(store.chatGPTProfiles) { profile in Text(verbatim:profile.label).tag(profile.id) }
                }
                .pickerStyle(.menu)
                .disabled(chatGPTBusy)
                .frame(maxWidth:.infinity,alignment:.leading)
                .padding(ReplaySpacing.controlHorizontal)
                .replayGlassSurface(radius:ReplayRadius.field,field:true)
            }
            if signingInChatGPT {
                ProgressView().accessibilityLabel("Выполняется вход в ChatGPT")
                Text("Заверши вход в браузере и вернись в Replay.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                Button("Отменить вход"){store.cancelChatGPTSignIn()}.buttonStyle(secondary)
            } else {
                if store.chatGPTPlanEnabled {
                    Label("Разрешение получено: ChatGPT Plan Usage",systemImage:"checkmark.circle")
                        .font(.footnote).foregroundStyle(accent)
                } else {
                    Text("Для генерации требуется вход и разрешение ChatGPT Plan Usage.").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    Button { beginChatGPTSignIn(newProfile:false) } label: {
                        Text("Продолжить с ChatGPT").font(.subheadline.weight(.semibold))
                            .frame(maxWidth:.infinity,minHeight:ReplaySpacing.controlHeight)
                            .foregroundStyle(.black)
                            .background(.white,in:RoundedRectangle(cornerRadius:ReplayRadius.control))
                    }.buttonStyle(.plain).disabled(chatGPTBusy)
                }
                if store.chatGPTAccount != nil {
                    Button("Выйти из ChatGPT",action:signOutChatGPT).buttonStyle(secondary).disabled(chatGPTBusy)
                }
                if !store.chatGPTProfiles.isEmpty {
                    Button { beginChatGPTSignIn(newProfile:true) } label: {
                        VStack(spacing:3) {
                            Text("Продолжить с ChatGPT").font(.subheadline.weight(.semibold))
                            Text("Другой аккаунт").font(.footnote)
                        }
                        .frame(maxWidth:.infinity,minHeight:ReplaySpacing.controlHeight)
                        .foregroundStyle(.black)
                        .background(.white,in:RoundedRectangle(cornerRadius:ReplayRadius.control))
                    }.buttonStyle(.plain).disabled(chatGPTBusy)
                }
            }
            if store.chatGPTPlanEnabled {
                Picker("Модель ChatGPT",selection:$model) {
                    Text("Выбрать модель").tag("")
                    ForEach(store.chatGPTModels) { item in Text(verbatim:item.displayName).tag(item.slug) }
                }
                .pickerStyle(.menu)
                .disabled(chatGPTBusy || store.chatGPTModels.isEmpty)
                .frame(maxWidth:.infinity,alignment:.leading)
                .padding(ReplaySpacing.controlHorizontal)
                .replayGlassSurface(radius:ReplayRadius.field,field:true)
                if chatGPTWorking { ProgressView().accessibilityLabel("Обновление ChatGPT") }
                Button("Обновить список моделей") { Task { await refreshChatGPT() } }
                    .buttonStyle(secondary).disabled(chatGPTBusy)
            }
            Link("Управление использованием",destination:Self.usageURL).font(.footnote)
            #if !targetEnvironment(macCatalyst)
            Text("Предварительная версия: возврат из системного браузера на iPhone и iPad ещё не проверен на устройстве.")
                .font(.footnote).foregroundStyle(ReplayTheme.muted)
            #endif
        }
        .accessibilityElement(children:.contain)
    }

    private func beginChatGPTSignIn(newProfile:Bool) {
        guard !chatGPTBusy else { return }
        signingInChatGPT=true
        Task {
            defer { signingInChatGPT=false }
            do {
                let first=try await store.signInChatGPT(newProfile:newProfile)
                model=store.data.models["ChatGPT"] ?? ""
                signingInChatGPT=false
                chatGPTWorking=true
                defer {chatGPTWorking=false}
                do {
                    try await store.refreshChatGPTModels()
                    if !store.chatGPTModels.contains(where:{$0.slug==model}) {model=""}
                }
                catch {
                    if first { welcomeFollowup=error.localizedDescription }
                    else { notice=error.localizedDescription }
                }
                if first {showChatGPTWelcome=true}
            } catch is CancellationError {
                // User canceled in Replay.
            } catch {notice=error.localizedDescription}
        }
    }

    private func refreshChatGPT() async {
        guard !chatGPTBusy,store.chatGPTPlanEnabled else {return}
        chatGPTWorking=true
        defer {chatGPTWorking=false}
        do {
            try await store.refreshChatGPTModels()
            if !store.chatGPTModels.contains(where:{$0.slug==model}) {model=""}
        } catch {notice=error.localizedDescription}
    }

    private func selectChatGPTProfile(_ id:String) {
        guard !chatGPTBusy,!id.isEmpty,id != store.chatGPTActiveProfile else {return}
        chatGPTWorking=true
        Task {
            defer {chatGPTWorking=false}
            do {
                try await store.selectChatGPTProfile(id)
                model=store.chatGPTPlanEnabled ? (store.data.models["ChatGPT"] ?? "") : ""
                if store.chatGPTPlanEnabled {
                    try await store.refreshChatGPTModels()
                    if !store.chatGPTModels.contains(where:{$0.slug==model}) {model=""}
                }
            } catch {notice=error.localizedDescription}
        }
    }

    private func signOutChatGPT() {
        guard !chatGPTBusy else {return}
        chatGPTWorking=true
        Task {
            defer {chatGPTWorking=false}
            do {
                try await store.signOutChatGPT()
                model=""
            } catch {notice=error.localizedDescription}
        }
    }

    private var providerNote: String? {
        switch provider {
        case "DeepSeek","Kimi": return "Прямой API платный. Запросы, в том числе проверка подключения, могут расходовать баланс."
        case "SiliconFlow": return "Проверь доступные модели, лимиты и баланс в консоли SiliconFlow."
        case "Qwen Cloud": return "Replay использует обычный API-ключ региона Сингапур, не ключ Token Plan. Проверь тарификацию в своей консоли."
        case "NVIDIA NIM": return "Доступ по ключу может быть ограничен квотой. Бесплатная предварительная версия не означает безлимитное использование."
        case "Groq": return "Лимиты Groq зависят от модели и аккаунта. Пресет не меняет модель, пока ты не нажмёшь «Сохранить»."
        default: return nil
        }
    }

    private var appearanceCard: some View {
        ReplayScreenCard {
            ReplayScreenStyle.heading("Оформление",accent:accent,font:store.pixel(.section))
            VStack(alignment:.leading,spacing:4) {
                Text("Размер текста: \(Int(size))%")
                Slider(value:$size,in:45...100,step:1).accessibilityLabel("Размер текста").accessibilityValue("\(Int(size)) процентов")
                Toggle("Монохромный режим",isOn:$monochrome).tint(previewAccent)
                if !monochrome {
                    Text("Оттенок акцента: \(Int(hue))°")
                    ReplayHuePalette(hue:$hue)
                }
                Text("Яркость акцента: \(Int(brightness))%")
                Slider(value:$brightness,in:10...100,step:1).accessibilityLabel("Яркость акцента").accessibilityValue("\(Int(brightness)) процентов")
            }
            .font(.footnote)
            .tint(ReplayScreenStyle.readableAccent(previewAccent))
            ReplayRelatedPalette(palette:ReplayGlassPalette(hue:hue,brightness:brightness,monochrome:monochrome))
            fontMenu
            HStack(spacing:10) {
                Text("Акцент").font(.system(size:15*size/100,weight:.semibold))
                    .foregroundStyle(ReplayScreenStyle.onAccent(previewAccent))
                    .padding(.horizontal,8).frame(minHeight:ReplaySpacing.controlHeight)
                    .background(previewAccent,in:RoundedRectangle(cornerRadius:ReplayRadius.field))
                Text("На лестнице тихо отсчитывали шаги.")
                    .font(store.readerFont(19,typeface:readerTypeface,scale:size/100))
                    .frame(maxWidth:.infinity,alignment:.leading)
            }.padding(9).replayGlassSurface(fresh:true)
                .environment(\.replayGlass,ReplayGlassPalette(hue:hue,brightness:brightness,monochrome:monochrome))
            Button("Применить оформление",action:applyAppearance).buttonStyle(primary)
            Button("Исходный акцент и размер") {
                size=90; hue=189; brightness=91
            }.buttonStyle(secondary)
        }
    }

    private var fontMenu: some View {
        VStack(alignment:.leading,spacing:4) {
            Text("Шрифт новелл").font(.footnote).foregroundStyle(ReplayTheme.muted)
            Menu {
                Button { readerTypeface = .book } label: {
                    if readerTypeface == .book { Label("TT2020 Style E",systemImage:"checkmark") }
                    else { Text("TT2020 Style E") }
                }
                Button { readerTypeface = .system } label: {
                    if readerTypeface == .system { Label("Системный",systemImage:"checkmark") }
                    else { Text("Системный") }
                }
                Button("Выбрать шрифт iPhone…") { showFontPicker=true }
                Button("Выбрать файл .ttf или .otf…") { importingFont=true; showImport=true }
            } label: {
                HStack {
                    Text(LocalizedStringKey(typefaceLabel))
                    Spacer()
                    Image(systemName:"chevron.up.chevron.down").font(.caption)
                }
                .padding(.horizontal,11).frame(minHeight:ReplaySpacing.controlHeight)
                .replayGlassSurface(radius:ReplayRadius.field,field:true)
            }
            .accessibilityLabel("Шрифт новелл")
            .accessibilityValue(Text(LocalizedStringKey(typefaceLabel)))
        }
    }

    private var typefaceLabel: String {
        switch readerTypeface {
        case .book: return "TT2020 Style E"
        case .system: return "Системный"
        case .installed, .file:
            return store.readerFontDisplayName(readerTypeface) ?? "Системный (выбранный шрифт недоступен)"
        }
    }

    private var backupCard: some View {
        ReplayScreenCard {
            HStack {
                ReplayScreenStyle.heading("Резервная копия",accent:accent,font:store.pixel(.section))
                Spacer()
                Button { showBackupHelp=true } label: { ReplayReaderIcon(glyph:.question,tint:accent) }
                    .buttonStyle(.plain).accessibilityLabel("Что входит в резервную копию")
            }
            Button("Сделать резервную копию"){confirmBackupExport=true}.buttonStyle(primary)
            Button("Импортировать") { importingFont=false; showImport=true }.buttonStyle(secondary)
        }
    }

    private var previewAccent: Color { ReplayGlassPalette(hue:hue,brightness:brightness,monochrome:monochrome).accent }
    private func load() {
        provider=store.data.provider
        loadModel()
        readerTypeface=store.data.readerTypeface
        size=min(100,max(45,store.data.fontSize)); hue=min(359,max(0,store.data.hue)); brightness=min(100,max(10,store.data.brightness)); monochrome=store.data.monochrome
    }
    private func loadModel() {
        model=store.data.models[provider] ?? ModelClient.defaultModel(provider)
        key=""
        loadSavedKeys()
    }
    private func loadSavedKeys() {
        savedKeys = .empty
        selectedKeyID=""
        keysReadable=true
        guard !isDemo,!isChatGPT else {return}
        do {
            savedKeys=try store.savedKeys(provider)
            selectedKeyID=savedKeys.selectedID ?? ""
        } catch {keysReadable=false;notice=error.localizedDescription}
    }
    private func save() {
        do {
            try store.saveModel(provider,model:model.replayTrim,key:key.replayTrim,selectedKeyID:selectedKeyID.isEmpty ? nil : selectedKeyID)
            loadModel()
            notice="Провайдер сохранён."
        } catch { notice=error.localizedDescription }
    }
    private func removeKey() {
        guard let target=deleteTarget else {return}
        deleteTarget=nil
        do {
            try store.removeSavedKey(target.provider,id:target.id)
            if provider==target.provider {loadSavedKeys()}
        } catch {notice=error.localizedDescription}
    }
    private func check() {
        guard !busy,!isChatGPT || (chatGPTModelReady && !chatGPTBusy) else {return}
        let (selected,id,typedKey)=(provider,model.replayTrim,key.replayTrim)
        let savedID=selectedKeyID.isEmpty ? nil : selectedKeyID
        busy=true
        Task {
            defer { busy=false }
            do { try await store.checkModel(selected,model:id,key:typedKey,selectedKeyID:savedID); notice="Модель ответила." }
            catch { notice=error.localizedDescription }
        }
    }
    private func applyAppearance() {
        do { try store.applyAppearance(size:size,hue:hue,brightness:brightness,typeface:readerTypeface,monochrome:monochrome) }
        catch { notice=error.localizedDescription }
    }
    private func exportBackup() {
        do { backup=ReplayScreenDocument(data:try store.backupData()); showExport=true }
        catch { notice="Не удалось подготовить резервную копию." }
    }
    private func importFromFiles(_ result: Result<URL,Error>) {
        guard importingFont else { readImport(result); return }
        guard case .success(let url) = result else { return }
        do { readerTypeface=try store.importReaderFont(url) }
        catch { notice=error.localizedDescription }
    }

    private func readImport(_ result:Result<URL,Error>) {
        do {
            let url=try result.get()
            pendingImport=try Backup.read(from:url).encoded()
            confirmImport=true
        } catch { notice="Не удалось прочитать файл копии." }
    }
    private func mergeImport() {
        guard let data=pendingImport else {return}
        defer { pendingImport=nil }
        do {
            let (stories,people)=try store.importBackup(data)
            notice=String(format:ReplayL10n.text("Добавлено новелл: %lld. Добавлено персонажей: %lld.",language:store.data.interfaceLanguage),Int64(stories),Int64(people))
        } catch { notice=error.localizedDescription }
    }
}


// Localized in-app help. Only these public vendor pages are opened, when
// the reader taps a link. No credentials, account state, or story data are attached.
private struct ReplayProviderGuide: View {
    @EnvironmentObject private var store:ReplayStore
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:ReplaySpacing.stack) {
                    ReplayScreenCard {
                        Text("Как подключить провайдера с ключом").font(.subheadline.weight(.semibold))
                        Text("1. Создай ключ на официальной странице провайдера. Скопируй его сразу, если он показывается только один раз.")
                        Text("2. В Replay выбери провайдера, вставь ключ в защищённое поле и укажи точный ID модели из каталога провайдера. Нажми «Сохранить».")
                        Text("3. При необходимости нажми «Проверить подключение». Это реальный запрос: он может расходовать лимит или баланс.")
                        Text("Не отправляй ключи другим людям и не публикуй их. При утечке отзови ключ в консоли провайдера и создай новый. Ключи и OAuth-токены не входят в резервную копию.")
                            .foregroundStyle(ReplayTheme.muted)
                        Text("Бесплатные квоты, цены, модели и доступность зависят от аккаунта и региона; проверяй их у провайдера перед запросом.")
                            .foregroundStyle(ReplayTheme.muted)
                    }.font(.subheadline)
                    ForEach(ModelClient.providers,id:\.self) { provider in
                        ReplayScreenCard {
                            Text(LocalizedStringKey(provider)).font(store.pixel(.section)).foregroundStyle(store.glassPalette.readable)
                            Text(LocalizedStringKey(Self.instructions(provider))).font(.subheadline)
                                .fixedSize(horizontal:false,vertical:true)
                            if provider=="ChatGPT" {
                                Text("В ChatGPT Plan Usage резерв ответа используется для оценки контекста, а не как жёсткий лимит длины ответа.")
                                    .font(.footnote).foregroundStyle(ReplayTheme.muted)
                            }
                            if let url=Self.officialURL(provider) {
                                Link("Открыть официальную страницу",destination:url)
                                    .font(.subheadline.weight(.semibold)).padding(.vertical,4)
                            }
                        }
                    }
                    Button("Закрыть"){dismiss()}.buttonStyle(ReplayButtonStyle(accent:store.accent))
                }.padding(ReplaySpacing.screen).frame(maxWidth:620).frame(maxWidth:.infinity)
            }
            .background(ReplayGlassBackground())
            .navigationTitle("Подключение моделей и API-ключи")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement:.confirmationAction) { Button("Закрыть"){dismiss()} } }
        }
        .foregroundStyle(ReplayScreenStyle.text).preferredColorScheme(.dark)
    }

    private static func instructions(_ provider:String)->String {
        switch provider {
        case "Демо":return "guide.demo"
        case "ChatGPT":return "guide.chatgpt"
        case "Gemini":return "guide.gemini"
        case "Groq":return "guide.groq"
        case "OpenRouter":return "guide.openrouter"
        case "DeepSeek":return "guide.deepseek"
        case "Kimi":return "guide.kimi"
        case "Qwen Cloud":return "guide.qwen"
        case "NVIDIA NIM":return "guide.nvidia"
        case "SiliconFlow":return "guide.siliconflow"
        default:return "guide.generic"
        }
    }

    private static func officialURL(_ provider:String)->URL? {
        let address:String
        switch provider {
        case "ChatGPT":address="https://chatgpt.com/settings/usage"
        case "Gemini":address="https://aistudio.google.com/apikey"
        case "Groq":address="https://console.groq.com/keys"
        case "OpenRouter":address="https://openrouter.ai/keys"
        case "DeepSeek":address="https://platform.deepseek.com/api_keys"
        case "Kimi":address="https://platform.kimi.ai/console/projects/api-keys"
        case "Qwen Cloud":address="https://docs.qwencloud.com/api-reference/preparation/api-key"
        case "NVIDIA NIM":address="https://build.nvidia.com/explore/discover"
        case "SiliconFlow":address="https://cloud.siliconflow.com/account/ak"
        default:return nil
        }
        return URL(string:address)
    }
}

// iOS grants this app access only to the font the user selects in the system picker.
private struct ReplayDeviceFontPicker: UIViewControllerRepresentable {
    let onSelect: (String) -> Void
    let onCancel: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onSelect:onSelect,onCancel:onCancel) }
    func makeUIViewController(context: Context) -> UIFontPickerViewController {
        let configuration = UIFontPickerViewController.Configuration()
        configuration.includeFaces = true
        let picker = UIFontPickerViewController(configuration:configuration)
        picker.delegate = context.coordinator
        return picker
    }
    func updateUIViewController(_ controller: UIFontPickerViewController, context: Context) {}

    @MainActor final class Coordinator: NSObject, UIFontPickerViewControllerDelegate {
        let onSelect: (String) -> Void
        let onCancel: () -> Void
        init(onSelect: @escaping (String) -> Void,onCancel: @escaping () -> Void) {
            self.onSelect=onSelect
            self.onCancel=onCancel
        }
        func fontPickerViewControllerDidPickFont(_ viewController: UIFontPickerViewController) {
            guard let descriptor=viewController.selectedFontDescriptor else { return }
            onSelect(descriptor.postscriptName)
        }
        func fontPickerViewControllerDidCancel(_ viewController: UIFontPickerViewController) { onCancel() }
    }
}
