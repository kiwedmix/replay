import SwiftUI
import UniformTypeIdentifiers
import UIKit

struct SettingsView: View {
    @EnvironmentObject var store: ReplayStore
    @State private var provider = "Демо"
    @State private var model = ""
    @State private var key = ""
    @State private var hasKey = false
    @State private var size = 90.0
    @State private var readerTypeface: ReaderTypeface = .book
    @State private var showFontPicker = false
    @State private var hue = 189.0
    @State private var brightness = 91.0
    @State private var busy = false
    @State private var notice: String?
    @State private var askRemoveKey = false
    @State private var showBackupHelp = false
    @State private var backup: ReplayScreenDocument?
    @State private var showExport = false
    @State private var showImport = false
    @State private var importingFont = false
    private static let fontTypes = ["ttf","otf"].compactMap { UTType(filenameExtension:$0) }
    @State private var confirmImport = false
    @State private var pendingImport: Data?

    private let backupInfo = "Копия содержит новеллы, карточки персонажей и их фотографии. Настройки оформления, настройки моделей и API-ключи в копию не входят. При импорте новые записи добавляются к существующим."
    private var isDemo: Bool { provider == "Демо" }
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
            Button("OK",role:.cancel) { notice = nil }
        } message: { Text(LocalizedStringKey(notice ?? "")) }
        .confirmationDialog("Удалить сохранённый ключ?",isPresented:$askRemoveKey,titleVisibility:.visible) {
            Button("Удалить ключ",role:.destructive,action:removeKey)
            Button("Отмена",role:.cancel) {}
        } message: { Text("Для генерации этим провайдером понадобится снова ввести ключ.") }
        .alert("Что входит в резервную копию",isPresented:$showBackupHelp) {
            Button("Закрыть",role:.cancel) {}
        } message: { Text(LocalizedStringKey(backupInfo)) }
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
            ReplayScreenStyle.heading("Модели",accent:accent,font:store.pixel(.section))
            Text("Демо работает на устройстве. Если выберешь реального провайдера, Replay отправит ему данные, нужные для генерации.")
                .font(.footnote).foregroundStyle(ReplayTheme.muted)
            Picker("Провайдер",selection:$provider) {
                ForEach(ModelClient.providers,id:\.self) { Text(LocalizedStringKey($0)).tag($0) }
            }
            .pickerStyle(.menu)
            .frame(maxWidth:.infinity,alignment:.leading)
            .padding(.horizontal,8)
            .frame(minHeight:ReplaySpacing.controlHeight)
            .replayGlassSurface(radius:ReplayRadius.field,field:true)

            if !isDemo {
                VStack(alignment:.leading,spacing:5) {
                    Text("ID модели").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    TextField("ID модели",text:$model)
                        .font(.body.monospaced()).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                }
                VStack(alignment:.leading,spacing:5) {
                    Text("Новый API-ключ").font(.footnote).foregroundStyle(ReplayTheme.muted)
                    SecureField("API-ключ",text:$key)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                        .padding(ReplaySpacing.controlHorizontal).frame(minHeight:ReplaySpacing.controlHeight).replayGlassSurface(radius:ReplayRadius.field,field:true)
                    Text(LocalizedStringKey(hasKey ? "Ключ сохранён на устройстве." : "Ключ ещё не сохранён."))
                        .font(.footnote).foregroundStyle(ReplayTheme.muted)
                }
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
            if !isDemo {
                HStack(spacing:8) {
                    Button("Удалить ключ") { askRemoveKey = true }.buttonStyle(secondary).disabled(!hasKey)
                    Button(action:check) {
                        if busy { ProgressView().accessibilityLabel("Проверяю подключение") }
                        else { Text("Проверить подключение") }
                    }.buttonStyle(secondary)
                }
            }
        }
        .disabled(busy)
    }

    private var providerNote: String? {
        switch provider {
        case "DeepSeek","Kimi": return "Прямой API платный. Запросы, в том числе проверка подключения, могут расходовать баланс."
        case "SiliconFlow": return "Для старта заявлен $1 пробных кредитов; это не постоянный бесплатный тариф."
        case "Qwen Cloud": return "В регионе Сингапур для подходящих аккаунтов есть начальная бесплатная квота. После неё запросы могут стать платными."
        case "NVIDIA NIM": return "Доступ по ключу может быть ограничен квотой. Бесплатная предварительная версия не означает безлимитное использование."
        case "Groq": return "Qwen3.8 доступна в пределах бесплатных лимитов Groq. Пресет не меняет модель, пока ты не нажмёшь «Сохранить»."
        default: return nil
        }
    }

    private var appearanceCard: some View {
        ReplayScreenCard {
            ReplayScreenStyle.heading("Оформление",accent:accent,font:store.pixel(.section))
            VStack(alignment:.leading,spacing:4) {
                Text("Размер текста: \(Int(size))%")
                Slider(value:$size,in:45...100,step:1).accessibilityLabel("Размер текста").accessibilityValue("\(Int(size)) процентов")
                Text("Оттенок акцента: \(Int(hue))°")
                ReplayHuePalette(hue:$hue)
                Text("Яркость акцента: \(Int(brightness))%")
                Slider(value:$brightness,in:10...100,step:1).accessibilityLabel("Яркость акцента").accessibilityValue("\(Int(brightness)) процентов")
            }
            .font(.footnote)
            .tint(ReplayScreenStyle.readableAccent(previewAccent))
            ReplayRelatedPalette(palette:ReplayGlassPalette(hue:hue,brightness:brightness))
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
                .environment(\.replayGlass,ReplayGlassPalette(hue:hue,brightness:brightness))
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
            Button("Сделать резервную копию",action:exportBackup).buttonStyle(primary)
            Button("Импортировать") { importingFont=false; showImport=true }.buttonStyle(secondary)
        }
    }

    private var previewAccent: Color { ReplayScreenStyle.accent(hue:hue,brightness:brightness) }
    private func load() {
        provider=store.data.provider
        loadModel()
        readerTypeface=store.data.readerTypeface
        size=min(100,max(45,store.data.fontSize)); hue=min(359,max(0,store.data.hue)); brightness=min(100,max(10,store.data.brightness))
    }
    private func loadModel() {
        model=store.data.models[provider] ?? ModelClient.defaultModel(provider)
        key=""
        hasKey = !isDemo && store.hasKey(provider)
    }
    private func save() {
        do {
            try store.saveModel(provider,model:model.trimmingCharacters(in:.whitespacesAndNewlines),key:key.trimmingCharacters(in:.whitespacesAndNewlines))
            loadModel()
            notice="Провайдер сохранён."
        } catch { notice=error.localizedDescription }
    }
    private func removeKey() {
        do { try store.removeKey(provider); loadModel() }
        catch { notice="Не удалось удалить ключ." }
    }
    private func check() {
        guard !busy else {return}
        let (selected,id,typedKey)=(provider,model.trimmingCharacters(in:.whitespacesAndNewlines),key.trimmingCharacters(in:.whitespacesAndNewlines))
        busy=true
        Task {
            defer { busy=false }
            do { try await store.checkModel(selected,model:id,key:typedKey); notice="Модель ответила." }
            catch { notice=error.localizedDescription }
        }
    }
    private func applyAppearance() {
        do { try store.applyAppearance(size:size,hue:hue,brightness:brightness,typeface:readerTypeface) }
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
